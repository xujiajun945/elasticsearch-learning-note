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
3. **超复杂固定 DSL（如 50 行 `function_score` + 多层 `aggs`）**：用 `withJson(new StringReader(json))` 或 ES **Search Template（`_scripts` + Mustache）** 模板化，保留 Kibana 一键调试优势（详见 [special-search-template-and-painless.md](special-search-template-and-painless.md)）。

---

## 第 13 课（下）：分布式读写路由原理与分片容量规划铁律

### 一、路由公式与自定义 `?routing=`
$$\text{shard\_num} = \text{hash}(\text{\_routing}) \bmod \text{number\_of\_primary\_shards}$$

- `_routing` 默认等于文档 `_id`。一旦改了主分片数（分母改变），老文档按 `_id` 路由全错位，因此**主分片数建表后不可直接修改**，扩容只能建新索引 + `_reindex` + Alias 原子切换。
- **自定义 `?routing=merchant_id`（多租户/按大客户分片加速）**：写入和查询都带同一个 routing 值，同一客户的数据全部落到同一主分片，查询精准只打 **1 个分片**，免去全分片广播。
- ⚠️ **必防坑**：绝对不能选高度倾斜的键（如头部大商家占 80% 订单），否则会把单个分片打爆变成数据热点！

### 二、分布式读写全链路
1. **写请求（4 步）**：
   - 请求打到任意节点 → 担任 **Coordinating Node（协调节点）**；
   - 按路由公式算出目标 **Primary Shard**，转发至主分片所在节点；
   - 主分片写本地（Memory Buffer + Translog），**并行转发给所有活跃 Replica 副本分片**；
   - 所有活跃副本写完回 ACK 给主分片 → 主分片回协调节点 → 返回客户端 `201/200`。
2. **读请求（分两种）**：
   - **按 `_id` 点查（`GET /idx/_doc/1`）**：精准路由直达，从主或副本中自适应挑最空闲的一个读，**1 跳直达，不广播**。
   - **条件搜索（`POST /idx/_search`）—— Query Then Fetch 两阶段**：
     - **Phase 1（Query）**：协调节点向全部主/副分片并行广播 → 各分片只返回 **Top N 文档 ID + 排序值** → 协调节点全局归并排序敲定最终 Top N ID（`from + size` 深分页正死在这一步 OOM！）；
     - **Phase 2（Fetch）**：协调节点仅按最终 ID 向对应分片捞取完整 `_source` JSON 返回。

### 三、生产分片容量规划 4 条黄金铁律
1. **单分片黄金体积：`10 GB ~ 50 GB`**（搜索类 `20~30 GB`，日志类可到 `50 GB`）：
   - **严防过度分片（Oversharding）**：每个分片都是独立 Lucene 实例，吃 JVM 堆内存和文件句柄；小表（< 20GB）配 **`1` 个主分片**足矣；
   - **避免超大单分片（如 200 GB）**：节点宕机跨网恢复耗时长，吃不满多核并发。
2. **单节点分片数红线：每 `1 GB` JVM Heap ≤ `20` 个分片**（如 64G 机器 `-Xms31g -Xmx31g`，单节点总分片压在 **`600` 以内**；集群默认 `1000` 触发熔断）。
3. **主分片数估算**：`预期总数据量 / 30 GB`，再微调为 **Data 节点数的整数倍**使分布最均匀。
4. **副本数至少为 `1`，死守磁盘 3 道水位线（85% / 90% / 95%）**：
   - 总磁盘估算：`原始数据 × (1 + 副本数) × 1.5`；
   - **85%** 停止分配新分片；**90%** 尝试迁出分片；**95%** 索引强制锁成**只读（`read_only_allow_delete`）**！

### 四、Dev Tools 路由验证命令
```json
PUT /route_demo
{ "settings": { "number_of_shards": 3, "number_of_replicas": 0 } }

// 不带 routing：广播全部 3 个分片
GET /route_demo/_search_shards

// 带 routing：精准只命中 1 个分片
GET /route_demo/_search_shards?routing=merchant_1001
```

---

## 第 14 课：Snapshot 快照、Red/Yellow 排障、慢查询诊断与 Docker 容器化迁移（待学习 ⬅️）
