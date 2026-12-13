# Elasticsearch 9.5.7 实战课程学习手册 & 进度归档（第 1–13 课全 + 专题强化）

> **文档用途**：本文件完整合并了第 1–13 课全部教学内容、Anolis 8 实操排错记录、Search Template（Mustache）/ Painless 专题强化、底层原理深度问答、三次阶段测验成绩与当前学习断点，方便随时查阅与无缝续课。

---

## 一、角色设定与学员档案

- **教学角色**：AI 老师 ↔ Java 后端学员（从第 1 课起系统学习最新 Elasticsearch 9.x）
- **学员背景**：
  - 资深 Java 后端程序员，非常熟悉 MySQL、Redis；多年前用过旧版 ES（已遗忘大半）。
  - 学习侧重点：**Java 业务开发为主，结合 Linux 生产运维知识**。
- **实验环境**：
  - 宿主机：Windows；虚拟机：**Anolis 8**（RHEL 8 兼容系）。
  - 部署方式：暂不用 Docker，已在虚拟机上以 `tar.gz` 方式（`es` 用户，目录 `/opt/elasticsearch-9.5.7`）安装好 **Elasticsearch 9.5.7（Basic 免费版）**、**Kibana 9.5.7** 与 **`analysis-ik` 9.5.7**。
- **教学约定**：
  - 做减法、拒绝填鸭：每课只讲 1~2 个核心主题，结合 MySQL / Redis 类比。
  - 节奏：**概念/原理 → Dev Tools 动手实操 → 踩坑纠偏 → 随堂小测（1~2 题）**。

---

## 二、课程总大纲与当前进度

- **第一阶段：初识现代 ES 与实验环境搭建**
  - [x] 第 1 课：Elasticsearch 核心概念、倒排/正排结构与 9.x 时代变化
  - [x] 第 2 课：Anolis 8 本地 ES 9.5.7 & Kibana 环境体检、核心目录、JVM 与安全配置
  - [x] 第 3 课：文档 CRUD、乐观锁、Bulk 批量操作与近实时（NRT）写入原理
- **第二阶段：数据建模、分词与生命周期**
  - [x] 第 4 课：Mapping 映射设计与常见踩坑（`text`/`keyword`、`nested`、`scaled_float` 等）
  - [x] 第 5 课：Analyzer 分词器原理、IK 中文分词与 `_synonyms` 热更新实战
  - [x] 第 6 课：Alias 别名零停机迁移、`Index Template`、`Data Stream` 与现代生命周期管理（含 `_reindex` 丢 mapping 排坑）
  - [x] **期中复盘与大测验（第 1–6 课）**（成绩：**56.5 / 60，约 94 分**）
- **第三阶段：经典检索与聚合分析**
  - [x] 第 7 课：Query DSL 核心检索、`nested` + `inner_hits` 与深分页正解（`PIT` + `search_after`）
  - [x] 第 8 课：`multi_match`、`function_score`（`field_value_factor`/`log1p`/`log2p`）调优、`highlight` 高亮与自动补全选型
  - [x] 第 9 课：Aggregations 多维聚合、`post_filter` + `aggs.filter` + `global` 电商筛选联动与架构选型边界
- **第四阶段：ES 9.x 前沿核心**
  - [x] 第 10 课：新一代管道查询语言 **ES|QL**（告别套娃 JSON、`LOOKUP JOIN` 实时关联、全景语法速查）
  - [x] **阶段综合大测验（第 1–10 课）**（成绩：**94.5 / 100**）
  - [x] 第 11 课：向量检索与 **BBQ（Better Binary Quantization）** / DiskBBQ
  - [x] 第 12 课：`semantic_text` 端到端语义搜索与混合检索（BM25 + 向量 + RRF）
- **专题强化：实战刷题、Mustache 模板与 Painless 速记**
  - [x] 两轮实战强化（12 题 + 5 题）与 Search Template（`/_scripts` + Mustache）、Painless 10 分钟速记、ES SQL
  - [x] **极客书城期末综合大测试（100 分实操）**（成绩：**86 / 100**）
