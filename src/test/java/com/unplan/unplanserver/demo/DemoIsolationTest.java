package com.unplan.unplanserver.demo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class DemoIsolationTest {
    @Autowired ApplicationContext context;
    @Test void demoLoginAndChatAreNotRegisteredOutsideDemo() {
        assertThat(context.getBeansOfType(DemoController.class)).isEmpty();
        assertThat(context.getBeansOfType(ChatService.class)).isEmpty();
        assertThat(context.getBeansOfType(DemoSecurity.class)).isEmpty();
    }
}
