package com.eslab.sync.model;

import java.math.BigDecimal;

/**
 * Valkey 9.1 实时动态字段（product:rt:{id}），高频变动绝不狂刷 ES
 */
public record ProductRealtimeVo(
        Integer stock,
        BigDecimal flashPrice
) {}
