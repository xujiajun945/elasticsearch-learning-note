package com.eslab.sync.service;

import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.repository.OutboxRepository;
import com.eslab.sync.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;

/**
 * 商品写服务：演示生产级“本地消息表（Outbox）+ 事务提交后删 Valkey 缓存”标准链路
 */
@Service
public class ProductWriteService {

    private static final Logger log = LoggerFactory.getLogger(ProductWriteService.class);

    private final ProductRepository productRepo;
    private final OutboxRepository outboxRepo;
    private final ValkeyCacheService valkeyCache;

    public ProductWriteService(ProductRepository productRepo,
                               OutboxRepository outboxRepo,
                               ValkeyCacheService valkeyCache) {
        this.productRepo = productRepo;
        this.outboxRepo = outboxRepo;
        this.valkeyCache = valkeyCache;
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductEntity createProduct(String title, String brand, String category,
                                       BigDecimal price, Integer sales, Integer status) {
        Long id = productRepo.insert(title, brand, category, price, sales != null ? sales : 0, status != null ? status : 1);
        // 与业务表写入在同一个 MySQL 本地事务里提交，100% 保证“有数据变更就一定有 Outbox 事件”
        outboxRepo.insertEvent(id, "UPSERT", 1L);
        evictCacheAfterCommit(id);
        return productRepo.findById(id).orElseThrow();
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductEntity updatePrice(Long productId, BigDecimal newPrice) {
        int rows = productRepo.updatePriceAndBumpVersion(productId, newPrice);
        if (rows == 0) {
            throw new IllegalArgumentException("商品不存在: id=" + productId);
        }
        ProductEntity latest = productRepo.findById(productId).orElseThrow();
        outboxRepo.insertEvent(productId, "UPSERT", latest.version());
        // 关键细节：必须在事务真正 commit 之后再删 Valkey，防止事务未提交时并发读把老值又写回缓存！
        evictCacheAfterCommit(productId);
        log.info("[MySQL改价+落Outbox] productId={}, newPrice={}, newVersion={}",
                productId, newPrice, latest.version());
        return latest;
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductEntity updateStatus(Long productId, Integer newStatus) {
        int rows = productRepo.updateStatusAndBumpVersion(productId, newStatus);
        if (rows == 0) {
            throw new IllegalArgumentException("商品不存在: id=" + productId);
        }
        ProductEntity latest = productRepo.findById(productId).orElseThrow();
        outboxRepo.insertEvent(productId, "UPSERT", latest.version());
        evictCacheAfterCommit(productId);
        return latest;
    }

    private void evictCacheAfterCommit(Long productId) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    valkeyCache.evictDetailCache(productId);
                }
            });
        } else {
            valkeyCache.evictDetailCache(productId);
        }
    }
}
