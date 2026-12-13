package com.eslab.sync.service;

import com.eslab.sync.config.AppProperties;
import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.model.ProductEsDoc;
import com.eslab.sync.model.SyncMessage;
import com.eslab.sync.repository.ProductRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.rocketmq.client.apis.ClientConfiguration;
import org.apache.rocketmq.client.apis.ClientException;
import org.apache.rocketmq.client.apis.ClientServiceProvider;
import org.apache.rocketmq.client.apis.consumer.ConsumeResult;
import org.apache.rocketmq.client.apis.consumer.FilterExpression;
import org.apache.rocketmq.client.apis.consumer.FilterExpressionType;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.message.Message;
import org.apache.rocketmq.client.apis.message.MessageBuilder;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.apache.rocketmq.client.apis.producer.SendReceipt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.Optional;

/**
 * RocketMQ 5.5.1 gRPC Proxy（8081端口）生产者 & 消费者：
 * 1. Producer：由 OutboxRelayJob 调用，将本地消息表事件投递到 RocketMQ（支持按 productId 顺序消息分组）
 * 2. PushConsumer：消费消息 → 回查 MySQL 最新快照 → 带 VersionType.External 写入 ES + 兜底删 Valkey 缓存
 */
@Service
public class RocketMqSyncTransport {

    private static final Logger log = LoggerFactory.getLogger(RocketMqSyncTransport.class);

    private final AppProperties props;
    private final ObjectMapper objectMapper;
    private final ProductRepository productRepo;
    private final EsSyncService esSyncService;
    private final ValkeyCacheService valkeyCache;

    private Producer producer;
    private PushConsumer pushConsumer;

    public RocketMqSyncTransport(AppProperties props,
                                 ObjectMapper objectMapper,
                                 ProductRepository productRepo,
                                 EsSyncService esSyncService,
                                 ValkeyCacheService valkeyCache) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.productRepo = productRepo;
        this.esSyncService = esSyncService;
        this.valkeyCache = valkeyCache;
    }

    @PostConstruct
    public void start() throws ClientException {
        AppProperties.RocketMq rmq = props.rocketmq();
        if (!rmq.enabled()) {
            log.warn("app.rocketmq.enabled=false，跳过 RocketMQ 5.x 客户端初始化（可先测试直连 ES/Valkey/全量同步）");
            return;
        }

        ClientServiceProvider provider = ClientServiceProvider.loadService();
        ClientConfiguration config = ClientConfiguration.newBuilder()
                .setEndpoints(rmq.endpoints())
                .setRequestTimeout(Duration.ofSeconds(5))
                .build();

        this.producer = provider.newProducerBuilder()
                .setClientConfiguration(config)
                .setTopics(rmq.topic())
                .build();

        FilterExpression filter = new FilterExpression("*", FilterExpressionType.TAG);
        this.pushConsumer = provider.newPushConsumerBuilder()
                .setClientConfiguration(config)
                .setConsumerGroup(rmq.consumerGroup())
                .setSubscriptionExpressions(Collections.singletonMap(rmq.topic(), filter))
                .setMessageListener(messageView -> {
                    byte[] bytes = new byte[messageView.getBody().remaining()];
                    messageView.getBody().get(bytes);
                    String body = new String(bytes, StandardCharsets.UTF_8);
                    return handleSyncMessage(body);
                })
                .build();

        log.info("RocketMQ 5.x Producer & PushConsumer 启动成功 -> endpoints={}, topic={}, group={}, fifo={}",
                rmq.endpoints(), rmq.topic(), rmq.consumerGroup(), rmq.fifoEnabled());
    }

    public SendReceipt send(SyncMessage msg) throws ClientException {
        if (producer == null) {
            throw new IllegalStateException("RocketMQ Producer 未启用（请检查 app.rocketmq.enabled 与 endpoints）");
        }
        AppProperties.RocketMq rmq = props.rocketmq();
        ClientServiceProvider provider = ClientServiceProvider.loadService();
        byte[] payload = objectMapper.writeValueAsBytes(msg);

        MessageBuilder builder = provider.newMessageBuilder()
                .setTopic(rmq.topic())
                .setTag(msg.opType())
                .setKeys("product-" + msg.productId() + "-v" + msg.bizVersion())
                .setBody(payload);

        // 若 Topic 按 FIFO 顺序消息类型创建，设 MessageGroup = productId，确保同一商品严格按序消费
        if (rmq.fifoEnabled()) {
            builder.setMessageGroup("product-" + msg.productId());
        }

        Message message = builder.build();
        SendReceipt receipt = producer.send(message);
        log.info("[RocketMQ发送成功] msgId={}, productId={}, bizVersion={}",
                receipt.getMessageId(), msg.productId(), msg.bizVersion());
        return receipt;
    }

    /**
     * 核心消费逻辑：
     * - 采用“通知 + 回查 MySQL 最新快照”模式（天然聚合短时间内的连续多次修改，且方便多表拼装宽表）
     * - 写入 ES 带 VersionType.External，即便乱序到达也能被 ES 409 拦截，绝不覆盖新版本！
     */
    private ConsumeResult handleSyncMessage(String rawJson) {
        try {
            SyncMessage msg = objectMapper.readValue(rawJson, SyncMessage.class);
            log.info("[RocketMQ收到同步事件] eventId={}, productId={}, opType={}, bizVersion={}",
                    msg.eventId(), msg.productId(), msg.opType(), msg.bizVersion());

            Optional<ProductEntity> entityOpt = productRepo.findById(msg.productId());
            if (entityOpt.isEmpty()) {
                log.warn("MySQL 中商品已不存在，跳过同步: productId={}", msg.productId());
                return ConsumeResult.SUCCESS;
            }

            ProductEsDoc doc = ProductEsDoc.fromEntity(entityOpt.get());
            esSyncService.upsertWithExternalVersion(doc);
            // 异步兜底再删一次 Valkey 详情缓存（类似延时双删，进一步降低并发脏读概率）
            valkeyCache.evictDetailCache(msg.productId());
            return ConsumeResult.SUCCESS;
        } catch (Exception e) {
            log.error("[RocketMQ消费失败，将触发自动重试] body={}", rawJson, e);
            return ConsumeResult.FAILURE;
        }
    }

    @PreDestroy
    public void shutdown() {
        try {
            if (pushConsumer != null) {
                pushConsumer.close();
            }
            if (producer != null) {
                producer.close();
            }
        } catch (Exception e) {
            log.warn("关闭 RocketMQ 客户端异常", e);
        }
    }
}
