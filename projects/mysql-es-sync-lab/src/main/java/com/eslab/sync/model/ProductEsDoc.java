package com.eslab.sync.model;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;

/**
 * ES mall_product 文档模型（仅存低频静态搜索字段，与高频实时库存/秒杀价动静分离）
 */
public record ProductEsDoc(
        Long id,
        String title,
        String brand,
        String category,
        BigDecimal price,
        Integer sales,
        String status,
        Long version,
        String update_time
) {
    private static final DateTimeFormatter ES_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    public static ProductEsDoc fromEntity(ProductEntity e) {
        return new ProductEsDoc(
                e.id(),
                e.title(),
                e.brand(),
                e.category(),
                e.price(),
                e.sales(),
                String.valueOf(e.status()),
                e.version(),
                e.updateTime() != null ? e.updateTime().format(ES_TIME_FMT) : null
        );
    }
}
