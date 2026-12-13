package com.eslab.sync.service;

import com.eslab.sync.config.AppProperties;
import com.eslab.sync.model.OutboxEvent;
import com.eslab.sync.model.SyncMessage;
import com.eslab.sync.repository.OutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 本地消息表中继器（Outbox Relay）：
 * 定时捞取 PENDING 事件发往 RocketMQ 5.5.1，发送成功标 SENT，失败指数退避重试，超限转 DEAD 告警
 */
@Component
public class OutboxRelayJob {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayJob.class);

    private final OutboxRepository outboxRepo;
    private final RocketMqSyncTransport mqTransport;
    private final AppProperties props;

    public OutboxRelayJob(OutboxRepository outboxRepo,
                          RocketMqSyncTransport mqTransport,
                          AppProperties props) {
        this.outboxRepo = outboxRepo;
        this.mqTransport = mqTransport;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:1000}")
    public void relayPendingEvents() {
        if (!props.rocketmq().enabled()) {
            return;
        }
        List<OutboxEvent> events = outboxRepo.fetchDuePendingEvents(props.outbox().batchSize());
        if (events.isEmpty()) {
            return;
        }

        for (OutboxEvent event : events) {
            try {
                SyncMessage msg = new SyncMessage(
                        event.id(),
                        event.aggregateId(),
                        event.opType(),
                        event.bizVersion()
                );
                mqTransport.send(msg);
                outboxRepo.markSent(event.id());
            } catch (Exception e) {
                int nextRetry = event.retryCount() + 1;
                log.error("[Outbox投递失败] eventId={}, productId={}, retry={}/{}",
                        event.id(), event.aggregateId(), nextRetry, props.outbox().maxRetries(), e);
                outboxRepo.markRetryOrDead(event.id(), nextRetry, props.outbox().maxRetries(), e.getMessage());
            }
        }
    }
}