- **第五阶段：Java 客户端实战、分布式架构与运维**
  - [x] 第 13 课（上）：Java 官方客户端 `co.elastic.clients:elasticsearch-java:9.5.7`（`Rest5Client`、`ObjectsEsqlAdapter` 与代码拆解最佳实践）
  - [x] 第 13 课（下）：分布式读写路由原理与分片容量规划铁律（待完成随堂小测） ⬅️ **当前断点**
  - [ ] 第 14 课：Snapshot 快照备份、Red/Yellow 排障、慢查询诊断与容器化迁移（Docker）
- **第六阶段：综合毕业实战（三选一，待解锁）**
  - [ ] 方向 A：电商多维搜索与智能推荐系统 / 方向 B：日志与安全可观测平台 / 方向 C：AI 知识库 RAG 检索引擎

---

## 三、第 1–13 课完整核心笔记与问答精华

### 第 1 课：核心概念、底层结构与 ES 9.x 新面孔

1. **为什么有 MySQL + Redis 还要 ES？**
   - MySQL `LIKE '%...%'` 左模糊索引失效、多条件动态组合索引难覆盖、无法按相关性打分排序、多维实时聚合易超时；Redis 适合简单 KV/缓存，不适合多维全文检索。
   - 业务架构中 ES 常作为 **MySQL 辅助读库**（通过 Canal / MQ / 双写同步）。
2. **现代概念对照（重要变化：彻底移除 `type`）**：
   - 旧版 `Index -> Type -> Document` 已简化为 **`Index（表）-> Document（行）-> Field（列）`**；Mapping ≈ 表结构；REST 路径统一用 `_doc`。
3. **两大核心底层结构（Lucene 10）**：
   - **倒排索引（Inverted Index）**：`Term Dictionary -> Posting List`（词 → 文档 ID 列表），加速全文关键词搜索。
   - **正排列式存储（Doc Values）**：`Doc ID -> 字段值`，按列压缩存在磁盘上，利用 **OS Page Cache**，为**排序（sort）**与**聚合（aggs）**加速，几乎不占 JVM Heap。
4. **分布式基石**：
   - **Node（节点）**、**Primary Shard（主分片，类比水平分表，建好后不可直接改数量）**、**Replica Shard（副本分片，类比从库容灾+读写分担，随时可调，且主副分片绝对不能落在同一节点）**。
5. **9.x 时代速览**：默认开启 HTTPS + 账号密码；基于 Apache Lucene 10；Java 客户端全面转向 `elasticsearch-java`（9.x 默认 `Rest5Client`）；新增 ES|QL、BBQ 向量压缩、`semantic_text`。

---

### 第 2 课：Anolis 8 环境体检、Linux 运维与 JVM 铁律

1. **目录结构对比**：
   - RPM 安装：配置 `/etc/elasticsearch/`、命令 `/usr/share/elasticsearch/bin/`、数据 `/var/lib/elasticsearch/`、日志 `/var/log/elasticsearch/`。
   - `tar.gz` 安装（当前环境 `/opt/elasticsearch-9.5.7`）：`config/`、`bin/`、`data/`、`logs/`。
2. **`network.host` vs `http.host`（深度确认）**：
   - ES 有两层网络：**HTTP 层（9200，客户端 REST API）** 和 **Transport 层（9300，集群节点间通信）**。
   - **`network.host`**：同时给 `http.host` 和 `transport.host` 设默认值；一旦设为非回环 IP（如 `0.0.0.0`），会触发 **Bootstrap Checks（引导自检）**。
   - **`http.host`**：只覆盖 HTTP 层（9200），不影响 `transport.host`（9300）。
3. **Linux 系统参数（`vm.max_map_count` 与 `nofile`）**：
   - `vm.max_map_count >= 262144`：修改 `/etc/sysctl.d/99-elasticsearch.conf` 后执行 `sudo sysctl --system`。
   - `nofile >= 65536`：
     - **systemd 启动（RPM）**：改 `/etc/systemd/system/elasticsearch.service.d/override.conf` 的 `LimitNOFILE=65536` + `systemctl daemon-reload`（`limits.conf` 对 systemd 不生效）。
     - **`tar.gz` 手动普通用户启动（当前环境）**：改 `/etc/security/limits.d/99-elasticsearch.conf`，**必须重新登录该用户**后用 `ulimit -n` 验证。
