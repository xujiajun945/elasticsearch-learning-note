# 第四阶段：ES 9.x 前沿核心（第 10–12 课）

## 第 10 课：ES|QL 新一代管道查询语言（含全景速查）

### 一、为什么 ES 9.x 力推 ES|QL？
1. **告别套娃 JSON**：采用 **SQL + Linux 管道 `|`**（类比 Java Stream），数据从上往下流，可读性降维打击。
2. **全新向量化列式计算引擎**：并非翻译回老 Query DSL，支持动态计算列 `EVAL`、条件聚合、以及 **`LOOKUP JOIN` 实时关联维表**。
3. **为什么默认 JSON 把 `columns` 和 `values` 分开返回？**
   - 表头（列名+类型）只传一次，避免上万行重复传输键名，大幅省带宽和解析 CPU（与 MySQL JDBC `ResultSetMetaData + 行数据` 一致）。
   - Dev Tools 调试加 `?format=txt` 直接输出对齐表格；Java 客户端用 `ObjectsEsqlAdapter` 自动映射为 POJO，无需手拼。

### 二、5 条最易踩坑的语法铁律
1. **严格管道流**：`KEEP` / `DROP` 丢弃的列，下游命令（如 `SORT`）立刻报错找不到！习惯顺序：**`FROM → WHERE → LOOKUP JOIN → EVAL → STATS → SORT → LIMIT`**（Filter Early，尽早过滤）。
2. **引号与大小写**：命令/函数大小写不敏感，**字段名区分大小写**；字符串**一律用双引号 `""`**（严禁单引号）；特殊字段名用反引号 `` `user-id` ``。
3. **比较与判空**：判等用 **`==` / `!=`**；判空必须用 **`IS NULL` / `IS NOT NULL`**（`col != NULL` 永远返回 `NULL`，会导致 `WHERE` 过滤光全部行！）。
4. **排序的 `NULL` 位置**：ES|QL 把 `NULL` 当“最大值”，`DESC` 倒序时 `NULL` 默认排第一；需显式加 **`NULLS LAST`**（支持多字段：`SORT a DESC NULLS LAST, b ASC`）。
5. **防注入参数化查询**：Java 绝不拼字符串，必须用 **`?` 占位符 + `"params": [...]`**，顶层统一传 `"time_zone": "+08:00"`。

### 三、核心命令速查
- **数据源**：`FROM idx [METADATA _id, _score]`、`ROW a = 1, b = "x"`、`SHOW INFO`
- **过滤 `WHERE`**：`==`、`!=`、`>=`、`IN (...)`、`IS [NOT] NULL`、`LIKE "*模糊*"`、`RLIKE "正则"`；**全文搜索走倒排索引优先用 `MATCH(title, "词")`（简写 `title : "词"`）或 `MATCH_PHRASE(...)`**。
- **列变换**：
  - `EVAL gmv = price * sales`
  - `EVAL level = CASE(price >= 1000, "高端", price >= 300, "中端", "平价")`
  - `EVAL tier = COALESCE(tier, "未评级")`（空值兜底）
  - `KEEP` / `DROP` / `RENAME old AS new` / `MV_EXPAND array_col` / `DISSECT` / `GROK`
- **聚合分组 `STATS ... BY ...`**：
  - 常用函数：`COUNT(*)`、`COUNT_DISTINCT(x)`、`SUM`、`AVG`、`MIN`、`MAX`、`PERCENTILE(latency_ms, 95)`
  - 条件聚合：`STATS total = COUNT(*), hot = COUNT(*) WHERE sales >= 100 BY brand`
  - 时间/区间分桶：`DATE_TRUNC(1 day, @timestamp)`、`BUCKET(price, 500)`
  - 等价 `HAVING`：在 `STATS` 后直接再接一个 `| WHERE`！
- **实时关联 `LOOKUP JOIN`**：
  - `LOOKUP JOIN brand_info ON brand`（SQL **`LEFT OUTER JOIN`**；右表可随时增删改，下次查询立刻生效）。
  - **强制前置条件**：右表建索引时必须配 **`"index.mode": "lookup"`**（静态配置不可修改；强制单主分片，定位“大事实表关联中小维表”，避免亿级大表全网 Shuffle 拖垮集群）；关联键不能是 `text`。
  - **踩坑记录**：未先执行 `PUT /brand_info` 直接执行 `_bulk` 会触发 ES 自动建出 `standard` 模式索引，导致 `Lookup Join requires a single lookup mode index`，需 `DELETE` 后按顺序重建。
- **排序截断**：`SORT col1 DESC NULLS LAST, col2 ASC` + `LIMIT N`（不写 `LIMIT` 默认最多 1000 行，上限默认 10000）。

### 四、与 Query DSL 的选型边界
- **优先 ES|QL**：报表聚合、监控大盘、日志排查、`EVAL` 派生计算、`LOOKUP JOIN`、常规搜索。
- **仍用 Query DSL**：复杂 `function_score` 加权、`highlight` 高亮、`nested` 精细查询、`search_after`+PIT 深分页、复杂向量混合调优。

---

## 第 11 课：向量检索与 BBQ / DiskBBQ

