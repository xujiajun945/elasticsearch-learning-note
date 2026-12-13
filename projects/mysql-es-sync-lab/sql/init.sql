-- MySQL 8.4 初始化脚本：商品主表 + 本地消息表（Outbox）
CREATE DATABASE IF NOT EXISTS es_sync_lab
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_0900_ai_ci;

USE es_sync_lab;

-- 1. 商品主表（唯一真相源 Source of Truth）
CREATE TABLE IF NOT EXISTS t_product (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    title       VARCHAR(255)   NOT NULL COMMENT '商品标题(低频->同步ES)',
    brand       VARCHAR(64)    NOT NULL COMMENT '品牌(低频->同步ES)',
    category    VARCHAR(64)    NOT NULL COMMENT '类目(低频->同步ES)',
    price       DECIMAL(10, 2) NOT NULL COMMENT '基础价(进ES用于价格区间过滤)',
    sales       INT            NOT NULL DEFAULT 0 COMMENT '累计销量',
    status      TINYINT        NOT NULL DEFAULT 1 COMMENT '1在售 0下架',
    version     BIGINT         NOT NULL DEFAULT 1 COMMENT '逻辑版本号(每次修改+1，给ES external乐观锁防乱序)',
    update_time DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_update_time (update_time)
) ENGINE=InnoDB COMMENT='商品主表';

-- 2. 本地消息表（Outbox 模式：与业务表在同一个本地事务提交，100% 保证消息不丢）
CREATE TABLE IF NOT EXISTS t_sync_outbox (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    aggregate_id    BIGINT      NOT NULL COMMENT '业务主键 product_id',
    op_type         VARCHAR(16) NOT NULL COMMENT 'UPSERT / DELETE',
    biz_version     BIGINT      NOT NULL COMMENT '本次变更对应的商品版本号',
    status          VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENT / DEAD',
    retry_count     INT         NOT NULL DEFAULT 0 COMMENT '已重试次数',
    next_retry_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '下次允许发送时间(指数退避)',
    last_error      VARCHAR(512)         DEFAULT NULL COMMENT '最近一次失败原因',
    create_time     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    KEY idx_status_retry (status, next_retry_time),
    KEY idx_aggregate (aggregate_id)
) ENGINE=InnoDB COMMENT='ES同步本地消息表';

-- 3. 初始商品测试数据（幂等插入）
INSERT IGNORE INTO t_product (id, title, brand, category, price, sales, status, version) VALUES
(1001, '索尼 WH-1000XM5 头戴式主动降噪无线耳机', 'Sony',   '耳机', 2299.00, 3200, 1, 1),
(1002, '苹果 AirPods Pro 2 无线降噪入耳式耳机',   'Apple',  '耳机', 1799.50, 8500, 1, 1),
(1003, '华为 FreeBuds Pro 3 无线蓝牙耳机',        'Huawei', '耳机', 1299.00, 4100, 1, 1),
(1004, '小米入门级有线运动耳麦',                  'Xiaomi', '耳机',   99.90, 9000, 0, 1),
(1005, '罗技 MX Mechanical 无线机械键盘',         'Logi',   '键鼠',  899.00, 1900, 1, 1);
