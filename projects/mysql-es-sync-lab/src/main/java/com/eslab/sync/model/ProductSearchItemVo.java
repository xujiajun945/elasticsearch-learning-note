package com.eslab.sync.model;

import java.math.BigDecimal;

/**
 * 搜索列表返回 VO：ES 静态搜索结果 + Valkey MGET 实时库存与秒杀价（铁三角动静拼装）
 */
public record ProductSearchItemVo(
        Long id,
        String title,
        String brand,
        String category,
        BigDecimal basePrice,
        BigDecimal flashPrice,
        Integer stock,
        Integer sales,
        String status,
        Long version,
        Double esScore
) {}
