package com.eslab.sync.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.VersionType;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.MgetResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.elasticsearch.core.mget.MultiGetResponseItem;
import com.eslab.sync.config.AppProperties;
import com.eslab.sync.model.ProductEsDoc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ES 同步执行引擎：核心封装 External 乐观锁防乱序 + Bulk 批量错误处理 + Mget 对账读取
 */
@Service
public class EsSyncService {

    private static final Logger log = LoggerFactory.getLogger(EsSyncService.class);

    private final ElasticsearchClient esClient;
    private final String productAlias;

    public EsSyncService(ElasticsearchClient esClient, AppProperties props) {
        this.esClient = esClient;
        this.productAlias = props.es().productAlias();
    }

    /**
     * 单条幂等写入 ES（核心：version + VersionType.External 防止并发乱序覆盖！）
     *
     * @return true=成功写入最新文档；false=ES 已有 >= 当前 version 的更新版本，触发 409 乐观锁安全跳过
     */
    public boolean upsertWithExternalVersion(ProductEsDoc doc) throws IOException {
        try {
            esClient.index(i -> i
                    .index(productAlias)
                    .id(String.valueOf(doc.id()))
                    .version(doc.version())
                    .versionType(VersionType.External)
                    .document(doc)
            );
            log.info("[ES同步成功] productId={}, version={}, price={}, status={}",
                    doc.id(), doc.version(), doc.price(), doc.status());
            return true;
        } catch (ElasticsearchException ex) {
            if (ex.status() == 409) {
                // 核心精髓：收到 409 version_conflict 说明 ES 中已存在更高/相等版本，直接吞掉视为幂等成功！
                log.warn("[乐观锁拦截] productId={} 的旧版本 v{} 被 ES 409 拒绝（ES 已有更新版本），安全跳过防覆盖！",
                        doc.id(), doc.version());
                return false;
            }
            throw ex;
        }
    }

    /**
     * 批量 _bulk 写入（每条均带 VersionType.External，全量冷启动期间绝不覆盖刚到的增量新数据！）
     */
    public BulkSyncResult bulkUpsertWithExternalVersion(List<ProductEsDoc> docs) throws IOException {
        if (docs.isEmpty()) {
            return new BulkSyncResult(0, 0, 0);
        }

        BulkResponse resp = esClient.bulk(b -> {
            for (ProductEsDoc doc : docs) {
                b.operations(op -> op.index(idx -> idx
                        .index(productAlias)
                        .id(String.valueOf(doc.id()))
                        .version(doc.version())
                        .versionType(VersionType.External)
                        .document(doc)
                ));
            }
            return b;
        });

        int succeeded = 0;
        int skippedConflict = 0;
        int failed = 0;

        // 生产铁律：哪怕外层 HTTP 200，也必须检查 resp.errors() 并遍历 items()！
        for (BulkResponseItem item : resp.items()) {
            if (item.error() == null) {
                succeeded++;
            } else if (item.status() == 409) {
                skippedConflict++;
                log.info("[Bulk乐观锁跳过] id={} 已存在更新版本，跳过老快照", item.id());
            } else {
                failed++;
                log.error("[Bulk单条失败] id={}, status={}, reason={}",
                        item.id(), item.status(), item.error().reason());
            }
        }
        return new BulkSyncResult(succeeded, skippedConflict, failed);
    }

    /**
     * 批量 mget 查询 ES 中各商品当前 version（用于离线对账任务快速比对差异）
     */
    public Map<Long, Long> fetchEsVersions(List<Long> productIds) throws IOException {
        Map<Long, Long> result = new HashMap<>();
        if (productIds.isEmpty()) {
            return result;
        }
        List<String> strIds = productIds.stream().map(String::valueOf).toList();
        MgetResponse<ProductEsDoc> mgetResp = esClient.mget(m -> m
                        .index(productAlias)
                        .ids(strIds),
                ProductEsDoc.class);

        for (MultiGetResponseItem<ProductEsDoc> item : mgetResp.docs()) {
            if (item.isResult() && item.result().found() && item.result().source() != null) {
                ProductEsDoc doc = item.result().source();
                result.put(doc.id(), doc.version());
            }
        }
        return result;
    }

    public record BulkSyncResult(int succeeded, int skippedConflict, int failed) {}
}
