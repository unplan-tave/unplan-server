package com.unplan.unplanserver.demo;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

class DemoEnvironmentGuardTest {
    @Test void refusesRemoteDatabaseAndMixedProductionProfile() {
        var env = new MockEnvironment(); env.setActiveProfiles("demo");
        env.setProperty("spring.datasource.url", "jdbc:postgresql://production.example/unplan");
        assertThatThrownBy(() -> new DemoEnvironmentGuard().postProcessEnvironment(env, null)).isInstanceOf(IllegalStateException.class);
        env.setProperty("spring.datasource.url", "jdbc:postgresql://127.0.0.1:55439/unplan_chatbot_demo");
        assertThatCode(() -> new DemoEnvironmentGuard().postProcessEnvironment(env, null)).doesNotThrowAnyException();
        env.setActiveProfiles("demo", "prod");
        assertThatThrownBy(() -> new DemoEnvironmentGuard().postProcessEnvironment(env, null)).isInstanceOf(IllegalStateException.class);
    }
}
