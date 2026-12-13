# 第二阶段：数据建模、分词与生命周期（第 4–6 课）

> 本阶段期中复盘大测验（第 1–6 课）成绩：**56.5 / 60（约 94 分）**。

## 第 4 课：Mapping 映射设计与业务建模

1. **Dynamic Mapping**：
   - 生产核心业务索引建议配置 `"dynamic": "strict"` 防止字段爆炸和类型猜错。
   - 已有字段类型**不可修改**，只能通过 `PUT /idx/_mapping` 新增字段。
2. **`text` vs `keyword`**：
   - `text`：分词全文检索，**默认无 Doc Values**（不可直接排序/聚合）。
   - `keyword`：不分词精确匹配，**自带 Doc Values**（适合精确过滤、排序、聚合）。
   - 兼顾全文与精确统计：使用 **`fields` 多字段**（如 `brand.raw` + `ignore_above`）。
3. **实用字段技巧**：
   - `date`：`format: "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"`（`epoch_millis` 对应 Java `System.currentTimeMillis()`）。
   - **金额 `scaled_float`**：配 `scaling_factor: 100`（放大 100 倍按整数存“分”，避免浮点精度丢失）。
   - **只展示不搜索**：`"index": false`（纯展示长字符串可配 `keyword` + `index: false` + `doc_values: false`）。
   - **对象数组防交叉串行**：普通 `object` 会将数组拍平导致属性错配（如黑 XL + 白 M 被误匹配为黑 M）；需要数组内多属性联合绑定查询时必须使用 **`"type": "nested"`**。

---

## 第 5 课：Analyzer 分词器、IK 插件与同义词热更新

1. **分词三道工序流水线**：
   - `Character Filter`（0+，剥 HTML 等字符级预处理）→ `Tokenizer`（有且仅有 1 个，核心切词）→ `Token Filter`（0+，如 `lowercase`、同义词）。
2. **IK 中文分词器（`analysis-ik` 9.5.7）**：
   - 安装：`./bin/elasticsearch-plugin install https://get.infini.cloud/elasticsearch/analysis-ik/9.5.7` 后重启。
   - **黄金搭配**：写入用 **`analyzer: "ik_max_word"`**（细粒度保召回），查询用 **`search_analyzer: "ik_smart"`**（粗粒度保意图精准）。
   - **新词扩展词典**：`IKAnalyzer.cfg.xml` 配 `ext_dict` 或 `remote_ext_dict`（IK 每 60s 发 `HTTP HEAD` 探测 `Last-Modified` / `ETag`，变化才 `GET` 拉全量；老数据需 `_update_by_query` 才会重分词）。
3. **ES 8.10+ / 9.x 原生 Synonyms API（热更新推荐）**：
   - 创建/更新同义词集：`PUT /_synonyms/{set_id}`（默认上限 10 万条规则，支持单条 `PUT/DELETE /_synonyms/{set_id}/{rule_id}`）。
   - 索引引用铁律：**必须配 `"synonyms_set": "{set_id}"` 且必须同时加 `"updateable": true`**，**且严格只能挂在 `search_analyzer` 上**（挂在写入 `analyzer` 直接报 `400`）。更新词库后全集群自动广播热重载。

---

## 第 6 课：Alias 别名、索引模板、Data Stream 与生命周期

1. **Alias（别名）零停机升级标准 3 步**：
   - 前提：Java 代码永远只绑定别名（如 `products_alias`），不写死物理索引名。
   - ① 创建新物理索引（新 Mapping / 新分片数）；
   - ② 异步迁移：`POST /_reindex?wait_for_completion=false`（通过 `GET /_tasks/{task_id}` 查进度）；
   - ③ 原子切换：在**同一个 `POST /_aliases` 请求里**原子执行 `remove` 旧索引 + `add` 新索引。
   - ⚠️ **高危排错铁律（实战踩坑实录）**：**`_reindex` 只复制文档数据（`_source`），绝不会复制源索引的 `settings` 和 `mappings`！** 如果没先手动 `PUT` 建好目标索引就直接 `_reindex`，ES 会自动建出全默认动态映射的空壳索引，导致 `dense_vector` 变成普通 `float`（随后 `knn` 报 `[knn] queries are only supported on [dense_vector] fields`）、`nested` 和自定义分词器全部丢失！迁移前务必先 `PUT` 建索引确认 `acknowledged: true`，迁完用 `GET /新索引/_mapping` + `GET /_cat/indices/前缀*?v&h=index,docs.count,store.size` 验收后再切别名。
2. **Index Template**：
   - `PUT /_index_template/{name}`（支持 `index_patterns`、`priority`、`GET /_cat/templates/前缀*?v` 查看）。
3. **Data Stream & Data Stream Lifecycle（ES 9.x 亮点）**：
   - 适用**只追加时序日志**（必带 `@timestamp`，不支持普通修改更新；业务主表仍用普通索引 + Alias）。
   - 模板内直接配 `"data_stream": {}` 和 `"lifecycle": { "data_retention": "30d" }`，自动滚动并过期清理（免手写繁琐 ILM）。
   - ⚠️ **铁律**：模板只在创建数据流那一瞬间生效，**不会回溯已建好的数据流**！
     - 已有数据流补挂：`PUT /_data_stream/{name}/_lifecycle` 传入 `{"data_retention": "30d"}`；
     - 排查状态：`GET /_data_stream/{name}/_lifecycle?include_defaults=true`、`GET /{name}/_lifecycle/explain`；
     - 删除顺序：**必须先 `DELETE /_data_stream/{name}`，再 `DELETE /_index_template/{name}`**。
