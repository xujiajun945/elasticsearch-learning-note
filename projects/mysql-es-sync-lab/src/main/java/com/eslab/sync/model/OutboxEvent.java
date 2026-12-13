package com.eslab.sync.model;

import java.time.LocalDateTime;

/**
 * MySQL 本地消息表 t_sync_outbox 实体
 */
public record OutboxEvent(
        Long id,
        Long aggregateId,
        String opType,
        Long bizVersion,
        String status,
        Integer retryCount,
        LocalDateTime nextRetryTime,
        String lastError
) {}
