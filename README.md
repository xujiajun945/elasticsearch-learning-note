# Elasticsearch 9.5.7 实战学习笔记

> Java 后端工程师从零系统掌握现代 **Elasticsearch 9.5.7**（结合 Linux 生产运维、ES|QL、向量检索 BBQ/DiskBBQ、混合检索 RRF、Search Template/Mustache 与官方 Java 客户端实战）。

## 实验环境

- **宿主机**：Windows
- **实验机**：Anolis 8（RHEL 8 兼容系）
- **部署方式**：`tar.gz`（`es` 用户，目录 `/opt/elasticsearch-9.5.7`）
- **核心组件**：Elasticsearch `9.5.7`（Basic 免费版）+ Kibana `9.5.7` + `analysis-ik` `9.5.7` + `analysis-pinyin` `9.5.7` + MySQL `8.4.13` + RocketMQ `5.5.1` + Valkey `9.1.2` + Canal `1.1.8`

---

## 课程总大纲与当前进度（✅ 全程已毕业）

- **第一阶段：初识现代 ES 与实验环境搭建**（[笔记](notes/stage1-basics-and-setup.md)）
  - [x] 第 1 课：Elasticsearch 核心概念、倒排/正排结构与 9.x 时代变化
  - [x] 第 2 课：Anolis 8 本地 ES 9.5.7 & Kibana 环境体检、核心目录、JVM 与安全配置
  - [x] 第 3 课：文档 CRUD、乐观锁、Bulk 批量操作与近实时（NRT）写入原理
- **第二阶段：数据建模、分词与生命周期**（[笔记](notes/stage2-modeling-and-lifecycle.md)）
  - [x] 第 4 课：Mapping 映射设计与常见踩坑（`text`/`keyword`、`nested`、`scaled_float` 等）
  - [x] 第 5 课：Analyzer 分词器原理、IK 中文分词与 `_synonyms` 热更新实战
  - [x] 第 6 课：Alias 别名零停机迁移、`Index Template`、`Data Stream` 与现代生命周期管理（含 `_reindex` 丢 mapping 排坑）
  - [x] **期中复盘与大测验（第 1–6 课）**：成绩 **56.5 / 60（约 94 分）**
- **第三阶段：经典检索与聚合分析**（[笔记](notes/stage3-search-and-aggregations.md)）
  - [x] 第 7 课：Query DSL 核心检索、`nested` + `inner_hits` 与深分页正解（`PIT` + `search_after`）
  - [x] 第 8 课：`multi_match`、`function_score` + `field_value_factor`（`log1p`/`log2p`）调优、`highlight` 高亮与自动补全选型
  - [x] 第 9 课：Aggregations 多维聚合、`post_filter` + `aggs.filter` + `global` 电商筛选联动与架构选型边界
- **第四阶段：ES 9.x 前沿核心**（[笔记](notes/stage4-es9-esql-and-vector.md)）
  - [x] 第 10 课：新一代管道查询语言 **ES|QL**（语法全景速查、`LOOKUP JOIN` 实时关联、`params` 防注入）
  - [x] **阶段综合大测验（第 1–10 课）**：成绩 **94.5 / 100**（[测验复盘](exams/exam-lessons-1-to-10.md)）
  - [x] 第 11 课：向量检索与 **BBQ（Better Binary Quantization）** / DiskBBQ、`similarity` 阈值调优
  - [x] 第 12 课：`semantic_text` 端到端语义搜索与混合检索（BM25 + 向量 + RRF）
- **专题强化：Search Template（Mustache）、Painless 速记与综合大实战**（[专题笔记](notes/special-search-template-and-painless.md)）
  - [x] 两轮实战强化（12 题 + 5 题）：`post_filter` 多维联动、`nested` 聚合、`PIT` 翻页、Painless 批量更新与零停机迁移
  - [x] Search Template（`/_scripts` + Mustache 无逻辑模板 + `_render/template` 调试）与 Painless 10 分钟速记、ES SQL
  - [x] **极客书城期末综合大测试（100 分实操）**：成绩 **86 / 100**（[测验复盘](exams/exam-geek-bookstore-100.md)）
- **第五阶段：Java 客户端实战、分布式架构与运维**（[笔记](notes/stage5-java-client-and-ops.md)）
  - [x] 第 13 课（上）：Java 官方客户端 `co.elastic.clients:elasticsearch-java:9.5.7`（`Rest5Client`、`ObjectsEsqlAdapter` 与代码优雅拆解）
  - [x] 第 13 课（下）：分布式读写路由原理（`hash(_routing) % N`、`Query Then Fetch`）与生产分片容量规划铁律
  - [x] 第 14 课：Snapshot 快照容灾、Red/Yellow 排障、慢查询诊断（Slow Log / `profile` / `hot_threads`）与 Docker 容器化
  - [x] **架构压轴课**：Java 铁三角（MySQL + Valkey/Redis + ES）边界划分、同步治理、动静分离与高可用（Raft 防脑裂 / 冷热分层）
