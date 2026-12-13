# 第三阶段：经典检索、相关性调优与多维聚合（第 7–9 课 + 实战专题强化）

## 第 7 课：Query DSL 核心检索与深分页正解

1. **实验索引**：`shop_products` / `product_test_v3`（别名 `test`）/ `book_v1`（别名 `book`）。
2. **Query Context vs Filter Context**：
   - **`bool.must`**：参与 BM25 相关性算分，**无缓存**（放 `match` / `multi_match` 全文搜）。
   - **`bool.filter` / `must_not`**：**不算分 + Bitset 自动缓存**（所有精确条件 `term`/`terms`、范围 `range` 必须放这里）。
   - ⚠️ **常见坑**：`term` 查分词 `text` 字段会匹配不到；测索引级自定义分词器必须带索引名 `POST /book/_analyze`。
3. **统一用 `POST /_search`**：避免 HTTP 网关/代理丢弃 `GET` Body。
4. **`nested` 嵌套对象完整实战（查询 + `inner_hits` + 聚合）**：
   - Lucene 底层把 `nested` 数组的每个元素存为**独立隐藏子文档**，普通 `term`/`terms` 看不到，必须声明 `nested` + `path` 钻进去！
   ```json
   // nested 查询 + inner_hits（只吐出命中的那条 SKU）
   POST /book/_search
   {
     "query": {
       "bool": {
         "filter": [
           { "term": { "status": "1" } },
           {
             "nested": {
               "path": "skus",
               "query": {
                 "bool": {
                   "filter": [
                     { "term": { "skus.format": "电子版" } },
                     { "range": { "skus.sku_price": { "lt": 50 } } },
                     { "range": { "skus.stock": { "gt": 0 } } }
                   ]
                 }
               },
               "inner_hits": {}
             }
           }
         ]
       }
     }
   }

   // nested 聚合（统计在售图书各规格总库存）
   POST /book/_search
   {
     "size": 0,
     "query": { "term": { "status": "1" } },
     "aggs": {
       "in_skus": {
         "nested": { "path": "skus" },
         "aggs": {
           "by_format": {
             "terms": { "field": "skus.format" },
             "aggs": { "total_stock": { "sum": { "field": "skus.stock" } } }
           }
         }
       }
     }
   }
   ```
5. **深分页全方案与 `PIT` + `search_after` 完整实操**：
   - `from + size`（默认上限 `10000`）：C 端限前 100 页；**严禁盲目调大 `max_result_window`**（协调节点归并易 OOM）。
   - **`PIT` + `search_after`（生产导出/无限滚动正解）**：
     - ⚠️ 带 `pit` 查询时 URL 必须是 **`POST /_search`**（**不能带索引名**！）；
     - 排序末尾加唯一 tie-breaker（业务唯一键如 `book_id` 或 `_shard_doc`）防同分漏读；用完务必 `DELETE /_pit` 释放资源。
   ```json
   // 1. 创建快照
   POST /book/_pit?keep_alive=1m

   // 2. 第 1 页（不带索引名）
   POST /_search
   {
     "size": 2,
     "pit": { "id": "<pit_id>", "keep_alive": "1m" },
     "query": { "term": { "status": "1" } },
     "sort": [{ "sales": "desc" }, { "book_id": "asc" }]
   }

   // 3. 下一页（传上页末条 sort 值 + 响应返回的最新 pit_id）
   POST /_search
   {
     "size": 2,
     "pit": { "id": "<最新pit_id>", "keep_alive": "1m" },
     "query": { "term": { "status": "1" } },
     "sort": [{ "sales": "desc" }, { "book_id": "asc" }],
     "search_after": [5000, 2001]
   }

   // 4. 释放快照
   DELETE /_pit
   { "id": "<最后一次pit_id>" }
   ```

---

## 第 8 课：相关性算分 BM25、加权调优、高亮与自动补全

1. **BM25 三直觉**：TF 词频（有饱和上限，防标题党堆词）、IDF 逆文档频率、字段长度归一化。
2. **多字段加权搜索 `multi_match`**：
   - 用 `"fields": ["title^3", "author.text"]` 让标题权重为作者的 3 倍（别用 `bool.must` 拆两条 `match`，否则会变成严格 `AND` 导致漏召回！）。
