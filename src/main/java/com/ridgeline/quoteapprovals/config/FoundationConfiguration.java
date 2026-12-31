package com.ridgeline.quoteapprovals.config;

import com.ridgeline.quoteapprovals.reporting.ReportingLoader;
import com.ridgeline.quoteapprovals.reporting.ReportingSnapshot;
import com.ridgeline.quoteapprovals.stock.StockChecks;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RidgelineProperties.class)
class FoundationConfiguration {
    @Bean
    Clock businessClock(RidgelineProperties properties) {
        var reference = properties.referenceTime();
        return Clock.fixed(reference.toInstant(), reference.getOffset());
    }

    @Bean
    Clock executionClock() {
        return Clock.systemUTC();
    }

    @Bean
    ReportingSnapshot reportingSnapshot(ReportingLoader loader, RidgelineProperties properties) {
        return loader.load(properties.reportingPath());
    }

    @Bean
    StockChecks stockChecks(RidgelineProperties properties, JsonMapper json) {
        return new StockChecks(properties.stock(), json);
    }
}