4. **JVM 堆内存铁律与“压缩指针”深度推导**：
   - `-Xms` 必须严格等于 `-Xmx`（否则 Bootstrap Checks 报错：`initial heap size [...] not equal to maximum heap size [...]; this can cause resize pauses`）。
   - 不超过物理内存 **50%**：留一半给 **OS Page Cache**（缓存磁盘上的倒排索引和 Doc Values）。
   - **绝对不超过 31GB（~32GB 阈值）**：因为 **Compressed OOPs（压缩对象指针）**！
     - 64 位 JVM 指针原本占 8 字节；开启压缩指针后，利用 HotSpot 对象 **8 字节对齐**（地址末尾 3 个 bit 永远是 `000`），省去末尾 3 位不存，用 **32 位指针 + 左移 3 位（× 8）** 即可寻址 $2^{32} \times 8 = 35\text{ 位} = 32\text{ GB}$ 内存。
     - 超过 32GB 压缩指针失效，指针膨胀回 8 字节，浪费大量内存并拖慢 GC。64GB 物理机最佳配置为 `-Xms31g -Xmx31g`。
5. **实操排错记录**：
   - `elasticsearch.yml` 报错 `null-valued setting found for key [xpack.security.http.ssl.xpack.security.transport.ssl]`：YAML 缩进把平级键嵌套成了空子键，注释无用空键并顶格对齐即可。
   - `warning: ignoring JAVA_HOME=...; using bundled JDK`：正常提示，无需处理。
   - `GET /_cluster/health` 字段含义：`green`（全正常）、`yellow`（主全在，有副本未分配）、`red`（有主分片未分配）；单机建默认 1 主 1 副索引会变 `yellow`。

---

### 第 3 课：文档 CRUD、乐观锁、Bulk 与 NRT 写入全链路

1. **写入 REST API 终极对比**：
   - 带 ID 时 `PUT` 和 `POST` 行为完全一样：`_doc/{id}` 全量覆盖/新建，`_create/{id}` 仅新建（存在报 `409 Conflict`）。
   - 不带 ID 自动生成随机 ID：**仅支持 `POST /idx/_doc`**。
   - 局部更新 / 脚本更新：**仅支持 `POST /idx/_update/{id}`**（用 `PUT` 报 `405`；文档需存在，除非带 `"doc_as_upsert": true`）。
   - 底层不可变性（Immutable）：Lucene Segment 只读不可变，所有修改/删除都是先标记旧文档删除 + 写新文档，后台段合并时物理清理。
2. **乐观并发控制**：使用 **`?if_seq_no=X&if_primary_term=Y`**，冲突返回 `409`。
3. **`_bulk` 批量操作**：
   - 4 种动作：`index`、`create`、`update`（包 `{"doc": ...}`）、`delete`（仅 1 行元数据）。
   - ⚠️ **无事务陷阱**：某条失败不会回滚其他条，外层 HTTP 状态码依然是 **`200 OK`**！Java 代码必须检查响应的 **`errors`（复数）** 为 `true` 时遍历 **`items`** 处理单条失败；单批体积建议 **5MB–15MB**。
4. **近实时（NRT）写入全链路（类比 MySQL WAL）**：
   - **第 0 秒（写请求）**：同时写入 **Memory Buffer（JVM 内存）** 与磁盘 **Translog（默认每次写请求 `fsync` 落盘防丢）** → 返回成功（此时不可搜）。
   - **第 1 秒（`refresh`）**：Memory Buffer 生成 **Segment 文件** 写入 **OS Page Cache**，清空 Buffer → **立即可搜（近实时 1s 延迟来源）**。
   - **第 30 分钟 或 Translog 满 512MB（`flush`）**：对 OS Page Cache 里的现成 Segment 调用 `fsync` 落死到物理磁盘，写 Commit Point，清空老 Translog。
   - **崩溃重启恢复**：读取磁盘 **Translog** 重放（Replay）未 `flush` 的数据恢复 Segment。
   - **参数取舍**：测试强一致可用 `?refresh=wait_for`；**生产高频写严禁 `?refresh=true`**。

