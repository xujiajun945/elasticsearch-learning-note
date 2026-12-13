# 专题精讲：Search Template（Mustache）、Painless 速记与 ES SQL

> 本专题整理自实战强化与极客书城综合大测（2026-12），聚焦 Java 后端生产高频工具：**复杂 DSL 模板化解耦（Mustache）**、**安全脚本（Painless）** 与 **ES SQL**。

---

## 一、Search Template 与 Mustache 无逻辑模板精讲

### 1. 为什么搜索团队爱用 Search Template？
- **策略与 Java 发版解耦**：把 50+ 行复杂 DSL 存进 ES 集群全局脚本仓库 `PUT /_scripts/<id>`，调整打分权重、加减召回字段只需更新模板，Java 无需重新编译发版，天然支持 A/B 实验（如 `ecom_search_v1` vs `ecom_search_v2`）。
- **`/_scripts` 是集群级全局仓库**（注意复数 `scripts`）：存在集群状态中，**不绑定具体索引**，方便索引零停机升级和跨索引复用。

### 2. Mustache 核心心智：Logic-less（无逻辑模板）
- **不支持** `==`、`>`、`&&`、算术运算。
- **只认真值与假值**：
  - 假值：`null`、`false`、`""`（空字符串）、`[]`（空数组）、未传参数；
  - 真值：非空字符串、非空对象/数组、`true`、**数字 `0` 也算真值**！
- 所有复杂业务判断由 Java 侧先算成布尔标志（如 `sort_by_sales: true`）或结构化对象传入。

### 3. 核心语法速查与必踩坑

| 语法 | 含义与用法 | 高频踩坑警告 |
| :--- | :--- | :--- |
| `{{var}}` | 输出纯数字/布尔；普通字符串必须手动加双引号 `"{{keyword}}"` | 漏双引号会直接报 JSON 解析错 |
| `{{#toJson}}var{{/toJson}}` | ES 专属函数，安全序列化**数组/对象**（外层**不加**双引号） | ⚠️ **实测大坑**：对**普通字符串**用 `{{#toJson}}` 不会自动套双引号，会渲染出 `"query": 耳机` 报 `400 x_content_parse_exception`！字符串必须写 `"{{keyword}}"` |
| `{{#x}}...{{/x}}` | 对布尔/字符串/对象为 `if`；**对数组是 `for` 循环！** | 绝不要直接用 `{{#brands}}` 当 `if` 判断数组非空，要用对象包一层 `brand_filter: { values: [...] }` |
| `{{^x}}...{{/x}}` | 假值分支（`else` / 默认值）：`{{size}}{{^size}}5{{/size}}` | 闭合标签永远是 **`{{/x}}`**，不是 `{{^x}}`！`if/else` 第二个块别手滑写成 `#` |
| `{{! 注释 }}` | 模板注释，渲染时自动剔除 | — |

### 4. 处理动态 JSON 逗号的 3 大套路
1. **锚点前置法（最推荐）**：把必选条件（如 `{"term": {"status": "1"}}`）放数组第一个，后续所有可选条件块都把逗号 `,` 写在块的最前面！
2. **对象包裹法**：用对象包裹数组（如 `brand_filter: { "values": ["索尼", "华为"] }`），`{{#brand_filter}}` 做单次 `if` 判断，里面用 `{{#toJson}}values{{/toJson}}` 一次吐出 JSON 数组。
3. **列表 `is_last` 标记**：动态遍历对象数组时由 Java 给最后一项标 `is_last: true` 控制末尾不加逗号。

### 5. 标准生产模板、预渲染调试与调用

