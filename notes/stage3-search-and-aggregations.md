# 第三阶段：经典检索与聚合分析（第 7–9 课）

## 第 7 课：Query DSL 核心检索与深分页正解

1. **实验索引**：`shop_products`（1 主分片 0 副本，字段：`product_id`、`title`、`brand`、`price`、`status`、`sales`）。
2. **Query Context vs Filter Context**：
   - **`bool.must`**：参与 BM25 相关性算分，**无缓存**（放 `match` 全文搜）。
   - **`bool.filter` / `must_not`**：**不算分 + Bitset 自动缓存**（所有精确条件 `term`/`terms`、范围 `range` 必须放这里）。
3. **工程统一用 `POST /_search`**：标准 HTTP 网关/代理/Java 客户端常丢弃或拒绝 `GET` Body。
4. **深分页全方案对比**：
   - `from + size`（默认上限 `10000`）：C 端仅展示前 100 页；**严禁生产盲目调大 `max_result_window`**——多分片下每个分片各自取前 `from+size` 条汇聚协调节点归并排序，极易 OOM。
   - **`search_after` + `PIT`（Point In Time）**：生产全量导出 / 无限滚动正解。
     - `search_after` 传上页末条记录的**排序字段值坐标数组**（类比 MySQL 键集游标分页）；
     - 若首排序字段不唯一（如 `sales`），末尾必须加唯一字段（业务唯一键如 `product_id` 或 PIT 自带 `_shard_doc`，尽量别用默认无 Doc Values 的 `_id`）打破平局；
     - 导出期间需数据静止防新数据插队漏读，配合 **PIT** 快照；老 `Scroll` API 已被淘汰。

---

## 第 8 课：相关性算分 BM25、加权、高亮与自动补全

1. **BM25 三直觉**：
   - **TF（词频）**：有饱和上限，天生防标题党堆词作弊；
   - **IDF（逆文档频率）**：越稀有的词权重越高；
   - **字段长度归一化**：短标题命中含金量更高。
2. **`function_score` 业务加权**：
   - 严禁为了“高销量排前面”直接 `sort: [{ "sales": "desc" }]`，否则会丢弃相关性算分，导致“高销量耳机清洁刷”排在“降噪耳机”前面；
   - 正确做法：用 `function_score` 包住原 `query`，在 `functions` 数组里对销量/品牌适度加权。
3. **`highlight` 高亮**：与 `query` 平级加上 `"highlight": { "fields": { "title": {} } }`，自动用 `<em>...</em>` 包裹命中词（可自定义 `pre_tags`/`post_tags`）。
4. **自动补全选型**：业务首选 `search_as_you_type`（支持前缀和中缀）；极致微秒左前缀匹配用 `completion`（FST 常驻 JVM 堆内存）。

---

## 第 9 课：Aggregations 多维聚合分析

### 一、MySQL 对照心智模型

| 聚合大类 | 等价 MySQL | 高频类型 | 典型场景 |
| :--- | :--- | :--- | :--- |
| **Bucket（分桶）** | `GROUP BY` | `terms`、`range`、`date_histogram` | 按品牌分组、价格段分布、按天/小时画折线图 |
| **Metrics（指标）** | `SUM / AVG / COUNT(DISTINCT)` | `sum`/`avg`/`min`/`max`、`stats`（五件套）、`cardinality`（底层 HyperLogLog 近似 UV） | 总成交额、客单价、UV 统计 |

**10 秒看穿 `aggs` 套娃规律（递归对称模板）**：
```text
"aggs": {
  "自定义别名": {
    "聚合类型 (terms / stats / sum / date_histogram)": { 传参 },
    "aggs": { ...子聚合（结构一模一样）... }
  }
}
```

### 二、生产必记 4 条铁律

1. **省流铁律**：只做统计画图务必加 **`"size": 0`**，避免吐出 10 条无用完整 `_source`。
2. **底层铁律**：**绝不能对 `text` 字段直接 `terms` 分桶**（`text` 默认不生成 **Doc Values**，强开 `fielddata` 会爆 JVM Heap）；必须改用 `keyword` 字段（如 `brand.raw`）。
3. **时间折线图必加参数（`date_histogram`）**：
   - **`"time_zone": "+08:00"`**：ES 内部默认 UTC，不加东八区会导致每天北京时间 `00:00 ~ 08:00` 的数据全被算进前一天！
   - **`"min_doc_count": 0`**：空日期自动补 0 占位，前端折线图不断线。
   - **`"format": "yyyy-MM-dd"`**：控制 `key_as_string` 格式，前端直接拿来当 X 轴。
   - `calendar_interval`（自然日历单位 `1d`/`1M`） vs `fixed_interval`（固定时长 `5m`/`30s`）。
4. **分布式精度常识**：多分片 `terms` 默认每片取本地 Top N 汇总，长尾桶可能有轻微误差（关注响应里的 `doc_count_error_upper_bound`）。

### 三、经典示例

```json
POST /orders/_search
{
  "size": 0,
  "query": {
    "range": {
      "created_at": { "gte": "2026-06-01", "lte": "2026-06-03", "time_zone": "+08:00" }
    }
  },
  "aggs": {
    "daily_orders": {
      "date_histogram": {
        "field": "created_at",
        "calendar_interval": "1d",
        "time_zone": "+08:00",
        "format": "yyyy-MM-dd",
        "min_doc_count": 0
      },
      "aggs": {
        "daily_gmv": { "sum": { "field": "amount" } }
      }
    }
  }
}
```

### 四、监控大盘与报表架构选型边界

| 场景 | 推荐选型 | 核心理由 |
| :--- | :--- | :--- |
| **交易核心 & 精确财务对账报表** | **MySQL**（只读从库） | 要求强一致、一分钱不能差、多表精准 JOIN；ES 有同步延迟与近似误差，不能当账本 |
| **日志/APM 监控 + 带搜索的多维运营大盘** | **ES**（+ Kibana） | 倒排圈人 + Doc Values 列式读取 + 多分片并行计算，亿级数据亚秒出结果 |
| **纯数值指标监控（CPU/内存/QPS）** | **Prometheus / VictoriaMetrics** | 比 ES 省 5~10 倍内存硬盘 |
| **百亿级复杂 SQL BI 报表（OLAP）** | **ClickHouse / Apache Doris** | 性能压缩比更猛、原生标准 SQL |