---

### 第 4 课：Mapping 映射设计与业务建模

1. **Dynamic Mapping**：生产核心业务表建议 `"dynamic": "strict"` 防字段爆炸和类型猜错（已有字段类型不可改，只能用 `PUT /idx/_mapping` 新增字段）。
2. **`text` vs `keyword`**：`text` 分词全文搜（无 Doc Values）；`keyword` 不分词精确匹配/排序/聚合（有 Doc Values）；双修用 **`fields`** 多字段（如 `brand.raw` + `ignore_above`）。
3. **实用字段技巧**：
   - `date`：`format: "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"`。
   - **金额 `scaled_float`**：如 `scaling_factor: 100`（按整数存“分”，避免浮点精度丢失）。
   - **只展示不搜索**：`"index": false`（纯展示长字符串可再加 `doc_values: false`）。
   - **对象数组防交叉串行**：普通 `object` 会将数组拍平导致属性错配；需要数组内多属性联合绑定查询时（如 `skus` 的 `color` + `size`）必须用 **`"type": "nested"`**。

---

### 第 5 课：Analyzer 分词器、IK 插件与同义词热更新

1. **三道工序流水线**：`Character Filter`（0+）→ `Tokenizer`（有且仅有 1 个）→ `Token Filter`（0+）。
2. **IK 分词器（`analysis-ik` 9.5.7）**：
   - 黄金搭配：**写入用 `analyzer: "ik_max_word"`（细粒度保召回），查询用 `search_analyzer: "ik_smart"`（粗粒度保意图精准）**。
   - **新词扩展词典**：`IKAnalyzer.cfg.xml` 配置 `ext_dict` 或 `remote_ext_dict`（每 60s `HTTP HEAD` 探测 `Last-Modified` / `ETag`）。
3. **ES 8.10+ / 9.x 原生 Synonyms API（推荐）**：
   - `PUT /_synonyms/{set_id}`（默认上限 10 万条规则，支持单条 `PUT/DELETE`）。
   - 索引引用：**必须配 `"synonyms_set": "{set_id}"` 且必须同时加 `"updateable": true`**，**且严格只能挂在 `search_analyzer` 上**。更新词库后全集群自动广播热重载。

---

### 第 6 课：Alias 别名、索引模板、Data Stream 与生命周期

1. **Alias（别名）零停机升级**：Java 代码永远绑定别名 → 建新索引 → 异步 `POST /_reindex?wait_for_completion=false`（查 `_tasks`）→ `POST /_aliases` 同一请求**原子 `remove` 旧索引 + `add` 新索引**。
   - ⚠️ **`_reindex` 高危排坑铁律**：**`_reindex` 只复制 `_source` 数据，绝不复制源索引的 `settings` 和 `mappings`！** 未先手动 `PUT` 建目标索引就直接 `_reindex` 会触发自动建空壳索引，把 `dense_vector` 映射成普通 `float`（随后 `knn` 报 `[knn] queries are only supported on [dense_vector] fields`），并丢失 `nested`、分词器与同义词配置。
2. **Index Template**：`PUT /_index_template/{name}`（`index_patterns`、`priority`）。
3. **Data Stream & Data Stream Lifecycle（9.x 亮点）**：
   - 适用**只追加时序日志**（必带 `@timestamp`，不支持普通修改更新；业务主表仍用普通索引 + Alias）。
   - 模板配置 `"data_stream": {}` 和 `"lifecycle": { "data_retention": "30d" }` 自动滚动与过期清理。
   - ⚠️ **铁律**：模板只在创建那一瞬间生效，不会回溯已建好的数据流（已有补挂用 `PUT /_data_stream/{name}/_lifecycle`）；删除顺序：**先删 Data Stream，再删 Template**。

---

### 第 7 课：Query DSL 核心检索、`nested` 与深分页正解

