package dev.shelflife.stock;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class StockConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ExpiryRules expiryRules(Clock clock, ShelfLifeProperties properties) {
        return new ExpiryRules(clock, properties.zone(), properties.minDaysLeft());
    }

    @Bean
    StockService stockService(ExpiryRules rules) {
        return new StockService(rules);
    }
}