```json
// 1. 注册全局模板（注意复数 /_scripts）
PUT /_scripts/ecom_search_v1
{
  "script": {
    "lang": "mustache",
    "source": """
      {
        "query": {
          "bool": {
            "must": [
              {{#keyword}}
              { "multi_match": { "query": "{{keyword}}", "fields": ["title^3", "brand.text"] } }
              {{/keyword}}
              {{^keyword}}
              { "match_all": {} }
              {{/keyword}}
            ],
            "filter": [
              { "term": { "status": "1" } }
              {{#brand_filter}}
              , { "terms": { "brand": {{#toJson}}values{{/toJson}} } }
              {{/brand_filter}}
              {{#price_filter}}
              , { "range": { "price": {{#toJson}}price_filter{{/toJson}} } }
              {{/price_filter}}
            ]
          }
        },
        "sort": [
          {{#sort_by_sales}}
          { "sales": "desc" }
          {{/sort_by_sales}}
          {{^sort_by_sales}}
          { "_score": "desc" }
          {{/sort_by_sales}}
        ],
        "from": {{from}}{{^from}}0{{/from}},
        "size": {{size}}{{^size}}5{{/size}}
      }
    """
  }
}

// 2. 上线前必跑：只渲染不查库（测最小参数集、最大参数集、特殊字符）
POST /_render/template
{
  "id": "ecom_search_v1",
  "params": {
    "keyword": "耳机",
    "brand_filter": { "values": ["索尼", "华为"] },
    "price_filter": { "gte": 1000, "lte": 2500 },
    "sort_by_sales": true
  }
}

// 3. 正式执行：URL 务必带上索引/别名，不要裸写 POST /_search/template
POST /test/_search/template
{
  "id": "ecom_search_v1",
  "params": {
    "keyword": "耳机",
    "brand_filter": { "values": ["索尼", "华为"] },
    "price_filter": { "gte": 1000, "lte": 2500 },
    "sort_by_sales": true
  }
}
```

---

## 二、Painless 脚本 10 分钟速记

ES `lang` 支持 `painless`（默认，类 Java 安全沙箱脚本）、`mustache`（专用于搜索模板）、`expression`（Lucene 高速纯数值打分）。**核心原则：能不用脚本就不用，不得不用时牢记 5 条**：

1. **变量值一律走 `params.xxx`**：确保 `source` 字符串固定，ES 只编译一次并命中脚本缓存，避免反复编译触发限流报错（`circuit_breaking_exception` / `too_many_requests`）。
2. **改文档（`_update` / `_update_by_query`）**：通过 `ctx._source.字段名` 修改：
   ```json
   POST /test/_update_by_query?conflicts=proceed
   {
     "query": {
       "bool": {
         "filter": [
           { "term": { "status": "1" } },
           { "term": { "brand": "索尼" } }
         ]
       }
     },
     "script": {
       "lang": "painless",
       "source": "ctx._source.price += params.delta",
       "params": { "delta": 100 }
     }
   }
   ```
3. **查/排/打分（`script_score`）**：用 **`doc['字段名'].value`**（走内存 `doc_values`），**严禁用 `params._source`**（每条文档反序列化 JSON 慢到炸），且先判空 `doc['xxx'].size() > 0`。
4. **临时计算字段（`runtime_mappings`）**：读 `doc[...]` 后 `emit(值)`。
5. **聚合二次计算（`bucket_script`）**：引用 `params.子聚合名`。

---

## 三、ES SQL 速记（对比 ES|QL）

- 接口：`POST /_sql?format=txt`，附带翻译调试接口 **`POST /_sql/translate`**（可直接看 ES 把 SQL 翻译成了什么 Query DSL，极佳学习工具）。
- 注意事项：尽量写**显式列名**（少用 `SELECT *`）；中文全文搜 `MATCH(title, '耳机', 'operator=AND')` 尽量**不要开 `fuzziness=AUTO`**（英文拼写纠错对中文容易召回无关词）。
- **ES 9.x 选型建议**：新项目分析查询优先用 **ES|QL**（原生向量化引擎 + `EVAL` + `LOOKUP JOIN`），传统 ES SQL 多用于存量 BI/JDBC 对接。
