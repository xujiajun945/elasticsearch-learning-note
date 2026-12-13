package com.eslab.sync.model;

/**
 * RocketMQ 5.x 同步消息体
 */
public record SyncMessage(
        Long eventId,
        Long productId,
        String opType,
        Long bizVersion
) {}
