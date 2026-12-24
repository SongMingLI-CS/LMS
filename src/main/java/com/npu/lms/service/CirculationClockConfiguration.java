package com.npu.lms.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
class CirculationClockConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    Clock circulationClock() {
        return Clock.systemDefaultZone();
    }
}
