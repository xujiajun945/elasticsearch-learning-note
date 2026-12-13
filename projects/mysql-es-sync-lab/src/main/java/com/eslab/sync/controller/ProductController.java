package com.eslab.sync.controller;

import com.eslab.sync.model.ProductEntity;
import com.eslab.sync.model.ProductEsDoc;
import com.eslab.sync.model.ProductRealtimeVo;
import com.eslab.sync.model.ProductSearchItemVo;
import com.eslab.sync.repository.ProductRepository;
import com.eslab.sync.service.EsSyncService;
import com.eslab.sync.service.ProductSearchService;
import com.eslab.sync.service.ProductWriteService;
import com.eslab.sync.service.ValkeyCacheService;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 商品读写、动静分离搜索 & 乱序乐观锁演示接口
 */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductWriteService writeService;
    private final ProductSearchService searchService;
    private final ValkeyCacheService valkeyCache;
    private final ProductRepository productRepo;
    private final EsSyncService esSyncService;

    public ProductController(ProductWriteService writeService,
                             ProductSearchService searchService,
                             ValkeyCacheService valkeyCache,
                             ProductRepository productRepo,
                             EsSyncService esSyncService) {
        this.writeService = writeService;
        this.searchService = searchService;
        this.valkeyCache = valkeyCache;
        this.productRepo = productRepo;
        this.esSyncService = esSyncService;
    }

    /** 1. 新建商品（同一事务写 MySQL + Outbox -> RocketMQ -> ES） */
    @PostMapping
    public ProductEntity create(@RequestBody CreateProductReq req) {
        return writeService.createProduct(req.title(), req.brand(), req.category(), req.price(), req.sales(), req.status());
    }

    /** 2. 改价（MySQL version+1 + Outbox + 事务提交后删 Valkey 缓存 -> RocketMQ 异步同步 ES） */
    @PutMapping("/{id}/price")
    public ProductEntity updatePrice(@PathVariable Long id, @RequestParam BigDecimal price) {
        return writeService.updatePrice(id, price);
    }

    /** 3. 上下架（status: 1在售 / 0下架） */
    @PutMapping("/{id}/status")
    public ProductEntity updateStatus(@PathVariable Long id, @RequestParam Integer status) {
        return writeService.updateStatus(id, status);
    }

    /** 4. 更新高频实时库存与秒杀价（只写 Valkey，绝不打扰 ES！） */
    @PutMapping("/{id}/realtime")
    public Map<String, Object> updateRealtime(@PathVariable Long id,
                                              @RequestParam Integer stock,
                                              @RequestParam BigDecimal flashPrice) {
        valkeyCache.setRealtime(id, new ProductRealtimeVo(stock, flashPrice));
        return Map.of("productId", id, "stock", stock, "flashPrice", flashPrice, "storage", "Valkey only (ES untouched)");
    }

    /** 5. 铁三角动静分离搜索（ES 搜静态列表 + Valkey 1 次 MGET 拼实时库存/秒杀价） */
    @GetMapping("/search")
    public List<ProductSearchItemVo> search(@RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String brand,
                                            @RequestParam(required = false) Double minPrice,
                                            @RequestParam(required = false) Double maxPrice,
                                            @RequestParam(defaultValue = "10") int size) throws IOException {
        return searchService.searchWithRealtimeMerge(keyword, brand, minPrice, maxPrice, size);
    }

    /** 6. 详情页 Cache-Aside 读（连续调两次可观察第 1 次 MYSQL_SOURCE -> 第 2 次 VALKEY_CACHE） */
    @GetMapping("/{id}")
    public ProductSearchService.DetailResult detail(@PathVariable Long id) {
        return searchService.getDetailCacheAside(id);
    }

    /**
     * 7. 一键模拟“并发乱序覆盖”实验！
     * 故意先往 ES 写入新版本 (current+2, price=9999)，再模拟迟到的旧版本 (current+1, price=1) 写入，
     * 亲眼验证 ES VersionType.External 409 乐观锁拦截旧数据、保住新数据！
     */
    @PostMapping("/{id}/simulate-out-of-order")
    public Map<String, Object> simulateOutOfOrder(@PathVariable Long id) throws IOException {
        ProductEntity entity = productRepo.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("商品不存在: id=" + id));

        long newerVer = entity.version() + 20;
        long staleVer = entity.version() + 10;

        ProductEsDoc newerDoc = new ProductEsDoc(
                entity.id(), entity.title(), entity.brand(), entity.category(),
                new BigDecimal("9999.00"), entity.sales(), String.valueOf(entity.status()),
                newerVer, ProductEsDoc.fromEntity(entity).update_time()
        );
        ProductEsDoc staleDoc = new ProductEsDoc(
                entity.id(), entity.title(), entity.brand(), entity.category(),
                new BigDecimal("1.00"), entity.sales(), String.valueOf(entity.status()),
                staleVer, ProductEsDoc.fromEntity(entity).update_time()
        );

        boolean newerWritten = esSyncService.upsertWithExternalVersion(newerDoc);
        boolean staleWritten = esSyncService.upsertWithExternalVersion(staleDoc);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("step1_newerVersion", newerVer);
        res.put("step1_newerPrice", "9999.00");
        res.put("step1_written", newerWritten);
        res.put("step2_staleVersion", staleVer);
        res.put("step2_stalePrice", "1.00");
        res.put("step2_written", staleWritten);
        res.put("conclusion", !staleWritten
                ? "成功！迟到的旧版本 v" + staleVer + " 被 ES External 乐观锁 409 拦截，ES 中安全保留 v" + newerVer + " (9999.00)！"
                : "意外覆盖，请检查当前 ES 版本");
        return res;
    }

    public record CreateProductReq(
            String title,
            String brand,
            String category,
            BigDecimal price,
            Integer sales,
            Integer status
    ) {}
}
