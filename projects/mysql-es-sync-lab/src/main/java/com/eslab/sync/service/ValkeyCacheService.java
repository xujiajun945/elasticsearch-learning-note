package com.eslab.sync.service;

import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.model.ProductRealtimeVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Valkey 9.1.2 缓存服务：
 * 1. product:detail:{id} -> 商品详情 Cache-Aside 缓存（带随机 TTL 防雪崩）
 * 2. product:rt:{id}     -> 高频实时库存与秒杀价（供 ES 搜索列表 MGET 动静拼装，绝不狂刷 ES！）
 */
@Service
public class ValkeyCacheService {

    private static final Logger log = LoggerFactory.getLogger(ValkeyCacheService.class);
    private static final String DETAIL_KEY_PREFIX = "product:detail:";
    private static final String REALTIME_KEY_PREFIX = "product:rt:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public ValkeyCacheService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<ProductEntity> getDetailCache(Long productId) {
        String raw = redisTemplate.opsForValue().get(DETAIL_KEY_PREFIX + productId);
        if (raw == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(raw, ProductEntity.class));
        } catch (Exception e) {
            log.warn("Valkey 详情缓存反序列化失败，回源 MySQL: productId={}", productId, e);
            return Optional.empty();
        }
    }

    /**
     * 回写详情缓存（基础 5 分钟 + 0~60 秒随机抖动，防缓存雪崩）
     */
    public void putDetailCache(ProductEntity entity) {
        try {
            String json = objectMapper.writeValueAsString(entity);
            long ttlSec = 300 + ThreadLocalRandom.current().nextLong(60);
            redisTemplate.opsForValue().set(DETAIL_KEY_PREFIX + entity.id(), json, Duration.ofSeconds(ttlSec));
        } catch (Exception e) {
            log.warn("Valkey 回写详情缓存失败: productId={}", entity.id(), e);
        }
    }

    /**
     * Cache-Aside 标准写姿势：先更新 MySQL，再删除缓存（绝不直接硬覆盖缓存）
     */
    public void evictDetailCache(Long productId) {
        Boolean deleted = redisTemplate.delete(DETAIL_KEY_PREFIX + productId);
        log.info("[Valkey删缓存] key={}, deleted={}", DETAIL_KEY_PREFIX + productId, deleted);
    }

    /**
     * 写入/更新高频实时库存与活动价（直接落 Valkey，不碰 ES）
     */
    public void setRealtime(Long productId, ProductRealtimeVo realtime) {
        String json = objectMapper.writeValueAsString(realtime);
        redisTemplate.opsForValue().set(REALTIME_KEY_PREFIX + productId, json);
    }

    /**
     * 铁三角核心读技巧：拿 ES 搜出的本页商品 ID，1 次 MGET 批量拼上最新库存和秒杀价！
     */
    public Map<Long, ProductRealtimeVo> batchGetRealtime(List<Long> productIds) {
        Map<Long, ProductRealtimeVo> map = new HashMap<>();
        if (productIds.isEmpty()) {
            return map;
        }
        List<String> keys = productIds.stream().map(id -> REALTIME_KEY_PREFIX + id).toList();
        List<String> values = redisTemplate.opsForValue().multiGet(keys);
        if (values == null) {
            return map;
        }
        for (int i = 0; i < productIds.size(); i++) {
            String raw = values.get(i);
            if (raw != null) {
                try {
                    map.put(productIds.get(i), objectMapper.readValue(raw, ProductRealtimeVo.class));
                } catch (Exception e) {
                    log.warn("解析 Valkey 实时字段失败: productId={}, raw={}", productIds.get(i), raw);
                }
            }
        }
        return map;
    }
}
