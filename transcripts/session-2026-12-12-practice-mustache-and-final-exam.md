# Elasticsearch 完整学习与实战对话实录

> 本文件完整记录了从“第一轮 ES 实战练习题”到“期末综合大测试与学习全景图”的完整对话过程，包含所有题目、原始作答（含 `.md` 文件全文）、实操报错排查、逐题批阅与专题精讲。

---

## 目录

- [第一阶段：第一轮实战练习（12 题）](#第一阶段第一轮实战练习12-题)
- [第二阶段：`post_filter` 专题精讲与理解复盘](#第二阶段post_filter-专题精讲与理解复盘)
- [第三阶段：第二轮进阶实战（5 题）](#第三阶段第二轮进阶实战5-题)
- [第四阶段：Java 生产实践、Mustache 模板精讲与 Painless 概览](#第四阶段java-生产实践mustache-模板精讲与-painless-概览)
- [第五阶段：期末综合大测试（极客书城 100 分）与后续排查](#第五阶段期末综合大测试极客书城-100-分与后续排查)

---

# 第一阶段：第一轮实战练习（12 题）

### 【提问】
> 给我出一点es的练习题

### 【出题】

直接基于刚才建的 **`product` 索引** 出一套循序渐进的实战题（覆盖 DSL、分词同义词、聚合、向量/混合检索和 ES SQL）。

#### 准备数据（直接粘到 Kibana 执行）

确保已把 `create_time.format` 改成了字符串，并先建好同义词集，再灌入下面 8 条测试数据（字段严格匹配 `dynamic: strict`）：

```json
PUT /_synonyms/product_synonyms_set
{
  "synonyms_set": [
    { "id": "syn-1", "synonyms": "耳机, 耳麦, 蓝牙耳机" },
    { "id": "syn-2", "synonyms": "手机, 智能手机" },
    { "id": "syn-3", "synonyms": "苹果, Apple" }
  ]
}
```

```json
POST /product/_bulk
{ "index": { "_id": "1" } }
{ "product_id": 1001, "title": "索尼 WH-1000XM5 头戴式主动降噪无线耳机", "brand": "索尼", "price": 2299.00, "sales": 3200, "status": "1", "create_time": "2026-01-10 10:00:00", "title_vec": [0.95, 0.85, 0.10, 0.05, 0.02, 0.01] }
{ "index": { "_id": "2" } }
{ "product_id": 1002, "title": "苹果 AirPods Pro 2 无线降噪入耳式耳机", "brand": "Apple", "price": 1799.50, "sales": 8500, "status": "1", "create_time": "2026-01-22 14:30:00", "title_vec": [0.92, 0.88, 0.12, 0.04, 0.05, 0.02] }
{ "index": { "_id": "3" } }
{ "product_id": 1003, "title": "华为 FreeBuds Pro 3 无线蓝牙耳机", "brand": "华为", "price": 1299.00, "sales": 4100, "status": "1", "create_time": "2026-02-05 09:15:00", "title_vec": [0.90, 0.70, 0.15, 0.08, 0.03, 0.02] }
{ "index": { "_id": "4" } }
{ "product_id": 1004, "title": "小米入门级有线运动耳麦", "brand": "小米", "price": 99.90, "sales": 12000, "status": "0", "create_time": "2026-02-18 18:00:00", "title_vec": [0.85, 0.20, 0.10, 0.05, 0.02, 0.01] }
{ "index": { "_id": "5" } }
{ "product_id": 1005, "title": "苹果 iPhone 16 Pro 256G 5G智能手机", "brand": "Apple", "price": 7999.00, "sales": 6400, "status": "1", "create_time": "2026-03-01 12:00:00", "title_vec": [0.10, 0.05, 0.95, 0.90, 0.10, 0.05] }
{ "index": { "_id": "6" } }
{ "product_id": 1006, "title": "华为 Mate 70 Pro 卫星通信旗舰手机", "brand": "华为", "price": 6999.00, "sales": 5300, "status": "1", "create_time": "2026-03-12 16:20:00", "title_vec": [0.12, 0.08, 0.93, 0.85, 0.12, 0.06] }
{ "index": { "_id": "7" } }
{ "product_id": 1007, "title": "罗技 MX Mechanical 无线机械键盘", "brand": "罗技", "price": 899.00, "sales": 1900, "status": "1", "create_time": "2026-03-20 11:00:00", "title_vec": [0.05, 0.02, 0.10, 0.05, 0.96, 0.88] }
{ "index": { "_id": "8" } }
{ "product_id": 1008, "title": "索尼 WF-1000XM5 真无线降噪豆", "brand": "索尼", "price": 1599.00, "sales": 2700, "status": "1", "create_time": "2026-04-02 08:40:00", "title_vec": [0.91, 0.86, 0.08, 0.04, 0.02, 0.01] }
```

#### 一、基础篇（检索、过滤、同义词、高亮）
1. **复合过滤 + 排序 + 指定字段返回**：查询所有 **在售（`status = "1"`）**、价格在 **1000 ~ 2500 元**（含边界）之间的商品，按 **销量降序** 排列，结果只返回 `title`、`brand`、`price`、`sales`（不返回 `title_vec`）。
2. **验证同义词与分词器（排错必会）**：
   - 用 `_analyze` 接口分别查看 `"苹果蓝牙耳麦"` 在 `ik_max_word` 和 `ik_search` 下的分词结果。
   - 搜索关键词 `"耳麦"`，验证为什么只写 `match: { title: "耳麦" }` 能搜出索尼、苹果、华为的耳机（思考：如果把 `status: "0"` 排除掉，还会命中小米吗？）。
3. **`must` vs `filter` + `must_not` + 高亮**：搜索标题包含 `"无线"` 的在售商品，**排除** 品牌为 `"小米"` 的商品，并要求过滤条件不参与相关性打分（走缓存）；给命中的 `title` 加上 `<em>` 高亮标签。
4. **精准字段 vs 多字段搜索**：写两条查询分别测试：
   - 精确查 `brand` 为 `"Apple"` 的商品（思考：这里该用 `term` 还是 `match`？查 `"苹果"` 能不能命中 `brand`？）；
   - 用 `brand.text` 查 `"苹果"`，看能否命中 `brand: "Apple"` 的商品，想想为什么。

#### 二、进阶篇（相关性调优 & 聚合分析）
5. **多字段加权搜索（`multi_match`）**：用户输入 `"苹果 耳机"`，同时在 `title` 和 `brand.text` 两个字段中搜索，要求 `title` 权重是 `brand.text` 的 **3 倍**，且只返回在售商品。
6. **业务加权排序（`function_score`）**：搜索 `"降噪耳机"`（在售），不按纯销量死排序，而是保留文本相关性打分，同时让 **销量越高、排名越靠前**（提示：用 `field_value_factor` 搭配 `log1p`，防止高销量把相关度彻底淹没）。
7. **分组统计聚合（Bucket + Metric Aggs）**：统计 **在售商品** 中，每个 `brand` 分别有：商品数量、平均价格、最高销量、总销量，并要求按 **总销量倒序** 排列品牌分桶（且 `size: 0`，不返回明细文档）。
8. **价格分档 + 按月统计上新**：同时写两个聚合：按价格分 3 档（`0~1000`、`1000~3000`、`3000以上`）；按 `create_time` 以 **月（month）** 为间隔做 `date_histogram`，统计每个月上新了多少商品。
9. **电商筛选页经典题（`post_filter`）**：用户搜 `"耳机"`（在售）并在页面上勾选了品牌 `"索尼"`：要求 **返回的商品列表** 只有索尼的耳机，但 **右侧品牌筛选聚合** 仍然要返回所有命中 `"耳机"` 的品牌计数（索尼、Apple、华为等）。

#### 三、高阶实战篇（向量检索、混合检索、ES SQL）
10. **语义向量检索（kNN + Filter）**：假设用户搜 `"安静听歌的头戴装备"` 对应的向量是 `[0.93, 0.87, 0.10, 0.05, 0.02, 0.01]`，用 `knn` 召回最相似的 **Top 3 在售商品**，观察第 8 条“降噪豆”（标题里根本没写“耳机”二字）有没有被召回。
11. **混合检索（关键词 BM25 + 向量 kNN）**：结合 `query`（搜 `"降噪"`）和 `knn`（使用第 10 题的向量），把文本打分和向量打分融合在一起（通过 `boost` 调权重，基础免费版即可运行）。
12. **ES SQL 实战**：用 `POST /_sql?format=txt` 写一条 SQL：查在售商品中，标题全文匹配 `"耳机"` 且价格在 1000~2500 之间，按销量降序取前 3 条（再用 `POST /_sql/translate` 看它翻译出的 DSL 和第 1 题写的有什么异同）。

---

### 【我的作答（第一轮答案全文）】

````markdown
# 准备数据
PUT /_synonyms/product_synonyms_set
{
    "synonyms_set": [
        {"id": "syn-1", "synonyms": "耳机, 耳麦, 蓝牙耳机"},
        {"id": "syn-2", "synonyms": "手机, 智能手机"},
        {"id": "syn-3", "synonyms": "苹果, Apple"}
    ]
}

PUT /product_test_v3
{
    "settings": {
        "number_of_replicas": 0,
        "number_of_shards": 1,
        "analysis": {
            "filter": {
                "test_synonyms_graph": {
                    "type": "synonym_graph",
                    "updateable": true,
                    "synonyms_set": "product_synonyms_set"
                }
            },
            "analyzer": {
                "ik_search": {
                    "type": "custom",
                    "tokenizer": "ik_smart",
                    "filter": ["lowercase", "test_synonyms_graph"]
                }
            }
        }
    },
    "mappings": {
        "dynamic": "strict",
        "properties": {
            "product_id": {"type": "long"},
            "title": {"type": "text", "analyzer": "ik_max_word", "search_analyzer": "ik_search"},
            "brand": {
                "type": "keyword", 
                "ignore_above": 256, 
                "fields": {
                    "text": {
                        "type": "text",
                        "analyzer": "ik_max_word",
                        "search_analyzer": "ik_search"
                    }
                }
            },
            "price": {"type": "scaled_float", "scaling_factor": 100},
            "sales": {"type": "integer"},
            "status": {"type": "keyword"},
            "create_time": {"type": "date", "format": "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"},
            "title_vec": {
                "type": "dense_vector",
                "dims": 6,
                "index": true,
                "similarity": "cosine",
                "index_options": {
                    "type": "hnsw"
                }
            }
        }
    }
}

POST /product_test/_bulk
{ "index": { "_id": "1" } }
{ "product_id": 1001, "title": "索尼 WH-1000XM5 头戴式主动降噪无线耳机", "brand": "索尼", "price": 2299.00, "sales": 3200, "status": "1", "create_time": "2026-01-10 10:00:00", "title_vec": [0.95, 0.85, 0.10, 0.05, 0.02, 0.01] }
{ "index": { "_id": "2" } }
{ "product_id": 1002, "title": "苹果 AirPods Pro 2 无线降噪入耳式耳机", "brand": "Apple", "price": 1799.50, "sales": 8500, "status": "1", "create_time": "2026-01-22 14:30:00", "title_vec": [0.92, 0.88, 0.12, 0.04, 0.05, 0.02] }
{ "index": { "_id": "3" } }
{ "product_id": 1003, "title": "华为 FreeBuds Pro 3 无线蓝牙耳机", "brand": "华为", "price": 1299.00, "sales": 4100, "status": "1", "create_time": "2026-02-05 09:15:00", "title_vec": [0.90, 0.70, 0.15, 0.08, 0.03, 0.02] }
{ "index": { "_id": "4" } }
{ "product_id": 1004, "title": "小米入门级有线运动耳麦", "brand": "小米", "price": 99.90, "sales": 12000, "status": "0", "create_time": "2026-02-18 18:00:00", "title_vec": [0.85, 0.20, 0.10, 0.05, 0.02, 0.01] }
{ "index": { "_id": "5" } }
{ "product_id": 1005, "title": "苹果 iPhone 16 Pro 256G 5G智能手机", "brand": "Apple", "price": 7999.00, "sales": 6400, "status": "1", "create_time": "2026-03-01 12:00:00", "title_vec": [0.10, 0.05, 0.95, 0.90, 0.10, 0.05] }
{ "index": { "_id": "6" } }
{ "product_id": 1006, "title": "华为 Mate 70 Pro 卫星通信旗舰手机", "brand": "华为", "price": 6999.00, "sales": 5300, "status": "1", "create_time": "2026-03-12 16:20:00", "title_vec": [0.12, 0.08, 0.93, 0.85, 0.12, 0.06] }
{ "index": { "_id": "7" } }
{ "product_id": 1007, "title": "罗技 MX Mechanical 无线机械键盘", "brand": "罗技", "price": 899.00, "sales": 1900, "status": "1", "create_time": "2026-03-20 11:00:00", "title_vec": [0.05, 0.02, 0.10, 0.05, 0.96, 0.88] }
{ "index": { "_id": "8" } }
{ "product_id": 1008, "title": "索尼 WF-1000XM5 真无线降噪豆", "brand": "索尼", "price": 1599.00, "sales": 2700, "status": "1", "create_time": "2026-04-02 08:40:00", "title_vec": [0.91, 0.86, 0.08, 0.04, 0.02, 0.01] }

POST /_aliases?pretty=true
{
    "actions": [
        {
            "add": {
                "index": "product_test_v3",
                "alias": "test"
            }
        }
    ]
}

# 1. 查询所有 在售（status = "1"）、价格在 1000 ~ 2500 元（含边界）之间的商品，按 销量降序 排列，结果只返回 title、brand、price、sales（不返回 title_vec）
POST /test/_search
{
    "_source": ["title", "brand", "price", "sales"],
    "query": {
        "bool": {
            "filter": [
                {"term": {"status": "1"}},
                {"range": {"price": {"gte": 1000, "lte": 2500}}}
            ]
        }
    },
    "sort": [
        {"sales": {"order": "desc"}}
    ]
}

POST /_query?format=json
{
    "query": """
        FROM test
        | WHERE status == ? AND price >= ? AND price <= ?
        | KEEP title, brand, price, sales
        | SORT sales DESC
    """,
    "params": ["1", 1000, 2500]
}

# 2. 
# 1) 用 _analyze 接口分别查看 "苹果蓝牙耳麦" 在 ik_max_word 和 ik_search 下的分词结果。
# 2) 搜索关键词 "耳麦"，验证为什么只写 match: { title: "耳麦" } 能搜出索尼、苹果、华为的耳机（思考：如果把 status: "0" 排除掉，还会命中小米吗？）。
GET /_analyze
{
    "analyzer": "ik_max_word",
    "text": "苹果蓝牙耳麦"
}
GET /_analyze
{
    "analyzer": "ik_smart",
    "text": "苹果蓝牙耳麦"
}

// 因为有同义词filter, 耳机耳麦蓝牙耳机在一组同义词里, 如果排除status: "0" 小米就不命中了
POST /test/_search
{
    "query": {
        "match": {
            "title": "耳麦"
        }
    },
    "sort": [
        {
            "_score": {
                "order": "desc"
            }
        }
    ]
}

POST /_query?format=json
{
    "query": """
        FROM test METADATA _score
        | WHERE MATCH(title, ?)
        | SORT _score DESC
    """,
    "params": ["耳麦"]
}

# 3. 搜索标题包含 "无线" 的在售商品，排除 品牌为 "小米" 的商品，并要求：过滤条件不参与相关性打分（走缓存）；给命中的 title 加上 <em> 高亮标签。
POST /test/_search
{
    "query": {
        "bool": {
            "must": [
                {"match": {"title": "无线"}}
            ],
            "must_not": [
                {"term": {"brand": "小米"}}
            ]
        }
    },
    "highlight": {"fields": {"title": {}}}
}

// ES|QL 9.6版本才支持highlight, 这里不支持
POST /_query?format=json
{
    "query": """
        FROM test
        | WHERE MATCH(title, ?) AND brand != ?
//        | HIGHLIGHT
    """,
    "params": ["无线", "小米"]
}

# 4. 写两条查询分别测试：
# 1) 精确查 brand 为 "Apple" 的商品（思考：这里该用 term 还是 match？查 "苹果" 能不能命中 brand？）；
# 2) 用 brand.text 查 "苹果"，看能否命中 brand: "Apple" 的商品，想想为什么。

// 这里应该使用filter 的term 查苹果不能命中brand
POST /test/_search
{
    "query": {
        "bool": {
            "filter": [
                {"term": {"brand": "Apple"}}
            ]
        }
    }
}

POST /_query?format=json
{
    "query": """
        FROM test
        | WHERE brand == ?
    """,
    "params": ["Apple"]
}

// 用brand.text查,也需要用match查才能用"苹果" 命中"Apple"
POST /test/_search
{
    "query": {
        "match": {
            "brand.text": "苹果"
        }
    }
}

POST /_query?format=json
{
    "query": """
        FROM test
        | WHERE MATCH(brand.text, ?)
    """,
    "params": ["苹果"]
}

# 5. 用户输入 "苹果 耳机"，同时在 title 和 brand.text 两个字段中搜索，要求 title 权重是 brand.text 的 3 倍，且只返回在售商品。
POST /test/_search
{
    "query": {
        "function_score": {
            "query": {
                "bool": {
                    "must": [
                        {
                            "match": {
                                "title": "苹果 耳机"
                            }
                        },
                        {
                            "match": {
                                "brand.text": "苹果 耳机"
                            }
                        }
                    ],
                    "filter": [
                        {"term": {"status": "1"}}
                    ]
                }
            },
            "functions": [
                {
                    "filter": {
                        "term": {"title": "苹果 耳机"}
                    },
                    "weight": 3
                }
            ]
        }
    }
}

# 6. 搜索 "降噪耳机"（在售），不按纯销量死排序，而是保留文本相关性打分，同时让 销量越高、排名越靠前（提示：用 field_value_factor 搭配 log1p，防止高销量把相关度彻底淹没）。
POST /test/_search
{
    "query": {
        "function_score": {
            "query": {
                "bool": {
                    "must": [
                        {"match": {"title": "降噪耳机"}}
                    ],
                    "filter": [
                        {"term": {"status": "1"}}
                    ]
                }
            },
            "functions": [
                {
                    "field_value_factor": {
                        "field": "title",
                        "factor": 1.2
                    }
                }
            ]
        }
    },
    "sort": [
        {
            "_score": {"order": "desc"}
        },
        {
            "sales": {"order": "desc"}
        }
    ]
}

# 7. 统计 在售商品 中，每个 brand 分别有：
# 商品数量
# 平均价格
# 最高销量
# 总销量
# 并要求按 总销量倒序 排列品牌分桶（且 size: 0，不返回明细文档）。
POST /test/_search
{
    "size": 0,
    "aggs": {
        "by_brand": {
            "terms": {
                "field": "brand",
                "order": {
                    "sum_sales": "desc"
                }
            },
            "aggs": {
                "product_count": {
                    "value_count": {
                        "field": "product_id"
                    }
                },
                "price_avg": {
                    "avg": {
                        "field": "price"
                    }
                },
                "max_sales": {
                    "max": {
                        "field": "sales"
                    }
                },
                "sum_sales": {
                    "sum": {
                        "field": "sales"
                    }
                }
            }
        }
    }
}

# 8. 同时写两个聚合：
# 1) 按价格分 3 档：0~1000、1000~3000、3000以上，看每档有几个商品；
# 2) 按 create_time 以 月（month） 为间隔做 date_histogram，统计每个月上新了多少商品。
POST /test/_search
{
    "size": 0,
    "aggs": {
        "lt1000": {
            "filter": {
                "range": {
                    "price": {
                        "gte": 0,
                        "lt": 1000
                    }
                }
            }
        },
        "gte1000lt3000": {
            "filter": {
                "range": {
                    "price": {
                        "gte": 1000,
                        "lt": 3000
                    }
                }
            }
        },
        "gte3000": {
            "filter": {
                "range": {
                    "price": {
                        "gte": 3000
                    }
                }
            }
        }
    }
}

POST /test/_search
{
    "size": 0,
    "aggs": {
        "panel": {
            "date_histogram": {
                "field": "create_time",
                "calendar_interval": "month",
                "time_zone": "+08:00",
                "min_doc_count": 0,
                "format": "yyyy-MM-dd"
            },
            "aggs": {
                "product_count": {
                    "value_count": {
                        "field": "product_id"
                    }
                }
            }
        }
    }
}

POST /_query?format=json
{
    "query": """
        FROM test
        | STATS product_count = COUNT(product_id) BY panel = BUCKET(create_time, 1 month)
        | SORT panel
    """
}

# 9. 用户搜 "耳机"（在售）并在页面上勾选了品牌 "索尼"：要求 返回的商品列表 只有索尼的耳机，但 右侧品牌筛选聚合 仍然要返回所有命中 "耳机" 的品牌计数（索尼、Apple、华为等）。
POST /test/_search
{
    "query": {
        "bool": {
            "filter": [
                {"term": {"brand": "索尼"}},
                {"term": {"status": "1"}}
            ],
            "must": [
                {"match": {"title": "耳机"}}
            ]
        }
    },
    "aggs": {
        "by_brand": {
            "terms": {
                "field": "brand"
            }
        }
    }
}

# 10. 假设用户搜 "安静听歌的头戴装备" 对应的向量是 [0.93, 0.87, 0.10, 0.05, 0.02, 0.01]，用 knn 召回最相似的 Top 3 在售商品，观察第 8 条“降噪豆”（标题里根本没写“耳机”二字）有没有被召回！
POST /test/_search
{
    "knn": {
        "field": "title_vec",
        "k": 3,
        "query_vector": [0.93, 0.87, 0.10, 0.05, 0.02, 0.01]
    }
}

# 11. 结合 query（搜 "降噪"）和 knn（使用第 10 题的向量），把文本打分和向量打分融合在一起（通过 boost 调权重，基础免费版即可运行），体会为什么电商搜索现在普遍做混合召回。
POST /test/_search
{
    "query": {
        "match": {
            "title": {
                "boost": 1,
                "query": "降噪"
            }
        }
    },
    "knn": {
        "field": "title_vec",
        "query_vector": [0.93, 0.87, 0.10, 0.05, 0.02, 0.01],
        "k": 3,
        "boost": 60
    }
}

# 12. 用 POST /_sql?format=txt 写一条 SQL：查在售商品中，标题全文匹配 "耳机" 且价格在 1000~2500 之间，按销量降序取前 3 条（再用 POST /_sql/translate 看它翻译出的 DSL 和你第 1 题写的有什么异同）。
POST /_sql?format=txt
{
    "query": """
    SELECT * FROM test WHERE MATCH(title, '耳机', 'operator=AND;fuzziness=AUTO') AND price >= 1000 AND price <= 2500 ORDER BY sales DESC LIMIT 3
    """
}
````

---

### 【第一轮批阅与纠偏】

| 题号 | 结论 | 核心点 |
|---|---|---|
| 准备数据 | ⚠️ 小坑 | `_bulk` 写入的索引名 `product_test` 和建的 `product_test_v3` 没对上 |
| 第 1 题 | ✅ 满分 | DSL 和 ES\|QL 都很规范 |
| 第 2 题 | ⚠️ 差一点 | 测的是 `ik_smart` 而不是自定义的 `ik_search` |
| 第 3 题 | ⚠️ 漏条件 | 漏了 `status = "1"` 过滤 |
| 第 4 题 | ✅ 满分 | 写法和理解都准确 |
| 第 5 题 | ❌ 需重写 | 误用 `bool.must` + `function_score` + `term` 查 `text` |
| 第 6 题 | ❌ 需重写 | `field_value_factor` 填成了 `title`，缺 `log1p` |
| 第 7 题 | ⚠️ 漏条件 | 聚合本身满分，漏了顶层 `status = "1"` 过滤 |
| 第 8 题 | ⚠️ 可优化 | `date_histogram` 很棒；价格分档建议用 `range` 聚合且合并到一次请求 |
| 第 9 题 | ❌ 需重写 | 品牌放进了 `query`，导致聚合只剩索尼，应改用 `post_filter` |
| 第 10 题 | ⚠️ 漏条件 | 漏了 `knn.filter` 过滤在售商品 |
| 第 11 题 | ✅ 优秀 | `boost: 60` 很有感觉，补充双路同步过滤的线上大坑 |
| 第 12 题 | ⚠️ 漏条件 | 漏了 `status = '1'`，另提醒中文少开 `fuzziness=AUTO` |

#### 重点纠偏代码汇总

- **题 2（索引级 `_analyze`）**：
```json
GET /test/_analyze
{
  "analyzer": "ik_search",
  "text": "苹果蓝牙耳麦"
}
```
- **题 5（`multi_match` 字段加权，不要用 `bool.must` 变 AND，不要用 `term` 查分词 `text`）**：
```json
POST /test/_search
{
  "query": {
    "bool": {
      "must": [
        {
          "multi_match": {
            "query": "苹果 耳机",
            "fields": ["title^3", "brand.text"]
          }
        }
      ],
      "filter": [
        { "term": { "status": "1" } }
      ]
    }
  }
}
```
- **题 6（`field_value_factor` 必须填数值字段 `sales` + `log1p`）**：
```json
POST /test/_search
{
  "query": {
    "function_score": {
      "query": {
        "bool": {
          "must": [{ "match": { "title": "降噪耳机" } }],
          "filter": [{ "term": { "status": "1" } }]
        }
      },
      "functions": [
        {
          "field_value_factor": {
            "field": "sales",
            "factor": 0.1,
            "modifier": "log1p",
            "missing": 1
          }
        }
      ],
      "boost_mode": "multiply"
    }
  }
}
```
- **题 8（`range` 聚合 + 合并请求）**：
```json
POST /test/_search
{
  "size": 0,
  "aggs": {
    "price_ranges": {
      "range": {
        "field": "price",
        "ranges": [
          { "key": "0~1000", "from": 0, "to": 1000 },
          { "key": "1000~3000", "from": 1000, "to": 3000 },
          { "key": "3000以上", "from": 3000 }
        ]
      }
    },
    "monthly_new": {
      "date_histogram": {
        "field": "create_time",
        "calendar_interval": "month",
        "time_zone": "+08:00",
        "min_doc_count": 0,
        "format": "yyyy-MM"
      }
    }
  }
}
```
- **题 9（`post_filter`）**：
```json
POST /test/_search
{
  "query": {
    "bool": {
      "must": [{ "match": { "title": "耳机" } }],
      "filter": [{ "term": { "status": "1" } }]
    }
  },
  "post_filter": {
    "term": { "brand": "索尼" }
  },
  "aggs": {
    "by_brand": { "terms": { "field": "brand" } }
  }
}
```
- **题 10（`knn.filter`）**：
```json
POST /test/_search
{
  "knn": {
    "field": "title_vec",
    "query_vector": [0.93, 0.87, 0.10, 0.05, 0.02, 0.01],
    "k": 3,
    "num_candidates": 20,
    "filter": { "term": { "status": "1" } }
  }
}
```
- **题 11 提醒**：顶层 `query` 和顶层 `knn` 是独立召回取并集再相加分数，过滤条件（如 `status = "1"`）两边都必须同步加。
- **题 12（ES SQL 显式列 + 在售过滤 + 中文不开 `fuzziness=AUTO`）**：
```sql
SELECT title, brand, price, sales
FROM test
WHERE status = '1'
  AND MATCH(title, '耳机', 'operator=AND')
  AND price >= 1000 AND price <= 2500
ORDER BY sales DESC
LIMIT 3
```

---

# 第二阶段：`post_filter` 专题精讲与理解复盘

### 【提问】
> 你能给我讲讲post filter吗

### 【讲解】
`post_filter` 是 Elasticsearch 专门为了 **“电商多维筛选（Faceted Search）”** 设计的机制。一句话总结：
> **`query` 同时过滤 `hits`（文档列表）和 `aggs`（聚合结果）；`post_filter` 只过滤 `hits`，不影响 `aggs`。**

#### 执行顺序
```text
全部文档
  │
  ▼
[1] query（如：title 匹配 "耳机" + status = "1"）
  │
  ├──▶ [2] aggs（基于 query 结果统计 → 得到 索尼(2)、Apple(1)、华为(1)）
  │
  └──▶ [3] post_filter（如：brand = "索尼" → 只过滤最终返回的文档）
         │
         ▼
       最终返回的 hits（只有索尼的耳机）
```

#### 多维度同时筛选联动示例（品牌 + 价格）
```json
"post_filter": {
  "bool": {
    "filter": [
      { "term": { "brand": "索尼" } },
      { "range": { "price": { "gte": 1000, "lte": 2000 } } }
    ]
  }
},
"aggs": {
  "brands_under_price": {
    "filter": { "range": { "price": { "gte": 1000, "lte": 2000 } } },
    "aggs": {
      "by_brand": { "terms": { "field": "brand" } }
    }
  },
  "prices_under_brand": {
    "filter": { "term": { "brand": "索尼" } },
    "aggs": {
      "by_price": {
        "range": {
          "field": "price",
          "ranges": [
            { "to": 1000 },
            { "from": 1000, "to": 2000 },
            { "from": 2000 }
          ]
        }
      }
    }
  }
}
```

#### 两个必记注意事项
1. **没有 `aggs` 时千万别用 `post_filter`**：所有过滤条件都应放 `query.bool.filter`，避免主查询先扫描无用文档造成性能浪费。
2. **`post_filter` 不参与相关性打分**：属于 filter context，不改变 `_score`。

---

### 【我的理解总结】
> 我说下我的学习理解, 首先就是query的条件对文档和聚合指标都适用, post filter内的条件只对文档生效不对聚合指标生效,但是聚合指标内还可以有filter过滤

### 【确认与闭环补充】
完全正确！再补上最后一块拼图 **`global`**：

| 层级 | 作用对象 | 典型用途 |
|---|---|---|
| **`query`** | 文档（`hits`） + 聚合（`aggs`） | 搜索词、全局硬条件（如在售 `status = "1"`） |
| **`post_filter`** | **只管**文档（`hits`） | 用户勾选的筛选项，只过滤列表不破坏筛选栏聚合 |
| **`aggs` 内的 `filter`** | **只管**当前这支聚合（及其子聚合） | 多维度筛选联动，互不影响其他聚合和 `hits` |
| **`aggs` 内的 `global`** | **跳出 `query`，管全索引** | 全站基准统计（如全站所有商品均价对比） |

---

# 第三阶段：第二轮进阶实战（5 题）

### 【提问】
> 再给我来5题

### 【出题】
1. **多维筛选联动 + 全站对比（`post_filter` + `aggs.filter` + `global`）**：基于 `test` 索引，用户搜 `"耳机"`（仅在售），勾选品牌=`"索尼"` 和价格 `1000 ~ 2000`，1 次请求返回：商品列表、品牌筛选聚合（受价格限制）、价格筛选聚合（3 档，受品牌限制）、全站均价对比（`global`）。
2. **电商 SKU 经典坑（`nested` + `inner_hits` + 嵌套聚合）**：新建 `product_sku` 写入 2 条带多规格 `skus` 的商品，思考非 `nested` 拍平误匹配原因；查拥有“黑色 且 库存 > 0”的 SKU 并用 `inner_hits` 返回；用 `nested` 聚合统计每种 `color` 的总库存。
3. **深分页实战（`PIT` + `search_after`）**：`test` 索引在售商品按 `sales` 降序每页 3 条，创建 `PIT` → 翻第 1 页 → 翻第 2 页 → 释放 `PIT`，思考 `sales` 相同时如何加 tie-breaker。
4. **Painless 批量改价 + 乐观锁并发控制**：用 `_update_by_query` + `params` 给在售索尼商品涨价 100 并说明为何不硬编码；演示 `if_seq_no` + `if_primary_term` 乐观锁更新。
5. **生产零停机改字段类型（`_reindex` + 别名原子切换）**：将 `product_test_v3` 的 `product_id` 从 `long` 改为 `keyword`，写出建 `product_test_v4` → `_reindex` → 原子 `_aliases` 切换 → 验收命令。

---

### 【我的作答（第二轮答案全文）】

> 我有一些不会, 因为老师上课没讲过,希望老师把我没写对的地方好好讲讲

````markdown
// ====================== es 实战练习2 =============================
# 1. 基于你的 test 索引，模拟用户搜索 "耳机"（仅在售），同时在筛选栏勾选了 品牌 = "索尼" 和 价格 1000 ~ 2000。要求用 1 次 _search 请求 返回以下 4 块内容：
# 1) 商品列表（hits）：同时满足“索尼”且“1000~2000”的在售耳机；
# 2) 品牌筛选聚合：受价格 1000~2000 限制，但不受品牌 "索尼" 限制；
# 3) 价格筛选聚合：分 0~1000、1000~2000、2000以上 三档，受品牌 "索尼" 限制，但不受价格限制；
# 4) 全站对比指标：用 global 聚合算出整个索引所有商品（不管搜没搜“耳机”、不管在不在售）的平均价格。
POST /test/_search
{
    "query": {
        "bool": {
            "must": [
                {"match": {"title": {"query": "耳机"}}}
            ],
            "filter": [
                {"term": {"status": "1"}}
            ]
        }
    },
    "post_filter": {
        "bool": {
            "filter": [
                {"term": {"brand": "索尼"}},
                {"range": {"price": {"gte": 1000, "lte": 2000}}}
            ]
        }
    },
    "aggs": {
        "by_brand": {
            "terms": {"field": "brand"},
            "aggs": {
                "brand_range_price": {
                    "filter": {
                        "range": {
                            "price": {
                                "gte": 1000,
                                "lte": 2000
                            }
                        }
                    }
                }
            }
        },
        "by_price": {
            "filter": {
                "term": {"brand": "索尼"}
            },
            "aggs": {
                "range_price": {
                    "range": {
                        "field": "price",
                        "ranges": [
                            {"key": "0~1000", "from": 0, "to": 1000},
                            {"key": "1000~2000", "from": 1000, "to": 2000},
                            {"key": "2000以上", "from": 2000}
                        ]
                    }
                }
            }
        }
    }
}

# 2. 新建一个索引 product_sku，写入下面 2 条带多规格 SKU 的商品：
PUT /product_sku
{
    "settings": {
        "number_of_replicas": 0,
        "number_of_shards": 1
    },
    "mappings": {
        "properties": {
            "title": {"type": "text", "analyzer": "ik_max_word", "search_analyzer": "ik_smart"},
            "sku": {
                "type": "nested",
                "properties": {
                    "color": {"type": "keyword"},
                    "storage": {"type": "keyword"},
                    "stock": {"type": "integer"}
                }
            }
        }
    }
}

POST /product_sku/_bulk
{"index": {}}
{ "title": "iPhone 16 Pro", "skus": [
    { "color": "黑色", "storage": "256G", "stock": 10 },
    { "color": "白色", "storage": "512G", "stock": 0 }
]}
{"index": {}}
{ "title": "Mate 70 Pro", "skus": [
    { "color": "黑色", "storage": "512G", "stock": 5 },
    { "color": "绿色", "storage": "256G", "stock": 8 }
]}

// 如果是object, 查“黑色 且 512G”，iPhone 16 Pro 会被错误命中, 因为非nested, 属性会拍平

POST /product_sku/_search
{
    "query": {
        "bool": {
            "filter": [
                {"term": {"sku.color": "黑色"}},
                {"range": {"sku.stock": {"gt": 0}}}
            ]
        }
    }
}

POST /product_sku/_search
{
    "size": 0,
    "aggs": {
        "sku_aggs": {
            "terms": {
                "field": "sku.color"
            },
            "aggs": {
                "sum_sku_stock": {
                    "sum": {
                        "field": "sku.stock"
                    }
                }
            }
        }
    }
}

# 3. 深分页
POST /test/_search
{
    "query": {
        "term": {"status": "1"}
    },
    "sort": [
        {"sales": {"order": "desc"}}
    ],
    "from": 0,
    "size": 3
}

POST /test/_search
{
    "query": {
        "term": {"status": "1"}
    },
    "sort": [
        {"sales": {"order": "desc"}}
    ],
    "search_after": [5300],
    "size": 3
}

# 4. 乐观锁更新
GET /test/_doc/1

PUT /test/_doc/1?if_seq_no=9&if_primary_term=1
{ 
    "product_id": 1001, 
    "title": "索尼 WH-1000XM5 头戴式主动降噪无线耳机", 
    "brand": "索尼", 
    "price": 2299.00, 
    "sales": 3201, 
    "status": "1", 
    "create_time": "2026-01-10 10:00:00", 
    "title_vec": [0.95, 0.85, 0.10, 0.05, 0.02, 0.01] 
}

POST /test/_update/1?if_seq_no=10&if_primary_term=1
{
    "doc": {
        "sales": 3202
    }
}

# 5. 零停机改字段类型
PUT /product_test_v4
{
    "settings": {
        "number_of_replicas": 0,
        "number_of_shards": 1,
        "analysis": {
            "filter": {
                "test_synonyms_graph": {
                    "type": "synonym_graph",
                    "updateable": true,
                    "synonyms_set": "product_synonyms_set"
                }
            },
            "analyzer": {
                "ik_search": {
                    "type": "custom",
                    "tokenizer": "ik_smart",
                    "filter": ["lowercase", "test_synonyms_graph"]
                }
            }
        }
    },
    "mappings": {
        "dynamic": "strict",
        "properties": {
            "product_id": {"type": "keyword"},
            "title": {"type": "text", "analyzer": "ik_max_word", "search_analyzer": "ik_search"},
            "brand": {
                "type": "keyword", 
                "ignore_above": 256, 
                "fields": {
                    "text": {
                        "type": "text",
                        "analyzer": "ik_max_word",
                        "search_analyzer": "ik_search"
                    }
                }
            },
            "price": {"type": "scaled_float", "scaling_factor": 100},
            "sales": {"type": "integer"},
            "status": {"type": "keyword"},
            "create_time": {"type": "date", "format": "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"},
            "title_vec": {
                "type": "dense_vector",
                "dims": 6,
                "index": true,
                "similarity": "cosine",
                "index_options": {
                    "type": "hnsw"
                }
            }
        }
    }
}

POST /_reindex?wait_for_completion=false
{
    "source": {"index": "product_test_v3"},
    "dest": {"index": "product_test_v4"},
    "conflicts": "proceed"
}

GET /_tasks?detailed=true&actions=*reindex
GET /_tasks/qIVPprALRuitOy0FAko5tQ:700928

POST /_aliases
{
    "actions": [
        {
            "remove": {"index": "product_test_v3", "alias": "test"}
        },
        {
            "add": {"index": "product_test_v4", "alias": "test"}
        }
    ]
}

GET /product_test_v4
````

---

### 【第二轮逐题精讲与标准写法】

1. **第 1 题**：
   - `by_brand` 应 **先 `filter` 框价格范围，再做 `terms` 分桶**，避免出现 0 件商品的空品牌桶。
   - 补上 `global` 聚合：
   ```json
   "all_products": {
     "global": {},
     "aggs": { "avg_price": { "avg": { "field": "price" } } }
   }
   ```
2. **第 2 题（`nested` 底层与用法）**：
   - 小失误纠正：Mapping 里字段名 `sku` 与数据里 `skus` 拼写不一致；`_bulk` 的每条文档 JSON 必须单行 NDJSON。
   - 核心原理：`nested` 数组每个元素在 Lucene 底层都是**独立隐藏子文档**，普通 `term`/`terms` 看不到，必须用 `nested` 查询与 `nested` 聚合声明 `path` 钻进去。
   ```json
   // nested 查询 + inner_hits
   POST /product_sku/_search
   {
     "query": {
       "nested": {
         "path": "skus",
         "query": {
           "bool": {
             "filter": [
               { "term": { "skus.color": "黑色" } },
               { "range": { "skus.stock": { "gt": 0 } } }
             ]
           }
         },
         "inner_hits": {}
       }
     }
   }

   // nested 聚合
   POST /product_sku/_search
   {
     "size": 0,
     "aggs": {
       "in_skus": {
         "nested": { "path": "skus" },
         "aggs": {
           "by_color": {
             "terms": { "field": "skus.color" },
             "aggs": { "sum_sku_stock": { "sum": { "field": "skus.stock" } } }
           }
         }
       }
     }
   }
   ```
3. **第 3 题（`PIT` + `search_after` + tie-breaker）**：
   - 禁用大 `from`（防分片汇总 OOM）；`PIT` 提供轻量只读快照防翻页期间数据变动；加唯一兜底排序字段（`_shard_doc` 或业务唯一键）防同分漏数据。
   ```json
   POST /test/_pit?keep_alive=1m

   // 带 pit 时 URL 必须是 POST /_search（不带索引名）
   POST /_search
   {
     "size": 3,
     "query": { "term": { "status": "1" } },
     "pit": { "id": "<pit_id>", "keep_alive": "1m" },
     "sort": [{ "sales": "desc" }, { "_shard_doc": "asc" }]
   }

   // 下一页传 search_after + 上次响应最新返回的 pit_id
   POST /_search
   {
     "size": 3,
     "query": { "term": { "status": "1" } },
     "pit": { "id": "<最新pit_id>", "keep_alive": "1m" },
     "sort": [{ "sales": "desc" }, { "_shard_doc": "asc" }],
     "search_after": [4100, 2]
   }

   DELETE /_pit
   { "id": "<最后一次pit_id>" }
   ```
4. **第 4 题（`_update_by_query` + 乐观锁）**：
   - 乐观锁满分（冲突返回 `409 Conflict`）。
   - Painless 批量涨价（增量放 `params`，确保 `source` 只编译一次命中缓存，避免频繁编译触发限流）：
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
5. **第 5 题（零停机 `_reindex`）**：
   - 异步 `wait_for_completion=false` + `_tasks` + 原子 `_aliases` 非常专业！
   - 补上验收命令：
   ```json
   GET /_cat/aliases/test?v
   GET /_cat/indices/product_test_v*?v&h=index,docs.count,store.size
   ```

---

# 第四阶段：Java 生产实践、Mustache 模板精讲与 Painless 概览

### 4.1 Java 生产中如何处理复杂 Query 与 Response？

#### 【提问】
> 以为自己学的还可以,其实es知识还有好多我不知道的, es确实深奥, 然后我还有个疑问, 这么复杂的query和response, 一般都是怎么解析的, 生产上java代码里都是怎么处理的? 是先在kibana上跑, 然后对着返回的这么大一串繁琐的json解析的吗

#### 【解答要点】
1. **写查询**：确实几乎所有人都是先在 Kibana 把 DSL 调通验好，再翻译成 Java 代码或模板。
2. **解析响应**：**不用手动剥原始 JSON**！ES 8/9 官方强类型客户端 `elasticsearch-java` 直接将 `_source` 自动反序列化成 POJO（`SearchResponse<ProductDoc>`），聚合也通过强类型 API（`.sterms()` / `.range()` / `.avg()`）获取。
3. **超复杂 DSL 解耦**：用 `.withJson(...)` 或 **ES Search Template（`/_scripts`）** + 封装统一 `EsPageResult<T>` 工具类。

```java
SearchResponse<ProductDoc> response = esClient.search(s -> s
    .index("test")
    .query(q -> q.bool(b -> b
        .must(m -> m.match(mt -> mt.field("title").query("耳机")))
        .filter(f -> f.term(t -> t.field("status").value("1")))
    ))
    .postFilter(pf -> pf.term(t -> t.field("brand").value("索尼")))
    .aggregations("by_brand", a -> a.terms(t -> t.field("brand"))),
    ProductDoc.class
);
List<ProductDoc> list = response.hits().hits().stream().map(Hit::source).toList();
```

---

### 4.2 Search Template 用法与 Mustache 模板精讲

#### 【提问】
> 我现在想知道。 你刚刚说的 ES 的 search template 怎么用, 能给我一些例子吗?  
> 你这边给我详细介绍一下Mustache模板吧,然后我们把这部分的内容精讲一下,感觉是生产上很有用的知识, 搜索团队是不是很常用这个,你这边准备好了就开课

#### 【精讲核心笔记】
- **搜索团队使用现状**：中小厂全站搜索 + 大厂垂直搜索非常常用（策略与 Java 发版解耦、支持零发版 A/B 实验）；超大型主搜（淘宝/京东）因复杂改写逻辑会用独立搜索中台代码拼装。
- **核心心智（Logic-less 无逻辑模板）**：不支持 `==`、`>`、`&&`、算术运算；只认真值与假值（`null`、`false`、`""`、`[]`、未传为假；数字 `0` 为真）。所有复杂条件判断由 Java 侧算成布尔或对象传入。
- **核心语法**：
  - `{{var}}`：纯数字/布尔；普通字符串需手动套双引号 `"{{keyword}}"`。
  - `{{#toJson}}var{{/toJson}}`：ES 专属函数，安全输出**数组/对象**（外面不加双引号；对象块内可用 `{{#toJson}}.{{/toJson}}`）。
  - `{{#x}}...{{/x}}`：对布尔/字符串/对象为 `if`；对数组为 `for` 循环（所以不要直接用 `{{#arr}}` 当 `if`！）。
  - `{{^x}}...{{/x}}`：假值分支，用于设默认值 `{{size}}{{^size}}5{{/size}}` 或实现 `if / else`。
  - `{{! 注释 }}`：模板注释。
- **动态逗号 3 大套路**：① 锚点前置法（必选条件在前，可选条件把逗号放开头）；② 对象包裹法（对象包数组，防止循环）；③ 列表末尾 `is_last` 标记。
- **调试铁律**：上线前用 `POST /_render/template` 只渲染不查库，测最小参数集、最大参数集和特殊字符。

#### 【随堂实战题：`ecom_search_v1` 实操与两次排错】

**排错 1：模板闭合标签报错**
- 报错：`"Failed to close 'size' tag @[query-template:56]"`
- 原因：`"size": {{size}}{{^size}}5{{^size}}` 末尾闭合标签写成了 `{{^size}}`，应改为 `{{/size}}`；顺带揪出 `multi_match` 里的 `"field"` 少了 `s`（应为 `"fields"`）。

**排错 2：`{{#toJson}}` 用于普通字符串缺双引号（实测重要发现！）**
- 报错截图原文：
```json
{
  "error": {
    "root_cause": [
      {
        "type": "x_content_parse_exception",
        "reason": "[8:46] Unrecognized token '耳机': was expecting (JSON String, Number, Array, Object or token 'null', 'true' or 'false') ... \"query\": 耳机,"
      }
    ],
    "status": 400
  }
}
```
- 结论：**`{{#toJson}}` 仅对数组/对象自动输出 `[...]` / `{...}`；普通字符串不会自动套外层双引号**，必须手动写双引号 `"query": "{{keyword}}"`！

#### 【我的最终通过版 `ecom_search_v1`】

```json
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
                            {
                                "multi_match": {
                                    "query": "{{keyword}}",
                                    "fields": ["title^3", "brand.text"]
                                }
                            }
                            {{/keyword}}
                            {{^keyword}}
                            {
                                "match_all": {}
                            }
                            {{/keyword}}
                        ],
                        "filter": [
                            {
                                "term": {"status": "1"}
                            }
                            {{#brand_filter}}
                            ,
                            {
                                "terms": {
                                    "brand": {{#toJson}}values{{/toJson}}
                                }
                            }
                            {{/brand_filter}}
                            {{#price_filter}}
                            ,
                            {
                                "range": {
                                    "price": {{#toJson}}price_filter{{/toJson}}
                                }
                            }
                            {{/price_filter}}
                        ]
                    }
                },
                "sort": [
                    {{#sort_by_sales}}
                    {
                        "sales": "desc"
                    }
                    {{/sort_by_sales}}
                    {{^sort_by_sales}}
                    {
                        "_score": "desc"
                    }
                    {{/sort_by_sales}}
                ],
                "from": {{from}}{{^from}}0{{/from}},
                "size": {{size}}{{^size}}5{{/size}}
            }
        """
    }
}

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

// 批阅提醒：执行搜索模板时 URL 务必带上索引/别名（POST /test/_search/template），不要裸写 POST /_search/template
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

### 4.3 延伸问答：集群脚本仓库 `/_scripts` 与 Painless 速记

#### 【提问】
> 1. 创建模板的api `PUT /_script/<模板名>` 这里也没有指定index啊  
> 2. 创建模板的api里有个属性 `lang: "mustache"` 看起来像是指定了模板的语言,是不是意味着这里还支持其他语法  
> 3. 所以说我还需要学一下painless脚本?

#### 【解答要点】
1. **`PUT /_scripts/<id>`（注意复数）是集群级别（Cluster-level）的全局脚本仓库**，存在集群状态里，不绑定具体索引，方便索引升级和跨索引复用。
2. **`lang` 支持的语言**：
   - `painless`（默认）：ES 自研类 Java 安全脚本语言（用于更新、自定义打分、`runtime_mappings`、清洗）。
   - `mustache`：专用于 `_search/template`。
   - `expression`：Lucene 纯数值高速打分表达式。
3. **Painless 10 分钟速记**（有 Java 基础无需专门深啃，原则是能不用脚本就不用）：
   - 改文档（`_update` / `_update_by_query`）：`ctx._source.字段名`
   - 查/排/打分（`script_score`）：`doc['字段名'].value`（走内存 `doc_values`，**别用 `params._source`**，且先判空 `doc['xxx'].size() > 0`）
   - 动态临时字段（`runtime_mappings`）：`doc[...]` + `emit(值)`
   - 聚合二次计算（`bucket_script`）：`params.子聚合名`
   - 传参一律走 `params.xxx`，防止反复编译触发限流。

---

# 第五阶段：期末综合大测试（极客书城 100 分）与后续排查

### 【提问】
> 暂时先不看painless了,需要消化一下已经学习的内容,来个期末大测试吧,涵盖所有已经学习内容,结合实践,你出一套题吧

### 【期末试卷（100 分）】

#### 公共测试数据（6 条图书数据）
```json
POST /book_v1/_bulk
{ "index": { "_id": "1" } }
{ "book_id": 2001, "title": "Elasticsearch 权威实战指南", "author": "张伟", "category": "搜索", "price": 99.00, "sales": 5000, "status": "1", "publish_time": "2026-01-15", "skus": [{"format":"纸质版","sku_price":99.00,"stock":30},{"format":"电子版","sku_price":45.00,"stock":0}], "book_vec": [0.95, 0.85, 0.10, 0.05] }
{ "index": { "_id": "2" } }
{ "book_id": 2002, "title": "ES 分布式搜索引擎源码深度解析", "author": "李明", "category": "搜索", "price": 128.00, "sales": 3200, "status": "1", "publish_time": "2026-02-10 09:00:00", "skus": [{"format":"精装版","sku_price":128.00,"stock":15},{"format":"电子版","sku_price":49.00,"stock":100}], "book_vec": [0.92, 0.88, 0.12, 0.08] }
{ "index": { "_id": "3" } }
{ "book_id": 2003, "title": "Lucene 倒排索引与底层原理精讲", "author": "王强", "category": "搜索", "price": 89.50, "sales": 5000, "status": "1", "publish_time": "2026-02-25", "skus": [{"format":"纸质版","sku_price":89.50,"stock":20},{"format":"电子版","sku_price":39.90,"stock":50}], "book_vec": [0.93, 0.84, 0.15, 0.04] }
{ "index": { "_id": "4" } }
{ "book_id": 2004, "title": "ES 入门到放弃（已绝版）", "author": "赵六", "category": "搜索", "price": 39.00, "sales": 9999, "status": "0", "publish_time": "2025-11-01", "skus": [{"format":"纸质版","sku_price":39.00,"stock":0}], "book_vec": [0.90, 0.80, 0.10, 0.10] }
{ "index": { "_id": "5" } }
{ "book_id": 2005, "title": "Java 高并发架构与微服务实战", "author": "周杰", "category": "Java", "price": 118.00, "sales": 7600, "status": "1", "publish_time": "2026-03-08", "skus": [{"format":"纸质版","sku_price":118.00,"stock":40},{"format":"电子版","sku_price":58.00,"stock":80}], "book_vec": [0.15, 0.10, 0.95, 0.85] }
{ "index": { "_id": "6" } }
{ "book_id": 2006, "title": "大模型 RAG 与向量检索工程实践", "author": "Alex", "category": "AI", "price": 139.00, "sales": 4300, "status": "1", "publish_time": "2026-04-01 12:00:00", "skus": [{"format":"精装版","sku_price":139.00,"stock":12},{"format":"电子版","sku_price":48.00,"stock":60}], "book_vec": [0.82, 0.78, 0.25, 0.90] }
```

#### 试卷题目（共 10 题）
- **题 1（15 分）**：创建 `book_synonyms_set`（`"Elasticsearch, ES, 搜索引擎"`、`"Alex, 亚历克斯"`）→ 建 `book_v1`（1 分片 0 副本、`dynamic: strict`、自定义 `book_ik_search`、`book_id` `long`、`title` + `keyword`、`author` + `text`、`category`/`status`、`price` `scaled_float(100)`、`sales`、`publish_time`、`skus` `nested`、`book_vec` 4 维 `hnsw` 余弦）→ 灌数据并绑定别名 `book`。
- **题 2（5 分）**：用 `_analyze` 验证 `"亚历克斯的ES指南"` 在 `book` 索引自定义分析器 `book_ik_search` 下的分词与同义词展开。
- **题 3（10 分）**：搜索 `"亚历克斯 实战"`，`title^3` + `author.text`，在售且排除 `"Java"` 分类，高亮 `title`，结果隐藏 `book_vec`。
- **题 4（10 分）**：搜在售标题 `"ES 实战"`，保留 BM25 并结合 `sales` 用 `function_score + field_value_factor + log1p` 平滑加权（设置 `factor`/`missing`/`boost_mode`）。
- **题 5（10 分）**：① 查拥有“电子版 且 价格 < 50 且 库存 > 0”SKU 的在售图书并用 `inner_hits` 返回命中 SKU；② `size: 0` 统计在售图书各 `skus.format` 总库存。
- **题 6（10 分）**：在售图书多维筛选（勾选分类 `"搜索"` + 价格 `80~130`），1 次请求返回列表、受价格限制的分类聚合、受分类限制的价格 3 档聚合（`0~80`/`80~120`/`120以上`）、`global` 全站均价对比。
- **题 7（10 分）**：`PIT` + `search_after` 翻页（在售按 `sales` 降序每页 2 条，翻第 1、2 页并释放 `PIT`，注意 `_id=1` 与 `_id=3` 均为 5000 需加兜底排序）。
- **题 8（10 分）**：混合召回（`query` 搜 `title: "ES"` + `knn` 向量 `[0.93, 0.85, 0.12, 0.06]` `k: 3` + `boost`），严格只召回在售图书（避免 `_id=4` 混入）。
- **题 9（5 分）**：ES SQL（`POST /_sql?format=txt`）查在售、标题全文匹配 `"ES"`、价格 `80~130`，返回 `title, author, price, sales`，按销量降序前 3 条。
- **题 10（15 分）**：① 乐观锁局部更新 `_id=1` 的 `sales` 为 5001（3 分）；② 零停机改 `book_id` 为 `keyword`（`book_v2` → 异步 `_reindex` → 原子切别名 → `_cat` 验收，5 分）；③ Mustache 模板 `book_search_v1` + `_render/template` + `POST /book/_search/template`（7 分）。

---

### 【我的期末答卷全文（`answer3.md`）】

````markdown
// ==================== 期末测试 ============================
# 公共测试数据（6 条图书数据，第 1 题建完索引后直接灌入）
/**
POST /book_v1/_bulk
{ "index": { "_id": "1" } }
{ "book_id": 2001, "title": "Elasticsearch 权威实战指南", "author": "张伟", "category": "搜索", "price": 99.00, "sales": 5000, "status": "1", "publish_time": "2026-01-15", "skus": [{"format":"纸质版","sku_price":99.00,"stock":30},{"format":"电子版","sku_price":45.00,"stock":0}], "book_vec": [0.95, 0.85, 0.10, 0.05] }
{ "index": { "_id": "2" } }
{ "book_id": 2002, "title": "ES 分布式搜索引擎源码深度解析", "author": "李明", "category": "搜索", "price": 128.00, "sales": 3200, "status": "1", "publish_time": "2026-02-10 09:00:00", "skus": [{"format":"精装版","sku_price":128.00,"stock":15},{"format":"电子版","sku_price":49.00,"stock":100}], "book_vec": [0.92, 0.88, 0.12, 0.08] }
{ "index": { "_id": "3" } }
{ "book_id": 2003, "title": "Lucene 倒排索引与底层原理精讲", "author": "王强", "category": "搜索", "price": 89.50, "sales": 5000, "status": "1", "publish_time": "2026-02-25", "skus": [{"format":"纸质版","sku_price":89.50,"stock":20},{"format":"电子版","sku_price":39.90,"stock":50}], "book_vec": [0.93, 0.84, 0.15, 0.04] }
{ "index": { "_id": "4" } }
{ "book_id": 2004, "title": "ES 入门到放弃（已绝版）", "author": "赵六", "category": "搜索", "price": 39.00, "sales": 9999, "status": "0", "publish_time": "2025-11-01", "skus": [{"format":"纸质版","sku_price":39.00,"stock":0}], "book_vec": [0.90, 0.80, 0.10, 0.10] }
{ "index": { "_id": "5" } }
{ "book_id": 2005, "title": "Java 高并发架构与微服务实战", "author": "周杰", "category": "Java", "price": 118.00, "sales": 7600, "status": "1", "publish_time": "2026-03-08", "skus": [{"format":"纸质版","sku_price":118.00,"stock":40},{"format":"电子版","sku_price":58.00,"stock":80}], "book_vec": [0.15, 0.10, 0.95, 0.85] }
{ "index": { "_id": "6" } }
{ "book_id": 2006, "title": "大模型 RAG 与向量检索工程实践", "author": "Alex", "category": "AI", "price": 139.00, "sales": 4300, "status": "1", "publish_time": "2026-04-01 12:00:00", "skus": [{"format":"精装版","sku_price":139.00,"stock":12},{"format":"电子版","sku_price":48.00,"stock":60}], "book_vec": [0.82, 0.78, 0.25, 0.90] }
*/

# 题 1：全套初始化（15 分）
PUT /_synonyms/book_synonyms_set
{
    "synonyms_set": [
        {
            "id": "bss-01",
            "synonyms": "Elasticsearch, ES, 搜索引擎"
        },
        {
            "id": "bss-02",
            "synonyms": "Alex, 亚历克斯"
        }
    ]
}

PUT /book_v1
{
    "settings": {
        "number_of_replicas": 0,
        "number_of_shards": 1,
        "analysis": {
            "filter": {
                "book_synonyms_graph": {
                    "type": "synonym_graph",
                    "updateable": true,
                    "synonyms_set": "book_synonyms_set"
                }
            },
            "analyzer": {
                "book_ik_search": {
                    "type": "custom",
                    "tokenizer": "ik_smart",
                    "filter": ["lowercase", "book_synonyms_graph"]
                }
            }
        }
    },
    "mappings": {
        "dynamic": "strict",
        "properties": {
            "book_id": {"type": "long"},
            "title": {
                "type": "text",
                "analyzer": "ik_max_word",
                "search_analyzer": "book_ik_search",
                "fields": {
                    "keyword": {"type": "keyword", "ignore_above": 256}
                }
            },
            "author": {
                "type": "keyword",
                "ignore_above": 128,
                "fields": {
                    "text": {
                        "type": "text",
                        "analyzer": "ik_max_word",
                        "search_analyzer": "book_ik_search"
                    }
                }
            },
            "category": {"type": "keyword"},
            "status": {"type": "keyword"},
            "price": {"type": "scaled_float", "scaling_factor": 100},
            "sales": {"type": "integer"},
            "publish_time": {"type": "date", "format": "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"},
            "skus": {
                "type": "nested",
                "properties": {
                    "format": {"type": "keyword"},
                    "sku_price": {"type": "scaled_float", "scaling_factor": 100},
                    "stock": {"type": "integer"}
                }
            },
            "book_vec": {
                "type": "dense_vector",
                "dims": 4,
                "index": true,
                "similarity": "cosine",
                "index_options": {"type": "hnsw"}
            }
        }
    }
}

POST /_aliases
{
    "actions": [
        {
            "add": {
                "index": "book_v1",
                "alias": "book"
            }
        }
    ]
}

POST /book/_bulk
{ "index": { "_id": "1" } }
{ "book_id": 2001, "title": "Elasticsearch 权威实战指南", "author": "张伟", "category": "搜索", "price": 99.00, "sales": 5000, "status": "1", "publish_time": "2026-01-15", "skus": [{"format":"纸质版","sku_price":99.00,"stock":30},{"format":"电子版","sku_price":45.00,"stock":0}], "book_vec": [0.95, 0.85, 0.10, 0.05] }
{ "index": { "_id": "2" } }
{ "book_id": 2002, "title": "ES 分布式搜索引擎源码深度解析", "author": "李明", "category": "搜索", "price": 128.00, "sales": 3200, "status": "1", "publish_time": "2026-02-10 09:00:00", "skus": [{"format":"精装版","sku_price":128.00,"stock":15},{"format":"电子版","sku_price":49.00,"stock":100}], "book_vec": [0.92, 0.88, 0.12, 0.08] }
{ "index": { "_id": "3" } }
{ "book_id": 2003, "title": "Lucene 倒排索引与底层原理精讲", "author": "王强", "category": "搜索", "price": 89.50, "sales": 5000, "status": "1", "publish_time": "2026-02-25", "skus": [{"format":"纸质版","sku_price":89.50,"stock":20},{"format":"电子版","sku_price":39.90,"stock":50}], "book_vec": [0.93, 0.84, 0.15, 0.04] }
{ "index": { "_id": "4" } }
{ "book_id": 2004, "title": "ES 入门到放弃（已绝版）", "author": "赵六", "category": "搜索", "price": 39.00, "sales": 9999, "status": "0", "publish_time": "2025-11-01", "skus": [{"format":"纸质版","sku_price":39.00,"stock":0}], "book_vec": [0.90, 0.80, 0.10, 0.10] }
{ "index": { "_id": "5" } }
{ "book_id": 2005, "title": "Java 高并发架构与微服务实战", "author": "周杰", "category": "Java", "price": 118.00, "sales": 7600, "status": "1", "publish_time": "2026-03-08", "skus": [{"format":"纸质版","sku_price":118.00,"stock":40},{"format":"电子版","sku_price":58.00,"stock":80}], "book_vec": [0.15, 0.10, 0.95, 0.85] }
{ "index": { "_id": "6" } }
{ "book_id": 2006, "title": "大模型 RAG 与向量检索工程实践", "author": "Alex", "category": "AI", "price": 139.00, "sales": 4300, "status": "1", "publish_time": "2026-04-01 12:00:00", "skus": [{"format":"精装版","sku_price":139.00,"stock":12},{"format":"电子版","sku_price":48.00,"stock":60}], "book_vec": [0.82, 0.78, 0.25, 0.90] }

# 题 2：验证索引级分词器（5 分）
POST /book/_analyze
{
    "analyzer": "book_ik_search",
    "text": "亚历克斯的ES指南"
}

# 题 3：多字段加权 + 过滤 + 高亮 + 字段裁剪（10 分）
POST /book/_search
{
    "_source": {"excludes": "book_vec"},
    "query": {
        "bool": {
            "must": [
                {
                    "multi_match": {
                        "query": "亚历克斯 实战",
                        "fields": ["title^3", "author.text"]
                    }
                }
            ],
            "filter": [
                {"term": {"status": "1"}}
            ],
            "must_not": [
                {"term": {"category": "Java"}}
            ]
        }
    },
    "highlight": {
        "fields": {"title": {}}
    }
}

# 题 4：文本相关度 + 销量对数加权（10 分）
POST /book/_search
{
    "query": {
        "function_score": {
            "query": {
                "bool": {
                    "must": [
                        {"match": {"title": "ES 实战"}}
                    ]
                }
            },
            "functions": [
                {
                    "field_value_factor": {
                        "field": "sales",
                        "factor": 0.2,
                        "modifier": "log1p"
                    }
                }
            ],
            "boost_mode": "multiply"
        }
    }
}

# 题 5：嵌套 SKU 查询 + inner_hits + 嵌套聚合（10 分）
POST /book/_search
{
    "query": {
        "nested": {
            "path": "skus",
            "query": {
                "bool": {
                    "filter": [
                        {"term": {"skus.format": "电子版"}},
                        {
                            "range": {
                                "skus.sku_price": {"lt": 50}
                            }
                        },
                        {
                            "range": {
                                "skus.stock": {"gt": 0}
                            }
                        }
                    ]
                }
            },
            "inner_hits": {}
        }
    }
}

POST /book/_search
{
    "size": 0,
    "aggs": {
        "on_sale_aggs": {
            "filter": {"term": {"status": "1"}},
            "aggs": {
                "skus_aggs": {
                    "nested": {
                        "path": "skus"
                    },
                    "aggs": {
                        "by_skus_format": {
                            "terms": {
                                "field": "skus.format"
                            },
                            "aggs": {
                                "total_sum": {
                                    "sum": {
                                        "field": "skus.stock"
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

# 题 6：电商多维筛选联动 + 全站对比（10 分）
POST /book/_search
{
    "query": {
        "bool": {
            "filter": [
                {"term": {"status": "1"}}
            ]
        }
    },
    "post_filter": {
        "bool": {
            "filter": [
                {"term": {"category": "搜索"}},
                {"range": {"price": {"gte": 80, "lte": 130}}}
            ]
        }
    },
    "aggs": {
        // 这里只显示了有多少种category, 但是没有category名字, 想显示具体这4种category名称应该怎么做?
        "category_aggs": {
            "filter": {
                "range": {
                    "price": {
                        "gte": 80,
                        "lte": 130
                    }
                }
            }
        },
        "price_aggs": {
            "filter": {
                "term": {"category": "搜索"}
            },
            "aggs": {
                "price_range_aggs": {
                    "range": {
                        "field": "price",
                        "ranges": [
                            {"key": "0~80", "from": 0, "to": 80},
                            {"key": "80~120", "from": 80, "to": 120},
                            {"key": "120以上", "from": 120}
                        ]
                    }
                }
            }
        },
        "all_site": {
            "global": {},
            "aggs": {
                "all_price_avg": {
                    "avg": {
                        "field": "price"
                    }
                }
            }
        }
    }
}

# 题 7：深分页实战（PIT + search_after）（10 分）
POST /book/_pit?keep_alive=3m

POST /_search
{
    "pit": {
        "id": "5aLBBAEHYm9va192MRZlcnZiNmFPbFE3Q2M2cVh5ckljRFZRAAEWcUlWUHByQUxSdWl0T3kwRkFrbzV0UQABAAAAAAAA6CcWUW9UbmFzcktSMVdzSWlaUmgzUzVBQQABFmVydmI2YU9sUTdDYzZxWHlySWNEVlEAAA==",
        "keep_alive": "3m"
    },
    "query": {
        "term": {"status": "1"}
    },
    "sort": [
        {"sales": {"order": "desc"}},
        {"book_id": {"order": "asc"}}
    ],
    "from": 0,
    "size": 2
}

POST /_search
{
    "pit": {
        "id": "5aLBBAEHYm9va192MRZlcnZiNmFPbFE3Q2M2cVh5ckljRFZRAAEWcUlWUHByQUxSdWl0T3kwRkFrbzV0UQABAAAAAAAA6CcWUW9UbmFzcktSMVdzSWlaUmgzUzVBQQABFmVydmI2YU9sUTdDYzZxWHlySWNEVlEAAA==",
        "keep_alive": "3m"
    },
    "query": {
        "term": {"status": "1"}
    },
    "sort": [
        {"sales": {"order": "desc"}},
        {"book_id": {"order": "asc"}}
    ],
    "search_after": [5000, 2001],
    "size": 2
}

// 使用模板传参翻页
PUT /_scripts/book_scoll_page_v1
{
    "script": {
        "lang": "mustache",
        "source": """
            {
                "pit": {
                    "id": "{{pit_id}}",
                    "keep_alive": "3m"
                },
                "query": {
                    "term": {"status": "1"}
                },
                "sort": [
                    {"sales": {"order": "desc"}},
                    {"book_id": {"order": "asc"}}
                ],
                {{#search_after}}
                "search_after": {{#toJson}}values{{/toJson}},
                {{/search_after}}
                {{^search_after}}
                "from": 0,
                {{/search_after}}
                "size": 2
            }
        """
    }
}

POST /_render/template
{
    "id": "book_scoll_page_v1",
    "params": {
        "pit_id": "5aLBBAEHYm9va192MRZlcnZiNmFPbFE3Q2M2cVh5ckljRFZRAAEWcUlWUHByQUxSdWl0T3kwRkFrbzV0UQABAAAAAAAA6CcWUW9UbmFzcktSMVdzSWlaUmgzUzVBQQABFmVydmI2YU9sUTdDYzZxWHlySWNEVlEAAA==",
        "search_after": null
    }
}

POST /_search/template
{
    "id": "book_scoll_page_v1",
    "params": {
        "pit_id": "5aLBBAEHYm9va192MRZlcnZiNmFPbFE3Q2M2cVh5ckljRFZRAAEWcUlWUHByQUxSdWl0T3kwRkFrbzV0UQABAAAAAAAA6CcWUW9UbmFzcktSMVdzSWlaUmgzUzVBQQABFmVydmI2YU9sUTdDYzZxWHlySWNEVlEAAA==",
        "search_after": {
            "values": [5000, 2001]
        }
    }
}

DELETE /_pit
{
    "id": "5aLBBAEHYm9va192MRZlcnZiNmFPbFE3Q2M2cVh5ckljRFZRAAEWcUlWUHByQUxSdWl0T3kwRkFrbzV0UQABAAAAAAAA52AWUW9UbmFzcktSMVdzSWlaUmgzUzVBQQABFmVydmI2YU9sUTdDYzZxWHlySWNEVlEAAA=="
}

# 题 8：BM25 + kNN 混合召回（10 分）
POST /book/_search
{
    "query": {
        "bool": {
            "must": [
                {
                    "match": {"title": {"query": "ES", "boost": 1}}
                }
            ],
            "filter": [
                {"term": {"status": "1"}}
            ]
        }
        
    },
    "knn": {
        "field": "title_vec",
        "query_vector": [0.93, 0.85, 0.12, 0.06],
        "k": 3,
        "boost": 60
    }
}

# 题 9：ES SQL 查询（5 分）
POST /_sql?format=txt
{
    "query": """
    SELECT title, author, price, sales FROM book WHERE MATCH(title, 'ES') AND price >= 80 AND price <= 130 ORDER BY sales DESC LIMIT 3
    """
}

POST /_query?format=txt
{
    "query": """
        FROM book
        | KEEP title, author, price, sales
        | WHERE MATCH(title, ?) AND price >= ? AND price <= ?
        | SORT sales DESC
        | LIMIT ?
    """,
    "params": ["ES", 80, 130, 3]
}

# 题 10：乐观锁 + 零停机迁移 + Mustache 搜索模板（15 分）
GET /book/_search

POST /book/_update/1?if_seq_no=0&if_primary_term=1
{
    "doc": {
        "sales": 5001
    }
}

PUT /book_v2
{
    "settings": {
        "number_of_replicas": 0,
        "number_of_shards": 1,
        "analysis": {
            "filter": {
                "book_synonyms_graph": {
                    "type": "synonym_graph",
                    "updateable": true,
                    "synonyms_set": "book_synonyms_set"
                }
            },
            "analyzer": {
                "book_ik_search": {
                    "type": "custom",
                    "tokenizer": "ik_smart",
                    "filter": ["lowercase", "book_synonyms_graph"]
                }
            }
        }
    },
    "mappings": {
        "dynamic": "strict",
        "properties": {
            "book_id": {"type": "keyword"},
            "title": {
                "type": "text",
                "analyzer": "ik_max_word",
                "search_analyzer": "book_ik_search",
                "fields": {
                    "keyword": {"type": "keyword", "ignore_above": 256}
                }
            },
            "author": {
                "type": "keyword",
                "ignore_above": 128,
                "fields": {
                    "text": {
                        "type": "text",
                        "analyzer": "ik_max_word",
                        "search_analyzer": "book_ik_search"
                    }
                }
            },
            "category": {"type": "keyword"},
            "status": {"type": "keyword"},
            "price": {"type": "scaled_float", "scaling_factor": 100},
            "sales": {"type": "integer"},
            "publish_time": {"type": "date", "format": "yyyy-MM-dd HH:mm:ss||yyyy-MM-dd||epoch_millis"},
            "skus": {
                "type": "nested",
                "properties": {
                    "format": {"type": "keyword"},
                    "sku_price": {"type": "scaled_float", "scaling_factor": 100},
                    "stock": {"type": "integer"}
                }
            },
            "book_vec": {
                "type": "dense_vector",
                "dims": 4,
                "index": true,
                "similarity": "cosine",
                "index_options": {"type": "hnsw"}
            }
        }
    }
}

POST /_reindex?wait_for_completion=false
{
    "conflicts": "proceed",
    "source": {"index": "book_v1"},
    "dest": {"index": "book_v2"}
}

GET /_tasks/qIVPprALRuitOy0FAko5tQ:1246937
GET /_tasks?detailed=true&actions=*reindex

POST /_aliases
{
    "actions": [
        {
            "remove": {"alias": "book", "index": "book_v1"}
        },
        {
            "add": {"index": "book_v2", "alias": "book"}
        }
    ]
}

GET /_cat/aliases/book
GET /_cat/indices/book*?v&h=index.docs.count,store.size

PUT /_scripts/book_search_v1
{
    "script": {
        "lang": "mustache",
        "source": """
            {
                "query": {
                    "bool": {
                        "must": [
                            {{#keyword}}
                            {
                                "multi_match": {
                                    "query": "{{keyword}}",
                                    "fields": ["title^3", "author.text"]
                                }
                            }
                            {{/keyword}}
                            {{^keyword}}
                            {
                                "match_all": {}
                            }
                            {{/keyword}}
                        ],
                        "filter": [
                            {"term": {"status": "1"}}
                            {{#cat_filter}}
                            ,
                            {
                                "terms": {
                                    "category": {{#toJson}}values{{/toJson}}
                                }
                            }
                            {{/cat_filter}}
                            {{#price_filter}}
                            ,
                            {
                                "range": {
                                    "price": {{#toJson}}values{{/toJson}}
                                }
                            }
                            {{/price_filter}}
                        ]
                    }
                },
                "sort": [
                    {{#sort_by_sales}}
                    {"sales": "desc"}
                    {{/sort_by_sales}}
                    {{#sort_by_sales}}
                    {"_score": "desc"}
                    {{/sort_by_sales}}
                ],
                "from": {{from}}{{^from}}0{{/from}},
                "size": {{size}}{{^size}}5{{/size}}
            }
        """
    }
}

POST /_render/template
{
    "id": "book_search_v1",
    "params": {
        "keyword": "",
        "cat_filter": {
            "values": ["搜索", "Java"]
        },
        "price_filter": {
            "values": {"gte": 50, "lte": 100}
        },
        "sort_by_sales": true
    }
}

POST /book/_search/template
{
    "id": "book_search_v1",
    "params": {
        "keyword": "",
        "cat_filter": {
            "values": ["搜索", "Java"]
        },
        "price_filter": {
            "values": {"gte": 50, "lte": 100}
        },
        "sort_by_sales": true
    }
}
````

---

### 【期末批阅报告：86 / 100 分（优秀！）】

| 题号 | 得分 | 点评 |
|---|---:|---|
| 题 1：全套初始化 | **15 / 15** | 满分！每个字段、`dynamic: strict`、4 维 `hnsw`、`nested`、别名全零失误 |
| 题 2：索引级 `_analyze` | **5 / 5** | 满分！记住了带索引 `/book/_analyze` 测 `book_ik_search` |
| 题 3：多字段加权 + 高亮 | **10 / 10** | 满分！`fields` 拼写、`status`、`must_not`、`_source`、高亮全对 |
| 题 4：`function_score` | **8 / 10** | 写法完全正确！漏了 `status = "1"`（-1.5）和 `missing`（-0.5） |
| 题 5：`nested` 查询 & 聚合 | **9 / 10** | 核心全对！第 1 条外层漏了 `status = "1"`（-1） |
| 题 6：多维筛选 + `global` | **8 / 10** | 思路对，`category_aggs` 漏了子 `terms` 聚合（-2） |
| 题 7：`PIT` + `search_after` | **10 / 10** | 满分 + 亮眼加分项！自己写了 PIT 翻页 Mustache 模板 |
| 题 8：混合检索 | **5 / 10** | `knn.field` 写成了 `title_vec`（-2），且 `knn` 里漏了 `status = "1"`（-3） |
| 题 9：ES SQL | **4 / 5** | `MATCH` 和显式列全对，漏了 `status = '1'`（-1）；提醒 ES\|QL 先 `WHERE` 后 `KEEP` |
| 题 10：运维 + Mustache | **12 / 15** | 乐观锁满分；`_cat` 符号笔误 `index.docs.count`（-0.5）；模板 `sort_by_sales` 第二个写成了 `#` 而非 `^`（-2） |

- **解答题 6 注释提问**：`category_aggs` 只写了 `filter` 所以只返回满足价格的文档总数 `doc_count: 4`，在其内补一层子 `aggs: { by_category: { terms: { field: "category" } } }` 即可拿到每个分类名称与计数。

---

### 【期末后实操排错与深挖问答】

#### 1. `knn` 报错排查与 `_reindex` 经典大坑
- **报错截图**：`"[knn] queries are only supported on [dense_vector] fields"`（`index: "book_v2"`）
- **追问**：*为什么我 reindex 之后，`book_vec` 的 type 会从 `dense_vector` 变成 `float`？*
- **核心结论**：**`_reindex` 只复制文档数据（`_source`），绝不会复制源索引的 `settings` 和 `mappings`！** 当目标索引 `book_v3` 未先手动 `PUT` 创建就直接跑 `_reindex` 时，ES 会自动新建一个全默认动态映射的空壳索引，把浮点数数组映射为 `float`（同时丢失 `nested`、分词器、同义词等所有自定义配置）。
- **铁律**：先 `DELETE` 错建索引 → 再 `PUT` 手动建好新索引（确认 `acknowledged: true`）→ 再 `POST /_reindex` → 用 `GET /book_v3/_mapping/field/book_vec` 验收 → 再切别名。

#### 2. 题 4 `function_score` 加权参数精讲
- **追问**：*能再讲讲题 4 吗，关于加权的参数*
- **两步公式**：
  1. 函数分：$\text{func\_score} = \text{modifier}(\text{factor} \times \text{sales})$，其中 `log1p` 为 $\log_{10}(1 + \text{factor} \times \text{sales})$；
  2. 最终分：按 `boost_mode` 与 BM25 分合并（`multiply` 相乘 / `sum` 相加 / `replace` 替换）。
- **关键参数**：
  - `modifier`：`log1p` 压平销量百倍差距到 ~3 倍；若存在 0 销量且用 `multiply`，优先 **`log2p`** 防 $\log_{10}(1)=0$ 把分数清零。
  - `factor`：缩放敏感度（如 `0.2` 使 `sales=50→1.04`、`sales=5000→3.00`，保证“相关度为主、销量为辅”）。
  - `missing`：缺省字段兜底值。
  - `score_mode`：多条 `functions` 间的合并方式。
  - `max_boost`：加权封顶保护，防刷单霸榜。
  - **`?explain=true`**：打印 BM25 原分、函数分和最终得分的完整计算明细。

#### 3. 后续 ES 学习全景图
- **追问**：*es这一块，我还有什么没学到的*
- **三梯队路线**：
  1. **第一梯队（高频业务补全）**：搜索补全与拼音（`search_as_you_type` / `completion` / `analysis-pinyin`）、进阶聚合（`cardinality` / `top_hits` / `composite` / `bucket_script`）、时间衰减（`gauss`/`exp`）与地理搜索（`geo_point`）、Ingest Pipeline、`join` vs `nested` vs 宽表选型。
  2. **第二梯队（底层核心原理，面试必问）**：倒排索引 + FST + Doc Values；NRT 写入链路（Memory Buffer → `refresh` → Translog → `flush` → Segment Merge）；分片路由公式 `hash(_routing) % primary_shards`、Query-Then-Fetch、Master 选主与脑裂防护。
  3. **第三梯队（生产架构、同步与调优）**：MySQL → ES 同步（双写 / MQ / Canal + Kafka Binlog + 对账）；分片规划（10~50GB/片）、Slow Log & Profile API、防 OOM 雷区；Index Template + Data Stream + ILM 冷热分离；Spring Boot + `elasticsearch-java` 工程落地。