### 一、第一性原理：Embedding 与向量检索
- **解决痛点**：传统倒排索引搞不定“语义相同、字面零重合”（如“隔音听歌神器” ↔ “主动降噪蓝牙耳机”）以及图片/音频等非文本检索。
- **Embedding 模型**：如同“反向哈希函数” `float[] embed(input)`，意思/特征越相近，输出的定长 `float[N]` 语义坐标在空间里离得越近。
- **生产铁律**：写入和查询必须使用**同一个** Embedding 模型；更换模型必须用新模型全量重算向量 → 建新索引 → Alias 原子切流量。
- **ES 字段与算法**：`dense_vector` 字段 + **HNSW** 图检索算法（类比 Redis 跳表的多维空间版）。

### 二、ES 9.x 省内存王炸：BBQ 与 DiskBBQ
1 亿条 1024 维 `float32` 向量原始内存高达 **~400 GB+**，ES 9.x 通过量化把成本打穿：

- **BBQ（Better Binary Quantization，`bbq_hnsw`，免费 Basic 版可用！）**：
  - 将每维 32-bit 浮点压缩成 **1-bit（0/1）**，内存暴降 **~95%（32 倍压缩，1 亿条 1024 维仅 ~13~15 GB）**。
  - **4 招“Better”核心底层机制**：
    1. **减质心均值中心化**：先减去该批向量均值再切 0/1，避免某一维全正数导致切废；
    2. **非对称量化（1-bit 文档 × 4-bit 查询）**：查询向量每次仅 1 条，保留 4-bit 精度用 CPU SIMD 位运算并行算点积，白嫖精细度；
    3. **误差修正因子**：每条向量额外存十来字节校准系数，修正压缩投影误差；
    4. **内存过采样 + 磁盘原向量二次精排（Oversampling + Rescore）**：先用 1-bit 在内存飞快捞出 `k × oversample` 条候选，再回磁盘（OS Page Cache）读这几十条的原始 `float32` 向量精排 Top K，**省 95% 内存且召回精度几乎不掉**！
  - **ES 9.5.7 实操约束**：`bbq_hnsw` 强制要求 **`dims >= 64`**；生产 `>= 384` 维默认自动启用 `bbq_hnsw`。
- **DiskBBQ（`bbq_disk`，ES 9.2+，Enterprise 付费订阅）**：层次 K-means 按簇存盘，彻底摆脱“向量索引必须全塞 RAM”的限制。

### 三、两处 `similarity` 的区别与阈值调优
1. **Mapping 里的 `similarity`（距离公式）**：
   - `cosine`（文本默认，只看方向不管长度，不能存全 0 向量）；
   - `dot_product`（向量单位归一化后与 cosine 等价且省开根号 CPU，速度最快）；
   - `l2_norm`（欧氏直线距离）。
2. **查询里的 `knn.similarity`（最低相似度门槛，砍掉 `knn` 凑数返回的无关文档）**：
   - ⚠️ 卡的是**原生余弦值**（`[-1, 1]`），而 ES 返回的 `_score = (1 + cosine) / 2`；
   - **反推换算公式**：`similarity = 2 × _score - 1`（例如想留 `_score >= 0.85`，`similarity` 设 `0.70`）；
   - 不同 Embedding 模型分数分布差异很大，生产应抽样正负样本看 `_score` 分界线后换算并配入配置中心（也可直接用请求体顶层 `min_score` 卡 `_score`）。

---

## 第 12 课：`semantic_text` 与混合检索（BM25 + 向量 + RRF）

### 一、`semantic_text` 全自动语义字段
- 绑定推理端点 `inference_id` 后，写入自动长文切块（Chunking）+ 调模型转向量 + 建最优索引，查询直接传纯文字。
- ⚠️ **License 现实**：依赖 ES Inference API / ML 推理，自建开源 **免费 Basic 版受订阅限制**（云版/付费版可用）；国内免费 Basic 版主力仍是 **Java 应用层调开源/云端 Embedding + 存 `dense_vector`**。

### 二、混合检索（BM25 + kNN）的两大融合方案
- **核心痛点**：BM25 分数无上限（`0 ~ 30+`），向量 `cosine` 分数在 `0 ~ 1`，直接相加会淹没向量。
- **方案 A：RRF（Reciprocal Rank Fusion，倒数排名融合 —— AI/RAG 标配）**：
  - 抛弃原始分数只看名次：$\text{RRF\_Score}(d) = \sum \frac{1}{k + \text{rank}_i(d)}$（$k$ 通常取 `60`），无需调权重系数，双路靠前的“双料冠军”自动登顶。
  - **License 与免费版落地**：ES 服务端原生 `retriever.rrf` / `retriever.linear` 属 **Enterprise 付费特性**；**免费 Basic 版生产标准做法**是 Java 并发发 2 个请求（BM25 Top 50 + kNN Top 50），**在 Java 内存里 10 行代码自己算 RRF 融合**（可选再接开源 Reranker 精排）。
- **方案 B：单请求 `query + knn + boost`（免费 Basic 版原生支持）**：
  - 同一 `_search` 请求中通过 `boost` 分别乘以权重后相加（1 次 HTTP 搞定，但需人工调 `boost` 系数）。
