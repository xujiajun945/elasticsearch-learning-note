# 专题加餐：Redis / Valkey 分布式锁与看门狗（Watchdog）深度实战

> **触发背景**：在给 `OutboxRelayJob` 定时扫表任务加多节点防重跑保护时，系统性吃透了 Redis/Valkey 分布式锁的底层演进，并零第三方依赖手写了可重入 + 看门狗版本，最终横向对比了四大分布式锁流派。

---

## 一、Redis / Valkey 分布式锁 5 步演进（每一步都在堵一个生产大坑）

| 演进阶段 | 实现方式 | 暴露的致命坑 | 堵坑方案 |
|---|---|---|---|
| **1. 青铜版** | `SETNX k 1` 再 `EXPIRE k 30` | 两条命令非原子，中间宕机导致**永久死锁** | 原子命令：`SET k v NX PX 30000` |
| **2. 白银版** | 结束直接 `DEL k` | 业务卡顿超 30s 锁过期被 B 抢走，A 醒来**误删 B 的锁** | `v` 存唯一标识，删前校验归属 |
| **3. 黄金版** | Java 里先 `GET` 再 `DEL` | `GET` 与 `DEL` 之间 GC 停顿导致锁过期，仍会误删 | **`GET + DEL` 放进 Lua 脚本**保证原子性 |
| **4. 铂金版（看门狗）** | 固定写死 TTL 30s | 慢任务执行 40s，第 30s 锁提前失效引发并发重入 | 后台守护线程 **Watchdog** 每隔 `TTL / 3` 用 Lua 续期 |
| **5. 王者认知（边界）** | 主从异步复制 / 超级 STW | Master 写锁未同步就宕机，或 Full GC 冻住看门狗 | **分布式锁挡住 99.99% 并发冲突；最后 0.01% 数据绝对安全靠存储层原子机制兜底**（如 MySQL 唯一索引 / ES `VersionType.External` 409） |

---

## 二、为什么需要可重入？Hash + 3 段原子 Lua 设计

**场景**：Service 方法互相嵌套调用（或叠加 `@DistributedLock` AOP 注解），外层 `payOrder` 持有 `lock:order:1001`，内层 `updateOrderStatus` 又申请同一把锁——不可重入锁会把自己挡在门外甚至死锁。

**数据结构升级（对标 Redisson 内核）**：
- Key：`lock:outbox:relay`
- Hash Field：`<JVM实例UUID>:<Thread.currentThread().threadId()>`（跨机器 + 跨平台/虚拟线程唯一）
- Hash Value：重入计数器（`1, 2, 3...`）

### 3 段核心 Lua 脚本（Spring `DefaultValkeyScript` 必须显式指定 `Long.class`！）

1. **可重入加锁（返回最新计数 `count`，失败返回 `0`）**：
   ```lua
   if (redis.call('exists', KEYS[1]) == 0) or (redis.call('hexists', KEYS[1], ARGV[1]) == 1) then
       local count = redis.call('hincrby', KEYS[1], ARGV[1], 1)
       redis.call('pexpire', KEYS[1], ARGV[2])
       return count
   end
   return 0
   ```
2. **看门狗续期（校验归属才 `pexpire`，防给别人的锁续命）**：
   ```lua
   if (redis.call('hexists', KEYS[1], ARGV[1]) == 1) then
       return redis.call('pexpire', KEYS[1], ARGV[2])
   end
   return 0
   ```
3. **可重入解锁（计数 `-1`，未归零刷租期返回 `1`，归零 `del` 返回 `2`）**：
   ```lua
   if (redis.call('hexists', KEYS[1], ARGV[1]) == 0) then
       return 0
   end
   local counter = redis.call('hincrby', KEYS[1], ARGV[1], -1)
   if (counter > 0) then
       redis.call('pexpire', KEYS[1], ARGV[2])
       return 1
   else
       redis.call('del', KEYS[1])
       return 2
   end
   ```

---

## 三、手写生产级可重入看门狗的 8 个硬核工程细节

1. **职责单一拆分**：
   - `ValkeyDistributedLock`（Spring Bean）：只管加锁、解锁、编排与 `@PreDestroy` 停池；
   - `WatchDog`（单次加锁实例）：只管续期（`start()` / `stop()` / `closePool()`）。
