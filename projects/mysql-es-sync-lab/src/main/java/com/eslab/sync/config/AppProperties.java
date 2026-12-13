package com.eslab.sync.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Es es,
        RocketMq rocketmq,
        Outbox outbox
) {
    public record Es(
            String host,
            String username,
            String password,
            String caCertPath,
            String caFingerprint,
            boolean insecureSkipVerify,
            String productAlias
    ) {}

    public record RocketMq(
            boolean enabled,
            String endpoints,
            String topic,
            String consumerGroup,
            boolean fifoEnabled
    ) {}

    public record Outbox(
            long pollIntervalMs,
            int batchSize,
            int maxRetries
    ) {}
}
