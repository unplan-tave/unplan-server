package com.unplan.unplanserver.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import java.util.*;

/** Fail before creating a DataSource if demo settings point outside the dedicated local DB. */
public class DemoEnvironmentGuard implements EnvironmentPostProcessor, Ordered {
    @Override public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }
    @Override public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication app) {
        Set<String> profiles = Set.of(env.getActiveProfiles());
        if (!profiles.contains("demo")) return;
        if (profiles.stream().anyMatch(p -> !Set.of("demo", "test").contains(p)))
            throw new IllegalStateException("demo는 운영/개발 프로필과 함께 실행할 수 없습니다.");
        String url = env.getProperty("spring.datasource.url", "");
        if (profiles.contains("test") && url.startsWith("jdbc:h2:mem:")) return;
        if (!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/unplan_chatbot_demo(?:_test)?"))
            throw new IllegalStateException("demo는 127.0.0.1의 unplan_chatbot_demo 전용 PostgreSQL만 사용합니다.");
    }
}