1. **核心实验索引**：`shop_products` / `product_test_v3`（别名 `test`）/ `book_v1`（别名 `book`）。
2. **Query Context vs Filter Context**：
   - **`bool.must`**：参与 BM25 算分，无缓存（放 `match`/`multi_match` 全文搜）。
   - **`bool.filter` / `must_not`**：**不算分 + Bitset 自动缓存**（精确状态 `term`/`terms`、范围 `range` 必须放这里；测自定义分词器需带索引名 `POST /book/_analyze`）。
3. **`nested` 嵌套对象查询与聚合**：Lucene 底层把 `nested` 数组元素存为独立隐藏子文档，查询必须用 `nested` + `path`（配合 `inner_hits: {}` 返回命中的子 SKU），聚合必须先包一层 `nested: { path: "skus" }` 再做子 `terms`/`sum`。
4. **深分页全方案对比**：
   - `from + size`（默认上限 `10000`）：C 端仅展示前 100 页；严禁盲目调大 `max_result_window`（协调节点归并易 OOM）。
   - **`PIT` + `search_after`**：生产全量导出/无限滚动正解。`POST /idx/_pit?keep_alive=1m` 建快照 → **带 `pit` 查询时 URL 必须用 `POST /_search`（不带索引名）** → 排序末尾加唯一 tie-breaker（业务唯一键如 `book_id` 或 `_shard_doc`）防同分漏读 → 用完 `DELETE /_pit` 释放。

---

### 第 8 课：相关性算分 BM25、`multi_match`、`function_score` 与高亮

1. **BM25 三直觉**：TF 词频（有饱和上限，防标题党堆词）、IDF 逆文档频率、字段长度归一化。
2. **`multi_match` 多字段加权**：用 `"fields": ["title^3", "author.text"]` 让标题权重 3 倍于作者（别拆成 `bool.must` 变严格 AND）。
3. **`function_score` + `field_value_factor` 深度调优**：
   - 公式：先算 $\text{func\_score} = \text{modifier}(\text{factor} \times \text{field})$，再按 `boost_mode`（`multiply`/`sum`/`replace`）与 BM25 合并。
   - **关键参数**：`field` 必须是数值字段（如 `sales`）；`modifier` 用 `log1p` 压平百倍销量差距（若存在 0 销量且用 `multiply`，优先 **`log2p`** 防清零）；配 `factor`（如 `0.2`）、`missing` 兜底、`max_boost` 封顶防刷单；调试算分加 **`?explain=true`**。
4. **`highlight` 高亮**与**自动补全选型**（`search_as_you_type` vs `completion`）。

---

### 第 9 课：Aggregations 多维聚合与电商筛选联动（`post_filter`）

1. **MySQL 思维映射**：Metrics（`stats`/`avg`/`sum`/`cardinality`）与 Bucket（`terms`/`range`/`date_histogram`）；一次请求可并列写多个顶层聚合。
2. **生产 3 条铁律**：省流必加 `"size": 0`；`text` 无 Doc Values 不能直接分桶（改用 `keyword`）；`date_histogram` 必加 `"time_zone": "+08:00"` 与 `"min_doc_count": 0`。
3. **电商多维筛选联动（`post_filter` + `aggs.filter` + `global`）**：
   - 执行顺序：**`query`（过滤 `hits` + `aggs`）→ `aggs`（统计筛选栏计数，多维联动先 `filter` 再挂子 `terms`；`global` 跳出 `query` 算全站基准）→ `post_filter`（只过滤最终 `hits` 列表，不影响 `aggs`）**。
   - ⚠️ 没有 `aggs` 时别用 `post_filter`；`post_filter` 不参与相关性打分。
4. **监控大盘与报表架构选型边界**：交易/财务对账 → **MySQL**；日志/搜算一体运营大盘 → **ES**；纯数值监控 → **Prometheus**；百亿级 SQL BI → **ClickHouse / Doris**。

---

### 第 10 课：ES|QL 新一代管道查询语言（已通关）

