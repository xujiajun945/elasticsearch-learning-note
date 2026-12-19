# 第六阶段：生产级铁三角全栈实战（MySQL 8.4 + RocketMQ 5.5 + Valkey 9.1 + ES 9.5.7 + Canal 1.1.8）

> **实战背景**：基于 Spring Boot 4 + Java 21 + Anolis 8 虚拟机，以 25 条高区分度商品数据（`id: 1001~1025`）为主线，手写落地完整的“数据铁三角”读写同步架构，最终完成零停机索引升级（`mall_product_v1 → v2`）与搜索相关性精排调优。
>
> **延伸分支**：
> - 分布式锁与看门狗专题加餐见 [side-quest-distributed-lock-and-watchdog.md](side-quest-distributed-lock-and-watchdog.md)
> - 主线外的零散工程问答（Linux / Valkey / Jackson / 性能直觉等）见 [appendix-engineering-qa.md](appendix-engineering-qa.md)

---

## 目录

1. [实战第 1 节：ES 9.5.7 客户端接入、TLS 证书与外部版本乐观锁](#实战第-1-节es-957-客户端接入tls-证书与外部版本乐观锁)
2. [实战第 2 节：方案 A —— Outbox 本地消息表 + RocketMQ 5.5.1 + Valkey](#实战第-2-节方案-a--outbox-本地消息表--rocketmq-551--valkey)
3. [实战第 3 节：全量游标 `_bulk`、24h 对账补偿与动静分离读链路](#实战第-3-节全量游标-_bulk24h-对账补偿与动静分离读链路)
4. [实战第 4 节：方案 B —— Canal 1.1.8 监听 MySQL 8.4 Binlog 零侵入同步](#实战第-4-节方案-b--canal-118-监听-mysql-84-binlog-零侵入同步)
5. [实战第 5 节：零停机升级 `v1 → v2` + 拼音/同义词/相关性调优](#实战第-5-节零停机升级-v1--v2--拼音同义词相关性调优)

---

## 实战第 1 节：ES 9.5.7 客户端接入、TLS 证书与外部版本乐观锁

### 1.1 ES 9.x HTTPS 证书与 SAN 白名单排坑

ES 9.x 首次启动会在 `$ES_HOME/config/certs/` 自动生成 3 个文件：
- `http_ca.crt`：HTTP 层 CA 公钥证书（给客户端校验服务端身份用）；
- `http.p12`：服务端证书+私钥（**绝不外泄**）；
- `transport.p12`：节点间 `9300` 端口内部通信证书。

**Java 客户端接入 HTTPS 的两种推荐方式**：
1. **CA 指纹（推荐，免拷文件）**：
   ```bash
   openssl x509 -fingerprint -sha256 -noout -in config/certs/http_ca.crt \
     | awk -F= '{gsub(":",""); print $2}'
   ```
   Java 侧一行加载：`TransportUtils.sslContextFromCaFingerprint(fingerprint)`。
2. **CA 证书文件**：`TransportUtils.sslContextFromHttpCaCrt(new File(".../http_ca.crt"))`。

**经典排坑：`No subject alternative names matching IP address xxx found`**
- **原因**：ES 首次启动自动签发 `http.p12` 时，只把当时网卡的 IPv4/IPv6 和主机名写进 SAN 白名单；虚拟机切换网络 IP 变更后触发 TLS 主机名校验拦截。
- **解法 A（最快，不改证书）**：查看现有证书 SAN（`openssl s_client -connect <ip>:9200 </dev/null 2>/dev/null | openssl x509 -noout -ext subjectAltName`），用里面已有的主机名（如 `DNS:anolis8`）配本机 `/etc/hosts`。
- **解法 B（重签证书，推荐静默命令行 `--silent`）**：
  ```bash
  # 1. 备份并生成新 CA（保留私钥方便以后补签）
  cp -a config/certs config/certs.bak
  ./bin/elasticsearch-certutil ca --silent --pem --days 3650 --out /tmp/http-ca.zip
  unzip -o /tmp/http-ca.zip -d /tmp/http-ca

  # 2. 用新 CA 签发包含新 IP 与域名的 http.p12（注意 --pass "" 中间是空格不是等号）
  ./bin/elasticsearch-certutil cert --silent \
    --ca-cert /tmp/http-ca/ca/ca.crt --ca-key /tmp/http-ca/ca/ca.key \
    --name http --dns anolis8,es.local,localhost --ip <新IP>,127.0.0.1,::1 \
    --days 1825 --pass "" --out /tmp/http.p12

  # 3. 替换证书并移除 keystore 里旧密码后重启 ES
  cp /tmp/http.p12 config/certs/http.p12
  cp /tmp/http-ca/ca/ca.crt config/certs/http_ca.crt
  ./bin/elasticsearch-keystore remove xpack.security.http.ssl.keystore.secure_password
  ```
  *(注：Kibana 若配置了 `elasticsearch.ssl.verificationMode: none` 无需改配置；生产严格模式需同步更新 `elasticsearch.ssl.certificateAuthorities`。)*

---

### 1.2 Spring Boot 4 + Jackson 3 下划线自动映射

`co.elastic.clients:elasticsearch-java:9.5.7` 默认提供 `Jackson3JsonpMapper`（包名 `co.elastic.clients.json.jackson.Jackson3JsonpMapper`），默认按 Java 字段原样序列化。面对 ES 下划线字段 + `dynamic: strict`，**为 ES 单独构建一个 `SNAKE_CASE` 的 `JsonMapper`**（切勿修改 Spring MVC 全局 `JsonMapper`）：

```java
JsonMapper esJsonMapper = JsonMapper.builder()
        .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
        .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(JsonInclude.Include.NON_NULL))
        .build();
config.jsonMapper(new Jackson3JsonpMapper(esJsonMapper));
```
> ES 官方 DSL 请求体走代码生成的 `JsonpSerializer`，不受 Jackson `SNAKE_CASE` 影响；该策略仅作用于业务 POJO（如 `ProductEsDoc`）。

---

### 1.3 官方 Java 客户端 3 条核心规律

1. **REST 动作 1:1 映射方法名**：`esClient.index`（`PUT /_doc/{id}` 全量 Upsert）、`create`（仅新建）、`update`（局部更新）、`delete`、`get`、`mget`、`bulk`、`search`、`searchTemplate`。
2. **链式方法自动拆分进 HTTP**：`.index()`/`.id()` 进 Path、`.version()`/`.versionType()` 进 Query 参数、`.document(pojo)` 进 JSON Body（**直接传 POJO 对象，切勿先手动转成 JSON String**，否则报 `Malformed content, must start with an object`）。
3. **异常分流**：ES 服务端 4xx/5xx 统一抛 `ElasticsearchException`（用 `ex.status() == 409` 判乐观锁冲突）；网络层故障抛 `IOException`。

---

### 1.4 为什么用 `VersionType.External` 而不用 `if_seq_no`？以及为什么不用 `_update`？

| 对比项 | `if_seq_no + if_primary_term` | `version + VersionType.External` |
|---|---|---|
| **版本号来源** | ES 内部自增 | 上游 MySQL 业务版本号 |
| **适用场景** | 以 ES 为主库的并发 CAS 修改 | **MySQL → MQ → ES 异步同步防乱序覆盖** |
| **防旧消息覆盖** | ❌ 无法分辨上游谁新谁旧（先 GET 拿最新 `seq_no` 再写会直接把新值覆盖成旧值） | ✅ 严格校验 `传入 > ES当前` 才放行，旧消息或重复消息直接 409 拦截 |
| **网络开销** | 2 次 IO（先 GET 再写） | 1 次 IO（直接随写入/Bulk 发送） |

- **为什么同步不用 `_update` 局部更新？**
  1. ES `_update` **不支持 `VersionType.External`**；
  2. Lucene 段不可变，`_update` 底层依然是读旧 `_source` + 合并 + 整条重写，性能无优势；且 `index` 天然具备“不存在即新建”的 Upsert 能力。
- **冷知识：`index.gc_deletes: 60s`**
  ES 执行 `DELETE` 后会保留 60 秒墓碑记录，防止刚删完就被迟到旧消息“诈尸”回写；60 秒内以更低版本号重写同一 `_id` 依然会触发 `409`。

---

## 实战第 2 节：方案 A —— Outbox 本地消息表 + RocketMQ 5.5.1 + Valkey

### 2.1 核心数据流与架构边界

```text
写请求 (updatePrice)
  └─ @Transactional 同一个 MySQL 事务
       ├─ ① UPDATE t_product SET price=?, version=version+1 ...（校验影响行数 > 0）
       └─ ② INSERT t_sync_outbox (status='NEW', biz_version=最新version)
  └─ TxUtils.afterCommit()（事务真正 COMMIT 后才触发）
       ├─ ③ 删 Valkey 详情缓存 product:detail:{id}（try-catch 兜底不炸业务）
       └─ ④（终极优化）异步线程池直推 RocketMQ 5.5.1，成功即标 SENT（10ms 级延迟！）

定时兜底 OutboxRelayJob（降频至 30s，外层套分布式锁防多 Pod 重跑）
  └─ ⑤ 捞取 status IN ('NEW','FAILED') AND next_retry_time <= NOW()
       AND create_time <= NOW() - INTERVAL 5 SECOND（5 秒保护窗口防与直推撞车）
       └─ 发送失败 → retry_count+1 + 指数退避（超 5 次标 DEAD 并记录真实异常）

RocketMQ 5.5.1 PushConsumer
  └─ ⑥ 收到消息 → 回查 MySQL 主库最新快照 → upsertWithExternalVersion(doc)（409 视为 SUCCESS）
  └─ ⑦ 异步兜底再删一次 Valkey 详情缓存（独立 try-catch）
```

### 2.2 事务提交后钩子（`TransactionSynchronizationManager`）的 3 个段位

- **为什么不能把删缓存/发 MQ 直接写在 `@Transactional` 方法末尾？**
  1. 事务尚未 `COMMIT` 就删缓存，并发读请求会把 MySQL 旧值回填进 Valkey 形成脏缓存；
  2. 方法末尾网络 IO 拉长 MySQL 事务持锁时间；且若提交时回滚，外部副作用无法撤回。
- **生产 3 个段位**：
  1. 封装工具类 `TxUtils.afterCommit(Runnable action, Consumer<Exception> onError)`（无事务时自动兜底直接执行）；
  2. Spring 领域事件 + `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`；
  3. 业务零侵入的 Canal Binlog CDC（事务提交才写 Binlog，天然 `AFTER_COMMIT`）。

### 2.3 本节 Code Review 踩坑清单

1. **指数退避绝不能基于旧 `next_retry_time` 累加**：若 MQ 宕机 10 分钟，旧时间 `+2s/+4s` 仍是过去时间，会在 5 秒内打满重试次数直接变 `DEAD`；必须基于 **`LocalDateTime.now().plusSeconds(1L << nextRetryCount)`** 计算。
2. **区分 `+1` 前后的阈值判断**：先 `int nextRetry = retryCount + 1;` 再判断 `nextRetry >= 5`，并将 `e.getMessage()` 写入 `last_error`。
3. **所有 `catch` 必须打印异常堆栈 `e`**，且循环体内单条发 MQ 失败不能中断整批循环。

---

## 实战第 3 节：全量游标 `_bulk`、24h 对账补偿与动静分离读链路

### 3.1 MySQL 键集游标（Keyset Pagination）与 `_bulk` 冷启动

- **键集游标**（对标 ES `PIT + search_after`）：严禁 `LIMIT offset, size` 深分页，改用主键有序游标：
  ```sql
  SELECT * FROM t_product WHERE id > #{lastId} ORDER BY id ASC LIMIT #{batchSize}
  ```
  每批更新 `lastId` 为末条记录 `id`，直到返回条数 `< batchSize` 退出，每批恒定 `O(log N)`。
- **`_bulk` 响应处理铁律**：
  - 快速通道：`if (!resp.errors())` 说明本批 100% 全成功（连 409 都没有），直接短路返回；
  - 当 `resp.errors() == true` 时**必须遍历 `resp.items()`**：区分 `item.status() == 409`（乐观锁安全跳过）与真正失败（非 409 报错打日志/告警）；
  - 发送前必须判空 `if (docs.isEmpty()) return;`，空 `_bulk` 会报 HTTP 400。

### 3.2 24h 离线对账与 `_mget` 背后的 `VersionMap` 底层机制

- **对账流程**：捞取 MySQL 最近 24h 变更商品 → 1 次 `esClient.mget`（开启 `.source(s -> s.fetch(false))` 仅拉取元数据 `_id`、`found`、`_version`，极致省带宽）→ 找出 ES 缺失或 `esVersion < mysqlVersion` 的记录 → 复用 `_bulk` 补刷。
- **为什么 `_search` 有 1 秒 `refresh` 延迟，而 `_get`/`_mget` 却能强实时查到最新数据？**
  补齐 ES 主分片完整写入链路：
  ```text
  写请求进入主分片
    ├─ ① 查 VersionMap（未命中再查 Segment）→ 校验版本号（409 在此毫秒级拦截）
    ├─ ② 写入内存 Indexing Buffer（等 1s refresh 生成可搜索 Segment）
    ├─ ③ 更新内存 VersionMap：记录 "_id -> {version, seqNo, isDelete}"
    └─ ④ 追加写入 Translog 并 fsync 落盘
  ```
  `_get` / `_mget` 默认 `realtime=true`：先查 `VersionMap`，若发现目标 `_id` 有未 `refresh` 的最新变更，立刻按需触发一次轻量 `refresh` 并返回最新状态！

### 3.3 黄金铁三角读链路：动静分离 + 缓存防穿透 + 读写边界

1. **Valkey 双 Key 动静分离（绝不混成一个大 JSON）**：
   | Valkey Key | 内容 | 变动频率 | 维护策略 |
   |---|---|---|---|
   | `product:detail:{id}` | 完整商品详情（低频静态） | 低频 | Cache-Aside + 随机抖动 TTL 防雪崩 + 短 TTL（30~60s）空占位防穿透；改价 `afterCommit` 删除 |
   | `product:rt:{id}` | 仅 `{stock, flashPrice}` | 极高频 | 库存/秒杀服务独立维护（扣库存只改 30 字节，不破坏详情缓存命中率）；生产底层落独立库存/秒杀表 |
2. **搜索列表页优雅读链路**：
   - ES 侧用 **`esClient.searchTemplate(...)`**（Mustache 模板 + `Map<String, JsonData>`，只放非空参数，彻底告别 Lambda 套娃）；
   - Valkey 侧用 **1 次 `MGET`** 批量拉取 `product:rt:{id}`；
   - **生产级 Miss 回源与降级**：收集 `MGET` 中为 `null` 的 ID → 1 次 MySQL `WHERE id IN (...)` 批量回源并 Pipeline 回填（含短 TTL 空占位）→ 入口挂 **Nacos 动态降级开关**，大促扛不住时一键关闭回源保护 MySQL。
3. **黄金铁律**：**凡是为了“写/更新”而查数据，一律直查 MySQL 主库**（绝不查缓存或只读从库），避免基于过期副本脏写覆盖。

---

## 实战第 4 节：方案 B —— Canal 1.1.8 监听 MySQL 8.4 Binlog 零侵入同步

### 4.1 Canal 定位、版本现状与 CDC 选型全景

- **原理**：伪装成 MySQL 从库（Slave），通过 `dump` 协议拉取 `ROW` 格式 Binlog，解析后推给 RocketMQ / Kafka。生产推荐使用 `canal-deployer → MQ → 自研消费者`（而非 `canal-adapter`）。
- **版本与社区现状**：最新稳定版 **`canal-1.1.8`**（2025-01 发布，**首个正式兼容 MySQL 8.4 与 `caching_sha2_password` 的版本**；1.1.7 不兼容 MySQL 8.4）。社区已进入成熟低频维护期，但在国内纯 MySQL + RocketMQ/Kafka 体系中依然轻量稳健。
- **主流 CDC 对比**：
  - **Canal**：国内纯 MySQL + RocketMQ/Kafka 轻量业务首选；
  - **Debezium**：国际最活跃开源 CDC，支持多库（MySQL/PG/Oracle/MongoDB）；
  - **Apache Flink CDC**：流批一体、全量+增量无缝衔接，适合多表实时拼宽表；
  - **云托管 DTS**：省去自建高可用与运维成本。

### 4.2 Anolis 8 部署核心要点

1. **MySQL 8.4 授权与 `server_id`**：创建专用账号授 `SELECT, REPLICATION SLAVE, REPLICATION CLIENT`；确认 `canal.instance.mysql.slaveId`（如 `1234`）与 MySQL `server_id`（默认 `1`）不冲突。
2. **小内存虚拟机保命配置**：3.6GB 虚拟机启动 Canal 1.1.8 前，务必修改 `bin/startup.sh`，将默认的 `-Xms2048m -Xmx3072m` 调小为 **`-Xms256m -Xmx512m`**，防止把 ES/MySQL 挤 OOM。
3. **关键配置**：
   - `conf/canal.properties`：`canal.serverMode = rocketMQ`、`canal.mq.flatMessage = true`、`canal.mq.servers = 127.0.0.1:9876`；
   - `conf/example/instance.properties`：`canal.instance.filter.regex=data_sync_lab\\.t_product`、`canal.mq.topic=canal_product_topic`。

### 4.3 消费端核心架构决策与踩坑复盘

1. **直接用 Canal `data` 还是只取 `id` 回查 MySQL？**
   - 单表 1:1 高吞吐流水（防打挂 MySQL）→ 直接解析 Canal `data`；
   - 多表拼 ES 宽表 / 商品搜索（中低频）→ 取 `id` 去重后 1 次 `listByIds` 批量回查 MySQL，天然支持多表拼装、自动合并高频抖动且 100% 复用方案 A 下游代码。
2. **运维手敲裸 SQL 忘改 `version` 怎么破？**
   - 商品/内容表推荐使用 **`update_time DATETIME(3) ... ON UPDATE CURRENT_TIMESTAMP(3)`** 的毫秒时间戳（`epochMilli`）作为 ES 外部版本号：只要行内容有实质变更，MySQL 内核自动推进时间戳，免疫人工漏改 `version`！同时预留 `/api/ops/sync/force/{id}` 应急强制覆盖接口。
3. **消费端 4 个必防 Bug**：
   - **409 冲突绝不能返回 `ConsumeResult.FAILURE`！** 409 代表 ES 已有更新/相同版本，必须归类为 `skippedConflict` 并返回 `SUCCESS` ACK，否则会在 RocketMQ 里死循环重试进死信队列；只有非 409 真错误或 `IOException` 才返回 `FAILURE`。
   - **清 Valkey 缓存要覆盖全部 `productIds`**（更新的和删除的都要清，不能只清 `missingIds`）。
   - **接收 Canal `data` 用极简 `IdRow(Long id)`**（或 `Map`），避免直接反序列化为驼峰业务实体踩下划线/全字符串类型坑。
   - **`@PostConstruct` 启动消费者失败必须重抛异常（Fail-Fast）**，绝不静默吞掉假装启动成功。

---

## 实战第 5 节：零停机升级 `v1 → v2` + 拼音/同义词/相关性调优

### 5.1 `analysis-pinyin` 9.5.7 实战与“单字母污染”排坑

- **安装**：`./bin/elasticsearch-plugin install https://get.infini.cloud/elasticsearch/analysis-pinyin/9.5.7` 后重启 ES。
- **核心参数 3 组速查（无需死记，用时复制）**：
  1. **中文转拼音（以 `"索尼"` 为例）**：开 `keep_joined_full_pinyin: true`（`suoni`）+ `keep_first_letter: true`（`sn`）；关 `keep_full_pinyin`、`keep_separate_first_letter`、`keep_original`。
  2. **非中文英文/数字（以 `"WH1000"` 为例）**：开 `keep_none_chinese: true` + `keep_none_chinese_together: true`；**必关 `none_chinese_pinyin_tokenize: false`**（防止英文型号被当拼音切散）。
  3. **常规清洁**：`remove_duplicated_term: true`；`lowercase` 可直接交给外层 analyzer 的原生 `"lowercase"` filter。
- **`_analyze` 实测抓出的“单字母污染”大坑与修法**：
  - **现象**：用 `ik_max_word` 配 `pinyin_filter` 时，细粒度切出的单字（如 `"无"`）经 `keep_first_letter` 会产生单字母 `"w"`，导致用户敲 `w` 误召回全库！
  - **生产标准修法**：`ik_pinyin_index` 换用 **`ik_smart`** + `none_chinese_pinyin_tokenize: false` + 末尾追加 ES 原生 **`length` 过滤器（`min: 2`）**，一刀砍光所有单字母噪音！
- **拼音两条铁律**：只放子字段（`title.pinyin`、`brand.pinyin`）且查询给低权重；`search_analyzer` 必须设为 `standard`（严禁对用户输入中文再转拼音，防同音词串词）。

### 5.2 ES 9 动态同义词 API 与查询期 vs 索引期权衡

- **ES 9 原生动态同义词（Basic 免费可用）**：
  先 `PUT /_synonyms/mall_synonyms` 定义规则集，再在索引的 **`search_analyzer`** 中配置 `type: "synonym_graph"` + `synonyms_set: "mall_synonyms"` + `updateable: true`。之后每次调用 `PUT /_synonyms/mall_synonyms` 增改规则，ES **自动全节点热重载，零重建、秒生效**！
- **深度辨析：为什么新增 `"大法, 索尼"` 后搜 `"大法"` 行、搜 `"dafa"` 不行？**
  - `"大法"` 走主字段 `search_analyzer`（`ik_synonym_search`）实时扩展成 `"索尼"` 命中；
  - `"dafa"` 在同义词表里无定义，且 `title.pinyin` 索引期只存了原标题 `"索尼"` 的拼音（`suoni`/`sn`）、未存 `dafa`。
  - **最轻解法**：直接把高频拼音别名加进动态同义词规则：`"大法, dafa, 索尼"`，1 秒热生效。
- **为什么生产 90% 选查询期同义词，不用索引期同义词？**
  索引期（`type: "synonym"`）无法热更新（加词必全量 `_reindex`）、倒排体积膨胀 2~5 倍、不支持多词短语词图（`synonym_graph`）且污染 BM25 IDF；仅在“百年不变的多对一归一（如 `沪 => 上海`）”场景才考虑索引期。

### 5.3 ES 常用 Token Filter 高频 9 大 `type` 速查

| 分类 | `type` | 作用与核心参数 |
|---|---|---|
| **清洗标准化** | `lowercase` / `stop` / `asciifolding` | 转小写 / 剔除停用词（`stopwords`） / 去重音与全角转半角 |
| **长度与去重** | `length` / `unique` / `truncate` | 按长度过滤（`min`/`max`） / 去重词元 / 截断超长词 |
| **召回扩展** | `synonym_graph` / `edge_ngram` / `pinyin` | 动态查询同义词 / 前缀补全（`min_gram`/`max_gram`） / 中文拼音插件 |
| **英文型号增强** | `word_delimiter_graph` / `stemmer` | 拆驼峰与型号连字符 / 英文词干还原 |

### 5.4 零停机迁移与 Mustache 相关性精排模板

1. **无损迁移与原子切流**：
   - `POST /_reindex`（目标加 `"version_type": "external"` 完整保留 `_version`）将 `v1` 灌入 `v2`；
   - `POST /_aliases` 原子 `remove v1` + `add v2` 切换 `mall_product` 别名（Java 代码零修改零停机；旧索引保留 24h 以便秒级回滚）。
2. **相关性精排模板（`PUT /_scripts/product_search_tpl`）**：
   - **多字段权重梯度**：`multi_match` 覆盖 `["title^3", "brand.text^2", "title.pinyin^0.6", "brand.pinyin^0.5"]`（注意用 `brand.text` 而非 `keyword` 主字段，才能触发同义词与小写匹配）；
   - **`function_score` 双规则**：
     - `field_value_factor`（`sales`, `factor: 0.1`, **`modifier: "log2p"`**, `missing: 0`）：对数平滑销量，同时保证 `sales=0` 的新品（`1025`）不会得分归零；
     - `filter: { term: { category: "配件" } }` 配平级 **`"weight": 0.15`**：精准压低 `1010` 清洁笔、`1023` 收纳包，确保搜 `"耳机"` 时真正耳机与同义词召回的 `1005` 降噪豆稳居前排！
   - **Mustache 防坑**：`minPrice` 与 `maxPrice` 拆成两条独立可选 `range` 放进 `filter`，避免单边传参渲染出非法 JSON。
