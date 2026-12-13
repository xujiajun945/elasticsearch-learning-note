package com.eslab.sync.config;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import co.elastic.clients.transport.TransportUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.File;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

/**
 * Elasticsearch 9.5.7 官方单例客户端配置（底层默认 Rest5Client + Jackson 3）
 */
@Configuration
public class EsClientConfig {

    private static final Logger log = LoggerFactory.getLogger(EsClientConfig.class);

    @Bean(destroyMethod = "close")
    public ElasticsearchClient elasticsearchClient(AppProperties props) throws Exception {
        AppProperties.Es es = props.es();
        SSLContext sslContext = buildSslContext(es);

        log.info("初始化 ElasticsearchClient -> host={}, alias={}", es.host(), es.productAlias());
        return ElasticsearchClient.of(b -> {
            b.host(es.host())
             .jsonMapper(new Jackson3JsonpMapper());
            if (StringUtils.hasText(es.username())) {
                b.usernameAndPassword(es.username(), es.password());
            }
            if (sslContext != null) {
                b.sslContext(sslContext);
            }
            return b;
        });
    }

    private SSLContext buildSslContext(AppProperties.Es es) throws Exception {
        if (StringUtils.hasText(es.caCertPath())) {
            log.info("ES HTTPS 使用 CA 证书校验: {}", es.caCertPath());
            return TransportUtils.sslContextFromHttpCaCrt(new File(es.caCertPath()));
        }
        if (StringUtils.hasText(es.caFingerprint())) {
            log.info("ES HTTPS 使用 CA 指纹校验");
            return TransportUtils.sslContextFromCaFingerprint(es.caFingerprint());
        }
        if (es.insecureSkipVerify()) {
            log.warn("ES HTTPS 当前启用 insecure-skip-verify=true（仅限本地实验环境，生产严禁开启！）");
            TrustManager[] trustAll = new TrustManager[]{
                    new X509TrustManager() {
                        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                        @Override public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                        @Override public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                    }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, trustAll, new SecureRandom());
            return ctx;
        }
        return null;
    }
}
