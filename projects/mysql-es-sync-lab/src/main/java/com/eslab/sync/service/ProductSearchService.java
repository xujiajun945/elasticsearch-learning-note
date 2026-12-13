package com.eslab.sync.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import com.eslab.sync.config.AppProperties;
import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.model.ProductEsDoc;
import com.eslab.sync.model.ProductRealtimeVo;
import com.eslab.sync.model.ProductSearchItemVo;
import com.eslab.sync.repository.ProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 铁三角读服务：
 * 1. 搜索列表页：ES 9.5.7 搜低频静态字段 + Valkey 1 次 MGET 批量拼上高频实时库存与秒杀价（动静分离！）
 * 2. 商品详情页：标准 Cache-Aside（先查 Valkey -> 未命中回源 MySQL -> 带随机 TTL 回写 Valkey）
 */
@Service
public class ProductSearchService {

    private static final Logger log = LoggerFactory.getLogger(ProductSearchService.class);

    private final ElasticsearchClient esClient;
    private final ValkeyCacheService valkeyCache;
    private final ProductRepository productRepo;
    private final String productAlias;

    public ProductSearchService(ElasticsearchClient esClient,
                                ValkeyCacheService valkeyCache,
                                ProductRepository productRepo,
                                AppProperties props) {
        this.esClient = esClient;
        this.valkeyCache = valkeyCache;
        this.productRepo = productRepo;
        this.productAlias = props.es().productAlias();
    }

    /**
     * 动静分离搜索：采用拆独立 Query 变量的扁平优雅写法（避免 Lambda 嵌套地狱）
     */
    public List<ProductSearchItemVo> searchWithRealtimeMerge(String keyword,
                                                             String brand,
                                                             Double minPrice,
                                                             Double maxPrice,
                                                             int size) throws IOException {
        List<Query> filters = new ArrayList<>();
        // 生产硬锚点：默认只搜在售商品（走 filter context，不算分+走 Bitset 缓存）
        filters.add(Query.of(q -> q.term(t -> t.field("status").value("1"))));

        if (StringUtils.hasText(brand)) {
            filters.add(Query.of(q -> q.term(t -> t.field("brand").value(brand))));
        }
        if (minPrice != null || maxPrice != null) {
            filters.add(Query.of(q -> q.range(r -> r.number(n -> {
                n.field("price");
                if (minPrice != null) n.gte(minPrice);
                if (maxPrice != null) n.lte(maxPrice);
                return n;
            }))));
        }

        Query mustQuery = StringUtils.hasText(keyword)
                ? Query.of(q -> q.match(m -> m.field("title").query(keyword)))
                : Query.of(q -> q.matchAll(m -> m));

        // 1. 查 ES 拿到当前页商品静态信息
        SearchResponse<ProductEsDoc> resp = esClient.search(s -> s
                        .index(productAlias)
                        .size(size)
                        .query(q -> q.bool(b -> b.must(mustQuery).filter(filters)))
                        .sort(so -> so.score(sc -> sc.order(SortOrder.Desc)))
                        .sort(so -> so.field(f -> f.field("sales").order(SortOrder.Desc))),
                ProductEsDoc.class);

        List<Hit<ProductEsDoc>> hits = resp.hits().hits();
        if (hits.isEmpty()) {
            return List.of();
        }

        // 2. 收集本页商品 ID，用 1 次 Valkey MGET 批量捞出高频实时库存与秒杀价
        List<Long> pageIds = hits.stream()
                .map(Hit::source)
                .filter(doc -> doc != null && doc.id() != null)
                .map(ProductEsDoc::id)
                .toList();
        Map<Long, ProductRealtimeVo> rtMap = valkeyCache.batchGetRealtime(pageIds);

        // 3. 内存拼装返回前端（静态字段来自 ES，实时库存/活动价来自 Valkey）
        List<ProductSearchItemVo> result = new ArrayList<>(hits.size());
        for (Hit<ProductEsDoc> hit : hits) {
            ProductEsDoc doc = hit.source();
            if (doc == null) continue;
            ProductRealtimeVo rt = rtMap.get(doc.id());
            BigDecimal flashPrice = rt != null && rt.flashPrice() != null ? rt.flashPrice() : doc.price();
            Integer stock = rt != null ? rt.stock() : null;
            result.add(new ProductSearchItemVo(
                    doc.id(),
                    doc.title(),
                    doc.brand(),
                    doc.category(),
                    doc.price(),
                    flashPrice,
                    stock,
                    doc.sales(),
                    doc.status(),
                    doc.version(),
                    hit.score()
            ));
        }
        return result;
    }

    /**
     * 详情页标准 Cache-Aside 读：先查 Valkey -> 未命中回源 MySQL -> 回写 Valkey
     */
    public DetailResult getDetailCacheAside(Long productId) {
        Optional<ProductEntity> cached = valkeyCache.getDetailCache(productId);
        if (cached.isPresent()) {
            log.info("[详情缓存命中 Valkey] productId={}", productId);
            return new DetailResult("VALKEY_CACHE", cached.get());
        }
        ProductEntity fromDb = productRepo.findById(productId)
                .orElseThrow(() -> new IllegalArgumentException("商品不存在: id=" + productId));
        valkeyCache.putDetailCache(fromDb);
        log.info("[详情缓存未命中，回源 MySQL 并回写 Valkey] productId={}", productId);
        return new DetailResult("MYSQL_SOURCE", fromDb);
    }

    public record DetailResult(String source, ProductEntity product) {}
}
