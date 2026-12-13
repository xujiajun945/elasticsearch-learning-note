# MySQL 8.4 → ES 9.5.7 + Valkey 9.1 生产级同步实战（Option A：Outbox + RocketMQ 5.5）

本项目基于 **Java 21 + Spring Boot 4.0 + MySQL 8.4 + Valkey 9.1.2 + RocketMQ 5.5.1 + Elasticsearch 9.5.7**，完整演示 Java 后端“数据铁三角”的生产级落地：

1. **事务一致性（Outbox 本地消息表）**：业务表 `t_product` 与消息表 `t_sync_outbox` 在同一个 MySQL 事务内提交，彻底杜绝“改库成功发 MQ 失败”丢数据；
2. **异步解耦与重试（RocketMQ 5.5.1 gRPC Proxy `8081`）**：定时中继器 `OutboxRelayJob` 投递消息（失败指数退避），`PushConsumer` 消费回查 MySQL 最新快照同步 ES；
3. **并发乱序防覆盖（ES `VersionType.External` 乐观锁）**：写入 ES 带 MySQL 递增 `version`，迟到的旧消息自动触发 `409` 被安全跳过；
4. **全量冷启动 & 24h 对账补偿**：键集游标分页 `_bulk` 全量同步 + `mget` 核对最近 24 小时版本差异自动补刷；
5. **铁三角动静分离读链路**：ES 搜低频静态列表 + Valkey 1 次 `MGET` 拼高频实时库存/秒杀价；详情页走标准 Cache-Aside（事务提交后删缓存 + 随机 TTL 防雪崩）。

---

## 一、启动前 4 步准备（在你的 Anolis 8 虚拟机执行）

### 1. MySQL 8.4 执行建库建表
执行 [sql/init.sql](sql/init.sql)（创建 `es_sync_lab` 库、`t_product`、`t_sync_outbox` 并写入 5 条商品）。

### 2. Kibana Dev Tools 创建 ES 索引与别名
执行 [es/init-index.http](es/init-index.http)（创建 `mall_product_v1` 并绑定别名 `mall_product`）。

### 3. RocketMQ 5.5.1 创建同步 Topic 与 ConsumerGroup
在 Anolis 8 的 RocketMQ 安装目录（`/opt/rocketmq-5.5.1`）执行：
```bash
# 创建普通 Topic（若想启用 app.rocketmq.fifo-enabled=true，改为 -a +message.type=FIFO）
./bin/mqadmin updateTopic -n 127.0.0.1:9876 -c DefaultCluster -t product_es_sync_topic -a +message.type=NORMAL

# 创建消费组
./bin/mqadmin updateSubGroup -n 127.0.0.1:9876 -c DefaultCluster -g product_es_sync_group
```

### 4. 配置本地密码文件（绝不提交到 Git）
复制 `src/main/resources/application-local.yml.example` 为 `src/main/resources/application-local.yml`，填入你的 MySQL / Valkey / ES 密码与地址（`application-local.yml` 已加入 `.gitignore`）。

---

## 二、启动项目并按顺序做完 5 个生产级实战实验

在 IDEA 启动 `MysqlEsSyncLabApplication`（或执行 `mvn spring-boot:run`，监听端口 `8090`）：

### 实验 1：全量游标初始化（MySQL 5 条商品 → ES `_bulk`）
```bash
curl -X POST http://localhost:8090/api/ops/sync/full
```
预期返回：`{"scanned":5,"succeeded":5,"skippedConflict":0,"failed":0}`。

### 实验 2：灌入 Valkey 高频实时库存/秒杀价 + 体验“ES + Valkey 动静分离搜索”
```bash
# 1. 更新 1001 实时库存和秒杀价（只写 Valkey，完全不碰 ES！）
curl -X PUT "http://localhost:8090/api/products/1001/realtime?stock=58&flashPrice=1999.00"
curl -X PUT "http://localhost:8090/api/products/1002/realtime?stock=120&flashPrice=1699.00"

# 2. 动静分离搜索：ES 查静态列表 + Valkey 1 次 MGET 拼最新库存与秒杀价
curl "http://localhost:8090/api/products/search?keyword=耳机&minPrice=1000&maxPrice=2500"
```
观察返回：1001 的 `basePrice=2299` 来自 ES，而 `flashPrice=1999`、`stock=58` 实时来自 Valkey！

### 实验 3：Cache-Aside 详情缓存 + Outbox → RocketMQ → ES 全链路实时改价
```bash
# 1. 第 1 次查详情（source = MYSQL_SOURCE），第 2 次查详情（source = VALKEY_CACHE）
curl http://localhost:8090/api/products/1001
curl http://localhost:8090/api/products/1001

# 2. 改价（同一事务写 MySQL version+1 + t_sync_outbox，提交后删 Valkey 缓存 -> RocketMQ 消费同步 ES）
curl -X PUT "http://localhost:8090/api/products/1001/price?price=2099.00"

# 3. 验收 Outbox 积压（全部变为 SENT）& ES/详情缓存已更新
curl http://localhost:8090/api/ops/outbox/stats
curl http://localhost:8090/api/products/1001
curl "http://localhost:8090/api/products/search?keyword=索尼"
```

### 实验 4：亲眼见证 ES `VersionType.External` 乐观锁拦截并发乱序！
```bash
curl -X POST http://localhost:8090/api/products/1002/simulate-out-of-order
```
观察返回和控制台日志：先写 `v+20 (9999.00)` 成功，后到的旧版本 `v+10 (1.00)` 被 ES 返回 `409` 拦截，ES 中安全保留新价！
*(测完记得在 MySQL 把 1002 价格随便改一次，或去 Kibana 删除 1002 再跑一次实验 5 补刷恢复正常版本号。)*

### 实验 5：模拟同步丢失 + 24 小时对账自动补偿！
1. 先在 Kibana Dev Tools 故意删掉 ES 里的 1003 号商品：`DELETE /mall_product/_doc/1003`；
2. 触发对账补偿接口：
   ```bash
   curl -X POST "http://localhost:8090/api/ops/sync/reconcile?hours=24"
   ```
3. 观察返回：`diffFound: 1, repaired: 1, repairedIds: [1003]` —— 自动抓出丢失文档并补刷回 ES！

---

## 三、下一步演进（Option B）
跑通本模块后，我们将把“触发源”从 `OutboxRelayJob` 升级为 **Anolis 8 上的 Canal 监听 MySQL 8.4 Binlog → RocketMQ 5.5.1**，下游的 `EsSyncService`（外部版本乐观锁）、`ValkeyCacheService`、对账补偿代码**一行不用改，直接复用！**
