package com.eslab.sync.service;

import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.model.ProductEsDoc;
import com.eslab.sync.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 生产级同步双保险服务：
 * 1. fullSync()：键集游标分页（id > lastId）全量 _bulk 初始化 + External 乐观锁防覆盖增量
 * 2. reconcileRecent(hours)：离线对账补偿任务，扫 MySQL 最近 N 小时变更与 ES mget 比对 version，自动补刷差异
 */
@Service
public class FullSyncAndReconcileService {

    private static final Logger log = LoggerFactory.getLogger(FullSyncAndReconcileService.class);
    private static final int BATCH_SIZE = 200;

    private final ProductRepository productRepo;
    private final EsSyncService esSyncService;

    public FullSyncAndReconcileService(ProductRepository productRepo, EsSyncService esSyncService) {
        this.productRepo = productRepo;
        this.esSyncService = esSyncService;
    }

    /**
     * 全量初始化：按主键游标分批读取 MySQL，通过 _bulk + VersionType.External 写入 ES
     * 即使全量同步期间线上持续有增量改价写入，老快照也会被 409 自动跳过，绝不覆盖新数据！
     */
    public FullSyncReport fullSync() throws IOException {
        long lastId = 0L;
        int totalScanned = 0;
        int totalSucceeded = 0;
        int totalSkippedConflict = 0;
        int totalFailed = 0;

        while (true) {
            List<ProductEntity> batch = productRepo.findBatchAfterId(lastId, BATCH_SIZE);
            if (batch.isEmpty()) {
                break;
            }
            totalScanned += batch.size();
            lastId = batch.getLast().id();

            List<ProductEsDoc> docs = batch.stream().map(ProductEsDoc::fromEntity).toList();
            EsSyncService.BulkSyncResult res = esSyncService.bulkUpsertWithExternalVersion(docs);
            totalSucceeded += res.succeeded();
            totalSkippedConflict += res.skippedConflict();
            totalFailed += res.failed();
        }

        FullSyncReport report = new FullSyncReport(totalScanned, totalSucceeded, totalSkippedConflict, totalFailed);
        log.info("[全量同步完成] {}", report);
        return report;
    }

    /**
     * 离线对账与自动补偿：核对最近 N 小时 MySQL 变更数据与 ES 当前 version
     */
    public ReconcileReport reconcileRecent(int hours) throws IOException {
        LocalDateTime since = LocalDateTime.now().minusHours(hours);
        List<ProductEntity> mysqlRows = productRepo.findUpdatedSince(since);
        if (mysqlRows.isEmpty()) {
            return new ReconcileReport(hours, 0, 0, 0, List.of());
        }

        List<Long> ids = mysqlRows.stream().map(ProductEntity::id).toList();
        Map<Long, Long> esVersions = esSyncService.fetchEsVersions(ids);

        List<ProductEsDoc> toRepair = new ArrayList<>();
        List<Long> repairedIds = new ArrayList<>();

        for (ProductEntity row : mysqlRows) {
            Long esVer = esVersions.get(row.id());
            if (esVer == null || esVer < row.version()) {
                log.warn("[对账发现差异] productId={}, mysqlVersion={}, esVersion={} -> 触发补偿补刷",
                        row.id(), row.version(), esVer);
                toRepair.add(ProductEsDoc.fromEntity(row));
                repairedIds.add(row.id());
            }
        }

        int repairedCount = 0;
        if (!toRepair.isEmpty()) {
            EsSyncService.BulkSyncResult res = esSyncService.bulkUpsertWithExternalVersion(toRepair);
            repairedCount = res.succeeded();
        }

        ReconcileReport report = new ReconcileReport(hours, mysqlRows.size(), toRepair.size(), repairedCount, repairedIds);
        log.info("[对账补偿完成] {}", report);
        return report;
    }

    public record FullSyncReport(int scanned, int succeeded, int skippedConflict, int failed) {}

    public record ReconcileReport(int windowHours, int checked, int diffFound, int repaired, List<Long> repairedIds) {}
}