3. **`function_score` + `field_value_factor` 深度参数精讲**：
   - 两步算分公式：
     1. 函数分：$\text{func\_score} = \text{modifier}(\text{factor} \times \text{field})$（`log1p` 即 $\log_{10}(1 + \text{factor} \times \text{sales})$）；
     2. 最终分：按 `boost_mode` 与 BM25 分合并（`multiply` 相乘 / `sum` 相加 / `replace` 替换）。
   - **6 个生产必懂参数**：
     - **`field`**：必须是数值字段（如 `sales`），不能填 `text` 字段；
     - **`modifier`**：`log1p` 把百倍销量差距压平到 ~3 倍；若存在 **0 销量**且用 `multiply`，优先 **`log2p`** 防止 $\log_{10}(1) = 0$ 把总分直接清零！
     - **`factor`**：缩放敏感度（如 `0.1` / `0.2`，保证“相关度为主、销量为辅”）；
     - **`missing`**：文档缺失该字段时的兜底值（如 `1`）；
     - **`score_mode`**：多条 `functions` 之间的合并方式；
     - **`max_boost`**：加权封顶保护，防刷单霸榜；调试算分过程加 **`?explain=true`**。
   ```json
   POST /book/_search?explain=false
   {
     "query": {
       "function_score": {
         "query": {
           "bool": {
             "must": [{ "match": { "title": "ES 实战" } }],
             "filter": [{ "term": { "status": "1" } }]
           }
         },
         "functions": [
           {
             "field_value_factor": {
               "field": "sales",
               "factor": 0.2,
               "modifier": "log2p",
               "missing": 1
             }
           }
         ],
         "boost_mode": "multiply",
         "max_boost": 5
       }
     }
   }
   ```
4. **`highlight` 高亮**：与 `query` 平级加 `"highlight": { "fields": { "title": {} } }`。
5. **自动补全选型**：业务首选 `search_as_you_type`（支持前缀和中缀）；极致微秒左前缀匹配用 `completion`（FST 驻留堆内存）。

---

## 第 9 课：Aggregations 多维聚合与电商筛选联动（`post_filter`）

### 一、MySQL 对照心智模型

| 聚合大类 | 等价 MySQL | 高频类型 | 典型场景 |
| :--- | :--- | :--- | :--- |
| **Bucket（分桶）** | `GROUP BY` | `terms`、`range`、`date_histogram` | 按品牌分组、价格分档、按月/天画折线图 |
| **Metrics（指标）** | `SUM / AVG / COUNT(DISTINCT)` | `sum`/`avg`/`min`/`max`、`stats`、`cardinality`（HyperLogLog） | 总成交额、客单价、UV 统计 |

### 二、生产必记 4 条铁律
1. **省流必加 `"size": 0`**：只拿聚合结果不返回文档明细。
2. **绝不能对 `text` 直接聚合**：`text` 默认无 **Doc Values**，必须改用 `keyword` 字段（如 `brand.raw`）。
3. **`date_histogram` 必加时区与补零**：`"time_zone": "+08:00"` 防北京时间 `00:00~08:00` 跨天算错，`"min_doc_count": 0` 补零不断线，`"format": "yyyy-MM-dd"` 控制 X 轴格式。
4. **价格分档优先用 `range` 聚合**（一次请求可并列写多个顶层聚合，如 `price_ranges` + `monthly_new`）。

### 三、电商多维筛选联动专题（`post_filter` + `aggs.filter` + `global`）

**核心执行顺序**：
```text
全部文档
  └─▶ [1] query（搜索词 + 全局硬条件，如 status = "1"）
        ├─▶ [2] aggs（默认基于 query 统计；内部可再套 filter 做维度联动，或用 global 跳出 query 算全站基准）
        └─▶ [3] post_filter（只过滤最终返回的 hits 列表，绝不影响 aggs！）
```

| 层级 | 作用对象 | 典型用途 |
| :--- | :--- | :--- |
| **`query`** | `hits` + `aggs` | 搜索关键词、全局硬条件（如在售 `status = "1"`） |
| **`post_filter`** | **只管 `hits`** | 用户勾选的筛选项，过滤商品列表但不破坏右侧筛选栏计数 |
| **`aggs` 内 `filter`** | **只管当前分支聚合** | 多维度交叉联动（品牌聚合受价格限制、价格聚合受品牌限制）；**务必先 `filter` 再挂子 `terms` 聚合** |
| **`aggs` 内 `global`** | **跳出 `query`，管全索引** | 全站基准对比（如全站所有商品均价） |

> ⚠️ **性能提醒**：没有 `aggs` 时千万别用 `post_filter`（应全放 `query.bool.filter`）；`post_filter` 属 filter context，不参与相关性打分。

### 四、监控大盘与报表架构选型边界
- **交易 & 精确财务对账** → **MySQL**（强一致、零误差、多表精准 JOIN）
- **日志/APM 监控 + 搜算一体运营大盘** → **ES**（+ Kibana）
- **纯数值指标监控（CPU/QPS）** → **Prometheus / VictoriaMetrics**
- **百亿级复杂 SQL BI 报表（OLAP）** → **ClickHouse / Apache Doris**
