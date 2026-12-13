package com.eslab.sync.repository;

import com.eslab.sync.model.ProductEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * MySQL t_product 主表数据访问层（Spring JdbcClient，简洁直观零样板代码）
 */
@Repository
public class ProductRepository {

    private final JdbcClient jdbc;

    public ProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ProductEntity> findById(Long id) {
        return jdbc.sql("""
                SELECT id, title, brand, category, price, sales, status, version, update_time
                FROM t_product
                WHERE id = :id
                """)
                .param("id", id)
                .query(ProductRepository::mapRow)
                .optional();
    }

    public Long insert(String title, String brand, String category, BigDecimal price, Integer sales, Integer status) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO t_product (title, brand, category, price, sales, status, version)
                VALUES (:title, :brand, :category, :price, :sales, :status, 1)
                """)
                .param("title", title)
                .param("brand", brand)
                .param("category", category)
                .param("price", price)
                .param("sales", sales)
                .param("status", status)
                .update(keyHolder);
        Number key = keyHolder.getKey();
        return key != null ? key.longValue() : null;
    }

    /**
     * 更新价格并原子递增 version（version 严格递增，是 ES external 乐观锁防乱序的基石）
     */
    public int updatePriceAndBumpVersion(Long id, BigDecimal newPrice) {
        return jdbc.sql("""
                UPDATE t_product
                SET price = :price, version = version + 1
                WHERE id = :id
                """)
                .param("id", id)
                .param("price", newPrice)
                .update();
    }

    public int updateStatusAndBumpVersion(Long id, Integer newStatus) {
        return jdbc.sql("""
                UPDATE t_product
                SET status = :status, version = version + 1
                WHERE id = :id
                """)
                .param("id", id)
                .param("status", newStatus)
                .update();
    }

    /**
     * 键集游标分页扫描（id > lastId）：千万级大表全量同步绝不用 OFFSET 深分页！
     */
    public List<ProductEntity> findBatchAfterId(long lastId, int limit) {
        return jdbc.sql("""
                SELECT id, title, brand, category, price, sales, status, version, update_time
                FROM t_product
                WHERE id > :lastId
                ORDER BY id ASC
                LIMIT :limit
                """)
                .param("lastId", lastId)
                .param("limit", limit)
                .query(ProductRepository::mapRow)
                .list();
    }

    /**
     * 按 update_time 范围扫描（走 idx_update_time 索引，供离线对账补偿任务使用）
     */
    public List<ProductEntity> findUpdatedSince(LocalDateTime since) {
        return jdbc.sql("""
                SELECT id, title, brand, category, price, sales, status, version, update_time
                FROM t_product
                WHERE update_time >= :since
                ORDER BY id ASC
                """)
                .param("since", Timestamp.valueOf(since))
                .query(ProductRepository::mapRow)
                .list();
    }

    private static ProductEntity mapRow(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Timestamp ts = rs.getTimestamp("update_time");
        return new ProductEntity(
                rs.getLong("id"),
                rs.getString("title"),
                rs.getString("brand"),
                rs.getString("category"),
                rs.getBigDecimal("price"),
                rs.getInt("sales"),
                rs.getInt("status"),
                rs.getLong("version"),
                ts != null ? ts.toLocalDateTime() : null
        );
    }
}