1. **核心价值**：
   - 告别 20 行嵌套 JSON DSL，改用 **SQL + Linux 管道 `|`**（像 Java Stream 从上往下流转）。
   - 底层不是 DSL 语法糖，而是全新**向量化列式计算引擎**，支持 `EVAL` 派生列与 `LOOKUP JOIN` 实时关联。
2. **协议设计问答（为什么 `columns` 与 `values` 分开返回？）**：
   - 表头（列名+类型）只传一次，`values` 传纯二维数组，避免键名重复传输上万遍，大幅省带宽和解析 CPU（与 MySQL JDBC `ResultSetMetaData + 行数据` 同理）。
   - Dev Tools 调试加 `?format=txt` 可直接输出对齐 ASCII 表格；Java 客户端用 `ObjectsEsqlAdapter` 一行自动映射为 POJO，无需手拼。
3. **5 条最易踩坑的语法铁律**：
   - 管道顺序严格生效：**`KEEP` 放在 `SORT` 前面会丢掉排序列导致报错**！习惯顺序：`FROM → WHERE → LOOKUP JOIN → EVAL → STATS → SORT → LIMIT`。
   - 字符串**一律双引号 `""`**（不能单引号）；判等用 **`==` / `!=`**。
   - 判空必须用 **`IS NULL` / `IS NOT NULL`**（`tier != NULL` 永远返回 `NULL`，会导致 `WHERE` 过滤掉全部行！）。
   - 排序中 ES|QL 默认把 `NULL` 当“最大值”，`DESC` 时 `NULL` 排第一，需加 **`NULLS LAST`**（支持多字段排序：`SORT a DESC NULLS LAST, b ASC`）。
   - Java 生产防注入：使用 **`?` 占位符 + `"params": [...]`**，并在请求体顶层统一传 `"time_zone": "+08:00"`。
4. **`LOOKUP JOIN` 实时关联维表（ES 9.x 杀手锏）**：
   - 行为等价 SQL **`LEFT OUTER JOIN`**；维表随时可写、改完即生效（替代老式静态 Enrich Policy）。
   - **硬性前置条件**：右表（维表）建索引时必须设置 **`"index.mode": "lookup"`**（静态配置不可改；强制单主分片，定位“大事实表关联中小维表”，避免亿级大表全网 Shuffle 拖垮集群）；关联键为 `keyword`/数值/IP。
   - **实操排错记录**：没先跑 `PUT /brand_info` 直接跑 `_bulk`，触发 ES 自动建索引生成了 `standard` 模式，报 `Lookup Join requires a single lookup mode index; [brand_info] resolves to [brand_info] in [standard] mode` → `DELETE` 后按顺序重建即可。
5. **与 Query DSL 选型边界**：报表/日志/`EVAL`/`LOOKUP JOIN`/常规检索优先 **ES|QL**；复杂 `function_score`、`highlight`、`nested`、`search_after`+PIT 深分页、复杂向量混合调优仍用 **Query DSL**。

---

### 第 11 课：向量检索与 BBQ / DiskBBQ（已通关）

1. **第一性原理（Embedding 与向量检索）**：
   - 解决传统倒排索引“语义相同、字面零重合”和“图片/音频非文本无法分词”的死穴。
   - **Embedding 模型**如同“反向哈希函数”：`float[] embed(input)`，意思/长相越接近，输出的 `float[N]` 语义坐标在空间里越近。
   - **铁律**：写入和查询必须使用**同一个** Embedding 模型；升级模型必须全量重算向量 → 建新索引 → Alias 原子切换。
   - ES 字段类型 **`dense_vector`**，核心近似最近邻算法 **HNSW**（类比 Redis 跳表的多维空间版）。
