package com.loop.interview.quickbite;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@org.springframework.boot.context.properties.EnableConfigurationProperties(Safety.class)
class QuickBiteConfig {
    @Bean
    org.springframework.web.util.HttpSessionMutexListener sessionMutex() {
        return new org.springframework.web.util.HttpSessionMutexListener();
    }

    @Bean
    Clock quickBiteClock() {
        return Clock.fixed(Instant.parse("2026-12-17T14:30:00Z"), ZoneId.of("Asia/Kolkata"));
    }
}
