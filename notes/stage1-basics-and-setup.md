# 第一阶段：初识现代 ES、Anolis 8 运维与写入原理（第 1–3 课）

## 第 1 课：核心概念、底层结构与 ES 9.x 新面孔

1. **为什么有 MySQL + Redis 还要 ES？**
   - MySQL `LIKE '%...%'` 左模糊索引失效、多条件动态组合索引难覆盖、无法按相关性打分排序、多维实时聚合易超时；Redis 适合简单 KV/缓存，不适合多维全文检索。
   - 业务架构中 ES 常作为 **MySQL 辅助读库**（通过 Canal / MQ / 双写同步）。
2. **现代概念对照（彻底移除 `type`）**：
   - 旧版 `Index -> Type -> Document` 已简化为 **`Index（表）-> Document（行）-> Field（列）`**；Mapping ≈ 表结构；REST 路径统一用 `_doc`。
3. **两大核心底层结构（Lucene 10）**：
   - **倒排索引（Inverted Index）**：`Term Dictionary -> Posting List`（词 → 文档 ID 列表），加速全文关键词搜索。
   - **正排列式存储（Doc Values）**：`Doc ID -> 字段值`，按列压缩存在磁盘上，利用 **OS Page Cache**，为**排序（sort）**与**聚合（aggs）**加速，几乎不占 JVM Heap。
4. **分布式基石**：
   - **Node（节点）**
   - **Primary Shard（主分片）**：类比水平分表，建好后不可直接改数量。
   - **Replica Shard（副本分片）**：类比从库容灾+读写分担，随时可调，**主副分片绝对不能落在同一节点**。
5. **ES 9.x 时代速览**：默认开启 HTTPS + 账号密码；基于 Apache Lucene 10；Java 客户端全面转向 `elasticsearch-java`（9.x 默认 `Rest5Client`）；新增 ES|QL、BBQ 向量压缩、`semantic_text`。

---

## 第 2 课：Anolis 8 环境体检、Linux 运维与 JVM 铁律

1. **目录结构对比**：
   - RPM 安装：配置 `/etc/elasticsearch/`、命令 `/usr/share/elasticsearch/bin/`、数据 `/var/lib/elasticsearch/`、日志 `/var/log/elasticsearch/`。
   - `tar.gz` 安装（当前环境 `/opt/elasticsearch-9.5.7`）：`config/`、`bin/`、`data/`、`logs/`。
2. **`network.host` vs `http.host`**：
   - ES 有两层网络：**HTTP 层（9200，客户端 REST API）** 和 **Transport 层（9300，集群节点间通信）**。
   - **`network.host`**：同时给 `http.host` 和 `transport.host` 设默认值；设为非回环 IP（如 `0.0.0.0`）会触发 **Bootstrap Checks（引导自检）**。
   - **`http.host`**：只覆盖 HTTP 层（9200），不影响 `transport.host`（9300）。
3. **Linux 系统参数**：
   - `vm.max_map_count >= 262144`：修改 `/etc/sysctl.d/99-elasticsearch.conf` 后执行 `sudo sysctl --system`。
   - `nofile >= 65536`：
     - **systemd 启动（RPM）**：改 `/etc/systemd/system/elasticsearch.service.d/override.conf` 的 `LimitNOFILE=65536` + `systemctl daemon-reload`（`limits.conf` 对 systemd 不生效）。
     - **`tar.gz` 普通用户启动（当前环境）**：改 `/etc/security/limits.d/99-elasticsearch.conf`，**必须重新登录该用户**后用 `ulimit -n` 验证。
4. **JVM 堆内存铁律与“压缩指针（Compressed OOPs）”推导**：
   - `-Xms` 必须严格等于 `-Xmx`（避免堆动态扩容停顿，否则 Bootstrap Checks 报错）。
   - 不超过物理内存 **50%**：留一半给 **OS Page Cache**（缓存倒排索引和 Doc Values）。
   - **绝对不超过 31GB（~32GB 阈值）**：HotSpot 对象 **8 字节对齐**（地址末尾 3 位永远是 `000`），压缩指针省去末尾 3 位，用 **32 位指针 + 左移 3 位（× 8）** 即可寻址 $2^{32} \times 8 = 35\text{ 位} = 32\text{ GB}$。超过 32GB 压缩指针失效，指针膨胀回 8 字节，浪费内存并拖慢 GC。**64GB 物理机最佳配置：`-Xms31g -Xmx31g`**。
5. **实操排错与集群健康**：
   - `elasticsearch.yml` 缩进错误导致 `null-valued setting found for key [...]`：注释无用空键并顶格对齐。
   - `GET /_cluster/health`：`green`（全正常）、`yellow`（主全在，有副本未分配）、`red`（有主分片未分配）；单节点建默认 `1 主 + 1 副` 索引立刻变 `yellow`。`number_of_pending_tasks` 用于排查 Master 卡顿。

---

## 第 3 课：文档 CRUD、乐观锁、Bulk 与 NRT 写入全链路

1. **写入 REST API 终极对比**：
   - 带 ID 时 `PUT` / `POST` 行为一致：`_doc/{id}` 全量覆盖/新建；`_create/{id}` 仅新建，已存在报 `409 Conflict`。
   - 不带 ID 自动生成随机 ID：**仅支持 `POST /idx/_doc`**。
   - 局部更新 / 脚本更新：**仅支持 `POST /idx/_update/{id}`**（用 `PUT` 报 `405`；文档需存在，除非带 `"doc_as_upsert": true`）。
   - **底层不可变性（Immutable）**：Lucene Segment 只读不可变，修改/删除都是标记旧文档删除 + 写新文档，后台段合并时物理清理。
2. **乐观并发控制**：`?if_seq_no=X&if_primary_term=Y`，冲突返回 `409`。
3. **`_bulk` 批量操作**：
   - 4 种动作：`index`、`create`、`update`（需包 `{"doc": ...}`）、`delete`（仅 1 行元数据）。
   - ⚠️ **无事务陷阱**：单条失败不回滚其他条，HTTP 状态码依然是 **`200 OK`**！Java 代码必须判断响应的 **`errors`（复数）** 为 `true` 时遍历 **`items`** 处理失败项；单批建议 **5MB–15MB**。
4. **近实时（NRT）写入全链路（类比 MySQL WAL）**：
   - **第 0 秒（写请求）**：同时写入 **Memory Buffer（JVM 内存）** 与磁盘 **Translog（默认每次写请求 `fsync` 落盘防丢）** → 返回成功（不可搜）。
   - **第 1 秒（`refresh`）**：Memory Buffer 打包生成 **Segment 文件** 写入 **OS Page Cache**，清空 Buffer → **立即可搜（近实时 1s 延迟来源）**。
   - **第 30 分钟 或 Translog 满 512MB（`flush`）**：对 OS Page Cache 里的现成 Segment 调用 `fsync` 落死物理磁盘，写 Commit Point，清空老 Translog。
   - **崩溃重启恢复**：读磁盘 **Translog** 重放（Replay）未 `flush` 的数据。
   - **参数取舍**：测试强一致用 `?refresh=wait_for`；**生产高频写严禁 `?refresh=true`**（碎 Segment 引发句柄暴涨和段合并 IO 风暴）。