2. **ES 9.x 省内存王炸 —— BBQ（Better Binary Quantization，`bbq_hnsw`，免费 Basic 版可用）**：
   - 传统 `float32` 向量极度烧内存（1 亿条 1024 维 ≈ `400 GB+` RAM）；BBQ 压成 1-bit 后仅需 ~`13~15 GB`（省 ~95% / 32 倍压缩）。
   - **4 招核心底层机制**：① 减质心均值中心化再切 0/1；② 非对称量化（文档 1-bit × 查询 4-bit，SIMD 位运算并行算点积）；③ 预存十来字节误差修正因子；④ **内存过采样（Oversampling）+ 回磁盘读原 `float32` 向量二次精排（Rescore）**，内存省 95% 且精度几乎不掉！
   - **ES 9.5.7 实操约束**：`bbq_hnsw` 要求 `dims >= 64`（低于 64 维报错 `bbq_hnsw does not support dimensions fewer than 64`），小维度教学演示需显式设 `"index_options": { "type": "hnsw" }`；生产 `>= 384` 维默认自动走 `bbq_hnsw`。
   - **DiskBBQ（`bbq_disk`，ES 9.2+）**：层次 K-means 按簇存盘，彻底打破内存天花板，但需 **Enterprise 订阅**。
3. **`similarity` 的两处含义与阈值避坑**：
   - **Mapping 里的 `similarity`**：距离度量尺子 —— `cosine`（只看方向不看长短，文本默认）、`dot_product`（向量单位归一化后与 cosine 等价且更快）、`l2_norm`（欧氏距离）。
   - **查询里的 `knn.similarity`**：最低相似度门槛，砍掉 `knn` 凑数返回的无关低分结果！
   - ⚠️ **换算公式**：`knn.similarity` 卡的是**原生余弦值**（`[-1, 1]`），而返回的 `_score = (1 + cosine) / 2`，反推公式 **`similarity = 2 × _score - 1`**；不同模型分数分布不同，生产应抽样正负样本定分界线后配进配置中心（或用顶层 `min_score` 直接卡 `_score`）。

---

### 第 12 课：`semantic_text` 与混合检索（BM25 + 向量 + RRF，已通关）

1. **`semantic_text`**：ES 9.x 全自动语义字段，写入自动长文切块（Chunking）+ 调推理端点转向量 + 建最优索引，查询直接传纯文本。但依赖 Inference API / ML 推理，自建开源 **免费 Basic 版受订阅限制**；国内自建免费版主力仍是 Java 应用层调开源/云端 Embedding + 存 `dense_vector`。
2. **混合检索（BM25 + kNN）的两大融合方案**：
   - **核心难题**：BM25 分数无上限（`0 ~ 30+`），向量 `cosine` 分数仅在 `0 ~ 1`，裸加会淹没向量。
   - **方案 A：RRF（Reciprocal Rank Fusion，倒数排名融合）**：抛弃原始分数只看排名，$\text{RRF\_Score}(d) = \sum \frac{1}{k + \text{rank}_i(d)}$（$k=60$），无需调权重系数！ES 服务端原生 `retriever.rrf` 属 **Enterprise 付费特性**；**免费 Basic 版大厂标配解法**：Java 并发查 BM25 Top 50 + kNN Top 50，在 **Java 内存里 10 行代码自己算 RRF 融合**（可选再接开源 Reranker 精排）。
   - **方案 B：单请求 `query + knn + boost`**（免费 Basic 版原生支持）：1 次请求按 `boost` 加权相加；⚠️ **线上必防坑**：顶层 `query` 和顶层 `knn` 是独立召回取并集，硬过滤条件（如 `status = "1"`）**两边都必须同步加**，否则下架商品会从漏过滤的那一路混入！

---

### 专题强化：Search Template（Mustache）、Painless 速记与极客书城大测（86/100）

1. **Search Template & Mustache 无逻辑模板**：
   - `PUT /_scripts/<id>`（复数）是集群级全局脚本仓库，不绑定索引；支持策略与 Java 发版解耦及 A/B 实验。
   - 无逻辑原则：不支持 `==`/`>`/`&&`，只认真假值（`null`/`false`/`""`/`[]` 为假，**数字 `0` 为真**）。
   - 核心语法与实测坑：`{{#x}}` 对数组是循环（需用对象包数组再判断）；`{{^x}}` 为假值分支（闭合标签永远是 `{{/x}}`）；**`{{#toJson}}` 仅对数组/对象有效，普通字符串必须手动加双引号 `"{{keyword}}"`**！
   - 上线前必用 `POST /_render/template` 预渲染验证，正式调用务必带索引 `POST /idx/_search/template`。
