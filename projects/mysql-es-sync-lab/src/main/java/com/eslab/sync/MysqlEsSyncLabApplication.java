package com.eslab.sync;

import com.eslab.sync.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(AppProperties.class)
public class MysqlEsSyncLabApplication {

    public static void main(String[] args) {
        SpringApplication.run(MysqlEsSyncLabApplication.class, args);
    }
}