2. **严禁用 `ThreadLocal<WatchDog>` 存看门狗！**
   - 若线程嵌套获取两把不同 Key 的锁（`lock:A` 内套 `lock:B`），`ThreadLocal` 会被 `dogB` 覆盖，导致外层 `lock:A` 永远不解锁且 `dogA` 无限续命（**永久死锁**）+ 线程复用内存泄漏！
   - **正解**：直接用**方法局部变量**，天然隔离每一层调用栈：
     - 仅当 `count == 1L`（最外层首次抢锁）才创建并启动 `WatchDog`；
     - 内层重入（`count >= 2L`）`dog = null`，既不开新狗，退出时也不杀外层的狗；
     - `finally` 里先无条件 `if (dog != null) dog.stop();`（设 `stopped = true` 并 `cancel(false)`），再执行 `releaseLock()`。
3. **专用 `StringValkeyTemplate`**：避免 `ValkeyTemplate<String, Object>` 的 JSON 序列化器把数字字符串 `"6000"` 包成 `"\"6000\""` 导致 Lua `pexpire` 报错。
4. **`DefaultValkeyScript(..., Long.class)` + 安全判等**：漏传 `Long.class` 返回 `null` 会触发拆箱 NPE；判断用 `Long.valueOf(1L).equals(ret)`。
5. **守护线程池 + `setRemoveOnCancelPolicy(true)`**：
   - `thread.setDaemon(true)`：机器宕机/JVM 退出时看门狗随进程消亡，靠 TTL 自动释放，不会死锁；
   - `ScheduledThreadPoolExecutor` 默认对 `cancel()` 采用**懒删除**（等原定触发时间到点才从 `DelayedWorkQueue` 最小堆摘除），高 QPS 下易堆积大量已取消任务占内存；开启 `setRemoveOnCancelPolicy(true)`（需在 `ScheduledThreadPoolExecutor` 具体类上调用）可立即物理摘除；
   - `@PreDestroy` 必须先调 `shutdown()` 再 `awaitTermination(5, SECONDS)`，否则停机白卡满超时时间。
6. **`scheduleAtFixedRate` 核心特性与必防大坑**：
   - `FixedRate` 按“上次开始 → 下次开始”节拍调度（适合看门狗防延迟滚雪球）；`FixedDelay` 按“上次结束 → 下次开始”调度（适合 Outbox 扫表）；同一任务均严格串行、不会并发重叠；
   - **头号大坑**：回调里只要抛出任何未捕获异常，调度器会**静默永久取消**该任务，必须包 `try-catch`；
   - 周期任务不绑定固定线程，每次到期由线程池中任意空闲核心线程执行（日志中轮流出现 `watch-dog-thread-1/2/3` 属正常现象）。
7. **不吞业务异常**：通用锁组件绝不吞掉 `task.run()` / `supplier.get()` 的异常，应原样冒泡给调用方或触发外层 `@Transactional` 回滚。
8. **JUnit 多线程并发单测必用双 `CountDownLatch`**：`startGate`（发令枪同时起跑）+ `doneGate`（终点线让 `main` 线程等待全部子线程结束，防 JUnit 主线程提前退出直接杀掉 JVM）。

---

## 四、Redisson 生产避坑 & 四大分布式锁流派选型

### Redisson 面试与生产头号大坑
```java
RLock lock = redissonClient.getLock("lock:outbox:relay");
// ⚠️ 绝对不要传 leaseTime（或传 -1）！传了 tryLock(0, 30, SECONDS) 会直接关闭看门狗！
if (!lock.tryLock()) return;
```
Redisson 底层比手写版额外提供了 **Pub/Sub 阻塞唤醒（`waitTime` 零轮询等待）** 和 **Netty `HashedWheelTimer`（`O(1)` 时间轮看门狗）**。

### 四大分布式锁流派全景对比

| 方案 | 核心原理 | 一致性 | 性能 | 典型适用场景 |
|---|---|---|---|---|
| **Redis / Valkey** | Hash + Lua + Watchdog | AP（主从异步） | **极高（数万~十万 QPS）** | 互联网 90% 业务首选：定时任务防重、接口防重、缓存击穿 + 下游乐观锁兜底 |
| **ZooKeeper** | **临时顺序节点** + 只监听前驱节点（防惊群） + Session 心跳 | CP（ZAB） | 中（千级 QPS） | 强一致分布式选主、老牌分布式协调（Curator `InterProcessMutex`） |
| **etcd** | Raft + Lease 租约 + 单调 Revision + Watch | CP（Raft） | 中高（千~万级 QPS） | 云原生 K8s 生态强一致选主与协调 |
| **MySQL** | 唯一索引 `INSERT` 或 `SELECT ... FOR UPDATE` | 强一致 | 低（百~千级 QPS） | 极低频后台任务且无 Redis 环境 |