2. **Painless 脚本 10 分钟速记**：
   - 变量一律走 `params.xxx` 防反复编译限流；改文档用 `ctx._source.xxx`（如 `_update_by_query?conflicts=proceed`）；查/排/打分用 `doc['xxx'].value`（先判空 `.size() > 0`，严禁用 `params._source`）；临时列用 `runtime_mappings` + `emit()`；聚合二次计算用 `bucket_script`。
3. **ES SQL**：`POST /_sql?format=txt` 与翻译调试接口 `POST /_sql/translate`；显式列名，中文 `MATCH` 少开 `fuzziness=AUTO`。

---

### 第 13 课（上）：Java 官方客户端 `elasticsearch-java:9.5.7` 实战（已完成）

1. **ES 9.x 客户端 3 大升级**：强制 **Java 17+**；底层换装 **`Rest5Client`**（Apache HttpClient 5，单依赖 `co.elastic.clients:elasticsearch-java:9.5.7`）；**全局单例 Bean**（线程安全，配合 `@Bean(destroyMethod = "close")`）。
2. **核心 API 速览**：
   - 5 行极简 HTTPS 连接：`TransportUtils.sslContextFromHttpCaCrt(...)` / `sslContextFromCaFingerprint(...)` + `ElasticsearchClient.of(...)`。
   - Bulk 写入必检查 `if (bulkResp.errors())` 遍历 `bulkResp.items()`；高吞吐异步攒批用 `BulkIngester`。
   - ES|QL 一行映射 Java Record/POJO：`client.esql().query(ObjectsEsqlAdapter.of(BrandReport.class), ...)` + `params(...)`。
3. **破除“Lambda 套 Lambda 可读性差”的 3 招工程实践**：
   - 动态条件拆成独立的 `Query.of(...)` 变量 / `List<Query>` 拍平组装；
   - 报表/聚合/常规检索直接用 **ES|QL 文本块 + `ObjectsEsqlAdapter`**；
   - 超复杂固定 DSL 用 `withJson(...)` 或 ES **Search Template（Mustache）** 模板化，避免手写 50 行嵌套 Builder。

---

### 第 13 课（下）：分布式读写路由原理与分片容量规划铁律（正课已学完，待随堂小测）

1. **路由公式**：`shard_num = hash(_routing) % number_of_primary_shards`（`_routing` 默认为 `_id`），直接决定主分片数建表后不可改。多租户可用自定义 `?routing=merchant_id` 精准单分片加速（避开数据倾斜热点键）。
2. **分布式读写链路**：
   - **写**：协调节点 → 主分片（Buffer + Translog）→ 并行同步所有活跃副本 → ACK 返回；
   - **读**：`_id` 点查 1 跳直达主/副；条件搜索走 **Query Then Fetch** 两阶段（Phase 1 广播各分片取 Top N ID+排序值在协调节点归并，Phase 2 按 ID 回捞 `_source`）。
3. **生产分片容量规划 4 条铁律**：
   - 单分片黄金体积 **`10 GB ~ 50 GB`**（搜索类 `20~30 GB`，小表配 `1` 主分片，严防过度分片 Oversharding）；
   - 单节点每 `1 GB` JVM Heap ≤ `20` 个分片（31G 堆压在 `600` 以内）；
   - 主分片数 ≈ `预期总量 / 30 GB`，微调为 Data 节点数整数倍；
   - 生产副本至少 `1`，总盘按 `原始 × (1 + 副本) × 1.5` 规划，死守磁盘 **85%（停分配）/ 90%（迁分片）/ 95%（锁只读 `read_only_allow_delete`）** 三道水位线。

---

## 四、续课断点提示

当前已完成 **第 1–13 课（全）+ Mustache/Painless 专题强化**，下一步无缝衔接：
- **第 13 课（下）随堂小测**（2 题收官第 13 课）；
- **第 14 课**：Snapshot 快照备份、Red/Yellow 排障、慢查询诊断（Slow Log / Profile API）与 Docker 容器化迁移；
- **第六阶段**：综合毕业实战。
