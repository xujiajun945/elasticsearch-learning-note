# 第 1–10 课综合阶段大测验复盘（94.5 / 100 分）

- **测验日期**：2026-12-08
- **覆盖范围**：第 1–10 课全量内容（JVM/Linux 运维、NRT/Bulk、Mapping/IK/同义词、Alias/Data Stream、Query DSL/深分页、BM25/加权、Aggregations、ES|QL/`LOOKUP JOIN`）
- **最终成绩**：**94.5 / 100 分**（第一部分 31/32，第二部分 38/40，第三部分 25.5/28）

---

## 逐题得分与关键复盘点

| 题号 | 主题 | 得分 | 掌握亮点与精准查漏补缺 |
| :---: | :--- | :---: | :--- |
| 1 | JVM 与内存铁律（64G 机器） | **8 / 8** | 满分：`-Xms31g -Xmx31g`、Compressed OOPs（8 字节对齐末尾 `000` + 32 位寻址 35 位 = 32GB）、留一半给 OS Page Cache。 |
| 2 | NRT 写入与 Bulk 无事务陷阱 | **7.5 / 8** | 写入链路清晰。微调：① `refresh` 生成 Segment 先写进 **OS Page Cache**，`flush` 才落死磁盘；② Bulk 响应字段是复数 **`errors`** + **`items`**（非单数 `error`）。 |
| 3 | IK 分词、同义词与零停机迁移 | **8 / 8** | 满分：`ik_max_word` + `ik_smart`、`synonyms_set` 仅限搜索分词器 + `updateable: true`、Alias + 新索引 + 异步 `_reindex` + 原子切换（提醒：同一 `_aliases` 请求内 `remove` 旧 + `add` 新）。 |
| 4 | 架构选型（日志 / 财务 / 运营大盘） | **7.5 / 8** | 三大选型全对（Data Stream+Lifecycle / MySQL / ES+aggs）。微纠：业务写入/查询是跟 **Data Stream 名字**打交道，而非 Template 名。 |
| 5 | 深分页 OOM 事故与正解 | **9 / 10** | OOM 原理、C 端限页、`search_after` + 唯一键破平局全对。漏点：**全量导出 50 万条**期间为防新数据插队，必须配合 **PIT（Point In Time）** 静止快照；平局键优先业务唯一键或 `_shard_doc`，少用默认无 Doc Values 的 `_id`。 |
| 6 | 搜索体验翻车（`must` vs `filter`、`function_score`） | **10 / 10** | 满分：精确/范围放 `bool.filter`（不算分+缓存）；保留相关性同时加权销量用 `function_score`。 |
| 7 | 聚合报表踩坑三连 | **9.5 / 10** | `"size": 0`、`brand.raw`、`time_zone: "+08:00"` 全对。补牢底层关键词：`text` 不能分桶的根本报错原因是**默认不生成 Doc Values**。 |
| 8 | ES|QL 5 行代码找茬 | **9.5 / 10** | 3 处 Bug 全抓出（单引号改双引号、`tier IS NOT NULL`、`KEEP` 提前丢 `sales`）。微纠三值逻辑：`tier != NULL` 返回的是 **`NULL`**（不是 `true`），会导致 `WHERE` 过滤光全部行。 |
| 9 | 手写 ES|QL 电商经营分析 | **12 / 14** | 主动融会贯通了 `?` + `"params"` 防注入！3 处优化：① `EVAL` 末尾多了一个英文逗号 `,` 会报语法错；② **Filter Early**，`WHERE` 应放 `LOOKUP JOIN` 之前；③ 兜底显示用 `COALESCE(tier, "普通")`。 |
| 10 | 建模（`nested`/`scaled_float`）与 Java 工程实践 | **13.5 / 14** | `nested`、`scaled_float`+`scaling_factor`、`params`、列头分离省带宽全满分。补充记忆官方客户端自动映射类 **`ObjectsEsqlAdapter`**。 |

---

## 第 9 题最佳实践参考 ES|QL

```json
POST /_query?format=txt
{
  "query": """
    FROM shop_products
    | WHERE MATCH(title, ?) AND price >= ?
    | LOOKUP JOIN brand_info ON brand
    | EVAL gmv = price * sales, tier = COALESCE(tier, "普通")
    | STATS cnt = COUNT(*), total_gmv = SUM(gmv) BY tier
    | SORT total_gmv DESC
    | LIMIT 10
  """,
  "params": ["耳机", 200]
}
```
