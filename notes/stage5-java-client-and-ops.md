# 第五阶段：Java 官方客户端、分布式架构与生产运维（第 13–14 课，更新中）

## 第 13 课（上）：Java 官方客户端 `elasticsearch-java:9.5.7` 实战

### 一、ES 9.x Java 客户端 3 大升级
1. **强制 Java 17+**（彻底告别 JDK 8）。
2. **底层升级 `Rest5Client`（Apache HttpClient 5）**：只需引入单个依赖（自带连接池与 Jackson 映射）：
   ```xml
   <dependency>
       <groupId>co.elastic.clients</groupId>
       <artifactId>elasticsearch-java</artifactId>
       <version>9.5.7</version>
   </dependency>
   ```
3. **Spring 全局单例原则**：`ElasticsearchClient` 线程安全且维护连接池，全应用只建 1 个单例 Bean（`@Bean(destroyMethod = "close")`），严禁每次请求 `new`。

### 二、4 段生产核心模板

#### 1. 极简 HTTPS 安全连接（5 行搞定）
```java
SSLContext sslContext = TransportUtils.sslContextFromHttpCaCrt(new File("/path/to/http_ca.crt"));
// 或证书指纹：TransportUtils.sslContextFromCaFingerprint("SHA256指纹");

ElasticsearchClient client = ElasticsearchClient.of(b -> b
    .host("https://你的Anolis8_IP:9200")
    .usernameAndPassword("elastic", "你的密码")
    .sslContext(sslContext)
);
```

#### 2. 拆变量拍平写动态多条件检索（避免 Lambda 套娃地狱！）
```java
List<Query> filters = new ArrayList<>();
if (minPrice != null) {
    filters.add(Query.of(q -> q.range(r -> r.number(n -> n.field("price").gte(minPrice)))));
}
if (brand != null) {
    filters.add(Query.of(q -> q.term(t -> t.field("brand").value(brand))));
}
Query matchTitle = Query.of(q -> q.match(m -> m.field("title").query(keyword)));

SearchResponse<Product> resp = client.search(s -> s
    .index("shop_products")
    .size(10)
    .query(q -> q.bool(b -> b.must(matchTitle).filter(filters))),
    Product.class
);
```

#### 3. Bulk 批量写入与必写的 `errors()` 异常检查
```java
BulkResponse bulkResp = client.bulk(b -> {
    for (Product p : products) {
        b.operations(op -> op.index(idx -> idx
            .index("shop_products")
            .id(p.product_id())
            .document(p)));
    }
    return b;
});

if (bulkResp.errors()) {
    for (BulkResponseItem item : bulkResp.items()) {
        if (item.error() != null) {
            log.error("文档 {} 写入失败: {}", item.id(), item.error().reason());
        }
    }
}
```
> 高吞吐流式写入优先用客户端内置的异步攒批工具 **`BulkIngester`**。

#### 4. ES|QL 一行自动映射为 Java POJO / Record（零手拼 `columns + values`）
```java
public record BrandReport(String brand, Long cnt, Long total_sales) {}

String esql = """
    FROM shop_products
    | WHERE price >= ?
    | STATS cnt = COUNT(*), total_sales = SUM(sales) BY brand
    | SORT total_sales DESC
    | LIMIT 10
    """;

List<BrandReport> reports = client.esql().query(
    ObjectsEsqlAdapter.of(BrandReport.class),
    r -> r.query(esql).params(FieldValue.of(100))
);
```

### 三、破除“Lambda 套 Lambda 可读性差”的 3 招工程实践
1. **拆子条件为独立 `Query` 变量 / `List<Query>`**：天然适配动态筛选，扁平易读；
2. **报表、聚合、常规查询优先写 ES|QL 文本块 + `ObjectsEsqlAdapter`**（像 MyBatis SQL 一样清爽）；
3. **超复杂固定 DSL（如 50 行 `function_score` + 多层 `aggs`）**：用 `withJson(new StringReader(json))` 或 ES **Search Template（`_scripts`）** 模板化，保留 Kibana 一键调试优势。

---

## 第 13 课（下）：分布式读写路由与分片容量规划（待学习 ⬅️）
## 第 14 课：Snapshot 快照、故障排查、慢查询与 Docker 迁移（待学习）
