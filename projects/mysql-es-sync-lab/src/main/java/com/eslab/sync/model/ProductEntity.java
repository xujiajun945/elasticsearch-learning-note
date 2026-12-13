package com.eslab.sync.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * MySQL t_product 主表实体（唯一真相源）
 */
public record ProductEntity(
        Long id,
        String title,
        String brand,
        String category,
        BigDecimal price,
        Integer sales,
        Integer status,
        Long version,
        LocalDateTime updateTime
) {}
