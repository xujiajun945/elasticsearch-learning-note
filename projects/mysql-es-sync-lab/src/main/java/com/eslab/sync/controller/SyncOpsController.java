package com.eslab.sync.controller;

import com.eslab.sync.repository.OutboxRepository;
import com.eslab.sync.service.FullSyncAndReconcileService;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

/**
 * 同步运维控制接口：全量冷启动同步 / 24h 对账补偿 / 查看本地消息表状态
 */
@RestController
@RequestMapping("/api/ops")
public class SyncOpsController {

    private final FullSyncAndReconcileService syncService;
    private final OutboxRepository outboxRepo;

    public SyncOpsController(FullSyncAndReconcileService syncService, OutboxRepository outboxRepo) {
        this.syncService = syncService;
        this.outboxRepo = outboxRepo;
    }

    /** 1. 触发全量游标同步（MySQL -> ES _bulk + External 乐观锁防覆盖增量） */
    @PostMapping("/sync/full")
    public FullSyncAndReconcileService.FullSyncReport fullSync() throws IOException {
        return syncService.fullSync();
    }

    /** 2. 触发最近 N 小时增量对账与自动补偿（默认 24 小时） */
    @PostMapping("/sync/reconcile")
    public FullSyncAndReconcileService.ReconcileReport reconcile(@RequestParam(defaultValue = "24") int hours) throws IOException {
        return syncService.reconcileRecent(hours);
    }

    /** 3. 监控本地消息表各状态积压情况（PENDING / SENT / DEAD） */
    @GetMapping("/outbox/stats")
    public Map<String, Long> outboxStats() {
        return outboxRepo.countByStatus();
    }
}
