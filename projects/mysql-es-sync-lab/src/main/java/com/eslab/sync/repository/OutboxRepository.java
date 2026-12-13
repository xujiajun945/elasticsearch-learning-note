package com.eslab.sync.repository;

import com.eslab.sync.model.OutboxEvent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 本地消息表（Outbox）仓储：与业务 SQL 在同一事务内提交，彻底解决“改库成功发 MQ 失败”丢消息问题
 */
@Repository
public class OutboxRepository {

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertEvent(Long aggregateId, String opType, Long bizVersion) {
        jdbc.sql("""
                INSERT INTO t_sync_outbox (aggregate_id, op_type, biz_version, status)
                VALUES (:aggregateId, :opType, :bizVersion, 'PENDING')
                """)
                .param("aggregateId", aggregateId)
                .param("opType", opType)
                .param("bizVersion", bizVersion)
                .update();
    }

    public List<OutboxEvent> fetchDuePendingEvents(int batchSize) {
        return jdbc.sql("""
                SELECT id, aggregate_id, op_type, biz_version, status, retry_count, next_retry_time, last_error
                FROM t_sync_outbox
                WHERE status = 'PENDING' AND next_retry_time <= NOW(3)
                ORDER BY id ASC
                LIMIT :limit
                """)
                .param("limit", batchSize)
                .query((rs, rowNum) -> {
                    Timestamp ts = rs.getTimestamp("next_retry_time");
                    return new OutboxEvent(
                            rs.getLong("id"),
                            rs.getLong("aggregate_id"),
                            rs.getString("op_type"),
                            rs.getLong("biz_version"),
                            rs.getString("status"),
                            rs.getInt("retry_count"),
                            ts != null ? ts.toLocalDateTime() : null,
                            rs.getString("last_error")
                    );
                })
                .list();
    }

    public void markSent(Long id) {
        jdbc.sql("UPDATE t_sync_outbox SET status = 'SENT', last_error = NULL WHERE id = :id")
                .param("id", id)
                .update();
    }

    /**
     * 发送失败时指数退避（2^retry 秒），超限转 DEAD 供告警与人工介入
     */
    public void markRetryOrDead(Long id, int nextRetryCount, int maxRetries, String errorMsg) {
        String truncatedErr = errorMsg != null && errorMsg.length() > 500
                ? errorMsg.substring(0, 500)
                : errorMsg;
        if (nextRetryCount >= maxRetries) {
            jdbc.sql("""
                    UPDATE t_sync_outbox
                    SET status = 'DEAD', retry_count = :retryCount, last_error = :err
                    WHERE id = :id
                    """)
                    .param("id", id)
                    .param("retryCount", nextRetryCount)
                    .param("err", truncatedErr)
                    .update();
        } else {
            long delaySec = (long) Math.pow(2, nextRetryCount);
            LocalDateTime nextTime = LocalDateTime.now().plusSeconds(delaySec);
            jdbc.sql("""
                    UPDATE t_sync_outbox
                    SET retry_count = :retryCount, next_retry_time = :nextTime, last_error = :err
                    WHERE id = :id
                    """)
                    .param("id", id)
                    .param("retryCount", nextRetryCount)
                    .param("nextTime", Timestamp.valueOf(nextTime))
                    .param("err", truncatedErr)
                    .update();
        }
    }

    public Map<String, Long> countByStatus() {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT status, COUNT(*) AS cnt
                FROM t_sync_outbox
                GROUP BY status
                """).query().listOfRows();
        Map<String, Long> result = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            result.put(String.valueOf(row.get("status")), ((Number) row.get("cnt")).longValue());
        }
        return result;
    }
}
