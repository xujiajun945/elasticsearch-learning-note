# 极客书城期末综合大测试 & 两轮实战练习复盘

> 本文件汇总 2026-12 期间进行的 **两轮实战练习（12 题 + 5 题）** 与 **极客书城期末综合大测试（100 分）** 的得分情况、错漏排雷与高价值排错结论。完整原题与作答见 [session-2026-12-12-practice-mustache-and-final-exam.md](../transcripts/session-2026-12-12-practice-mustache-and-final-exam.md)。

---

## 一、极客书城期末综合大测试（86 / 100 分，优秀）

| 题号 | 考察点 | 得分 | 点评与精准查漏补缺 |
| :---: | :--- | :---: | :--- |
| 题 1 | 全套初始化（同义词、`dynamic: strict`、自定义分析器、`nested`、`dense_vector`、Alias） | **15 / 15** | 满分！零失误 |
| 题 2 | 索引级 `_analyze`（`POST /book/_analyze` 测 `book_ik_search`） | **5 / 5** | 满分！记住了测索引自定义分词器必须带索引名 |
| 题 3 | `multi_match`（`title^3`）+ `filter`/`must_not` + 高亮 + `_source.excludes` | **10 / 10** | 满分！ |
| 题 4 | `function_score` + `field_value_factor`（`log1p`）平滑加权 | **8 / 10** | 核心结构全对；漏了 `status = "1"`（-1.5）与 `missing` 兜底（-0.5） |
| 题 5 | `nested` 查询 + `inner_hits` + `nested` 聚合 | **9 / 10** | 嵌套逻辑全对；第 1 条外层 `bool.filter` 漏了 `status = "1"`（-1） |
| 题 6 | 多维筛选联动（`post_filter` + `aggs.filter` + `global`） | **8 / 10** | 联动框架全对；`category_aggs` 只写了 `filter` 漏了内层子 `terms` 聚合（-2），导致只拿到总数没拿到各分类名 |
| 题 7 | 深分页实战（`PIT` + `search_after` + 兜底排序 + 释放 `PIT`） | **10 / 10** | 满分 + 亮眼加分！自主写出 PIT 翻页 Mustache 模板 `book_scoll_page_v1` |
| 题 8 | 混合召回（`query` BM25 + `knn` 向量） | **5 / 10** | `knn.field` 笔误成 `title_vec`（应为 `book_vec`，-2）；`knn` 内部漏了 `filter: { term: { status: "1" } }`（-3），会导致下架书 `_id=4` 混入 |
| 题 9 | ES SQL 查询 | **4 / 5** | 显式列与 `MATCH` 全对，漏了 `status = '1'`（-1）；顺手写的 ES\|QL 提醒先 `WHERE` 后 `KEEP` |
| 题 10 | 乐观锁更新 + 零停机 `_reindex` 迁移 + Mustache 模板 | **12 / 15** | 乐观锁与迁移全对；`_cat/indices` 参数笔误 `index.docs.count` 应为逗号 `index,docs.count`（-0.5）；模板 `sort_by_sales` 第二个块写成了 `{{#sort_by_sales}}` 漏改取反 `{{^sort_by_sales}}`（-2） |

---

## 二、实战中抓出的 6 个高价值线上大坑（必背！）

1. **`_reindex` 绝不复制 `settings` 和 `mappings`！**
   - **事故现象**：没先手动 `PUT /book_v3` 就直接 `POST /_reindex`，ES 自动建了全默认动态映射的空壳索引，把 `book_vec`（`dense_vector`）映射成了普通 `float`，随后 `knn` 直接报错 `[knn] queries are only supported on [dense_vector] fields`（同时丢失 `nested`、IK 分词器与同义词配置）。
   - **铁律**：先手动 `PUT` 建新索引确认 `acknowledged: true` → 再 `_reindex` → 用 `GET /idx/_mapping/field/book_vec` 验收 → 再原子切别名。
2. **双路混合召回（顶层 `query` + 顶层 `knn`）必须两边同步加硬过滤！**
   - 顶层 `query` 和顶层 `knn` 是独立召回再取并集合并分数；如果只在 `query` 里过滤 `status = "1"` 而忘了给 `knn.filter` 加，下架商品照样会通过 `knn` 混进最终结果！
3. **Mustache `{{#toJson}}` 只适合数组/对象，千万别直接包普通字符串！**
   - 对字符串用 `{{#toJson}}keyword{{/toJson}}` 不会自动套双引号，会渲染出非法 JSON `"query": 耳机`；普通字符串必须手写双引号 `"{{keyword}}"`。
4. **`post_filter` 联动时，筛选栏聚合要先 `filter` 再 `terms`，且别忘了给 `filter` 聚合挂子 `aggs`！**
   - 先 `terms` 再 `filter` 会出现 0 件商品的空品牌桶；只写 `filter` 不挂子 `terms` 只能得到总 `doc_count` 看不到分类名称。
5. **`function_score` 的 `field_value_factor` 参数避坑**：
   - `field` 必须是数值字段（如 `sales`），不能填 `text` 字段；
   - 存在 0 销量且 `boost_mode: "multiply"` 时，优先用 **`log2p`** 防止 `log1p(0) = log10(1) = 0` 把相关性得分直接乘成 `0`；
   - 加 **`max_boost`** 防刷单霸榜，调试算分细节加 **`?explain=true`**。
6. **高危习惯复盘（本次最大失分点）**：
   - 多道题反复出现**漏写业务硬条件 `status = "1"`**——生产开发务必在公共查询构建器或 Mustache 模板的 `filter` 首位把 `status = "1"` 焊死为默认锚点！