- **第六阶段：生产级铁三角全栈实战（5 节闭环）**（[实战笔记](notes/stage6-production-sync-and-search-lab.md) | [参考工程](projects/mysql-es-sync-lab/README.md)）
  - [x] 实战第 1 节：ES 9.5.7 TLS 证书运维（CA 指纹/静默重签）、Spring Boot 4 + Jackson 3 下划线策略与 `VersionType.External` 409 防乱序
  - [x] 实战第 2 节（方案 A）：MySQL `@Transactional` Outbox + `TxUtils.afterCommit` 删缓存 + 异步直推/定时兜底 + RocketMQ 5.5.1
  - [x] 实战第 3 节：MySQL 键集游标全量 `_bulk` + `_mget`（`VersionMap` 强实时）24h 对账补偿 + `searchTemplate` & Valkey `MGET` 动静分离搜索 + Cache-Aside 防穿透
  - [x] 实战第 4 节（方案 B）：Anolis 8 部署 **Canal 1.1.8** 监听 MySQL 8.4 Binlog 零侵入同步 + 消费端 409 ACK 防死循环重试
  - [x] 实战第 5 节：`analysis-pinyin` 9.5.7（防单字母污染）+ ES 9 动态同义词 `_synonyms` + `mall_product_v1 → v2` 零停机别名切流 + `function_score` 精排调优
- **主线外独立分支与附录**
  - [x] **分支专题**：[Redis / Valkey 分布式锁与看门狗（Watchdog）深度实战](notes/side-quest-distributed-lock-and-watchdog.md)（手写可重入 Hash + Lua + 守护线程池 + Redisson/ZK/etcd 对比）
  - [x] **工程附录**：[实战衍生的跨技术栈工程问答集](notes/appendix-engineering-qa.md)（Linux `/tmp`、macOS hosts、Valkey `--raw`/`MGET`、Jackson 双重序列化、内存 vs 网络 IO 性能直觉）

---

## 仓库目录导航

| 路径 | 说明 |
| :--- | :--- |
| [elasticsearch-9.5.7-course-notes.md](elasticsearch-9.5.7-course-notes.md) | **全量合并版理论手册**（第 1–13 课与专题精华） |
| [projects/mysql-es-sync-lab/](projects/mysql-es-sync-lab/README.md) | **Spring Boot 4 + Java 21 生产级铁三角同步参考工程**（MySQL 8.4 + RocketMQ 5.5 + Valkey 9.1 + ES 9.5.7） |
| [notes/stage1-basics-and-setup.md](notes/stage1-basics-and-setup.md) | 第一阶段结构化笔记（第 1–3 课） |
| [notes/stage2-modeling-and-lifecycle.md](notes/stage2-modeling-and-lifecycle.md) | 第二阶段结构化笔记（第 4–6 课，含 `_reindex` 踩坑铁律） |
| [notes/stage3-search-and-aggregations.md](notes/stage3-search-and-aggregations.md) | 第三阶段结构化笔记（第 7–9 课 + `nested`/`PIT`/`function_score`/`post_filter` 专题强化） |
| [notes/stage4-es9-esql-and-vector.md](notes/stage4-es9-esql-and-vector.md) | 第四阶段结构化笔记（第 10–12 课 + ES|QL 全景速查） |
| [notes/special-search-template-and-painless.md](notes/special-search-template-and-painless.md) | 专题精讲：Search Template（Mustache 模板）、Painless 速记与 ES SQL |
| [notes/stage5-java-client-and-ops.md](notes/stage5-java-client-and-ops.md) | 第五阶段结构化笔记（第 13–14 课 + 铁三角架构压轴课） |
| [notes/stage6-production-sync-and-search-lab.md](notes/stage6-production-sync-and-search-lab.md) | **第六阶段全栈实战笔记**（实战第 1–5 节：Outbox / Canal 1.1.8 / 全量对账 / `VersionMap` / `v1 → v2` 零停机升级与精排） |
| [notes/side-quest-distributed-lock-and-watchdog.md](notes/side-quest-distributed-lock-and-watchdog.md) | **独立分支专题**：Redis / Valkey 分布式锁与看门狗（可重入 Lua 实现 + 四大流派对比） |
| [notes/appendix-engineering-qa.md](notes/appendix-engineering-qa.md) | **主线外工程问答集**：Linux / macOS / Valkey / Jackson 3 / MyBatis / 性能直觉速查 |
| [exams/exam-lessons-1-to-10.md](exams/exam-lessons-1-to-10.md) | 第 1–10 课综合大测验（94.5 / 100）逐题复盘 |
| [exams/exam-geek-bookstore-100.md](exams/exam-geek-bookstore-100.md) | 极客书城期末综合大测试（86 / 100）与 6 大线上实操坑复盘 |
| [transcripts/session-2026-12-07-lessons-9-to-13.md](transcripts/session-2026-12-07-lessons-9-to-13.md) | 远程续课主对话问答流水存档 |
| [transcripts/session-2026-12-12-practice-mustache-and-final-exam.md](transcripts/session-2026-12-12-practice-mustache-and-final-exam.md) | 另一对话完整实录（两轮实战练习、Mustache 模板精讲与极客书城 100 分大测） |
