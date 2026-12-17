package com.loop.interview.quickbite;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.junit.jupiter.api.Assertions.*;

// Explicit opt-in only. Calls the configured Claude account with demo data.
@Testcontainers
@SpringBootTest(properties = "quickbite.provider=claude")
@Transactional
class ClaudeModelIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("loop_java_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired ChatService agent;
    @Autowired JdbcTemplate jdbc;

    @Test void unmatchedItemThenRealItem() {
        var session = new ChatService.Conversation("C1");
        var reply = agent.chat(session, "Gulab Jamun was missing from O101");
        assertNull(session.pending);
        assertFalse(reply.modelText().isBlank());
        assertTrue(reply.toolResults().stream().anyMatch(r -> r.tool().equals("get_orders") && r.status().equals("OK")));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM claims", Integer.class));
        var valid = agent.chat(session, "My Cold Coffee was missing from O101. Please refund the Cold Coffee.");
        assertTrue(session.pending != null && session.pending.label() != null, () -> valid.toolResults().stream().map(AgentTools.Result::status).toList().toString());
        assertEquals("Cold Coffee", session.pending.label());
        assertEquals(12000L, session.pending.amountPaise());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM claims", Integer.class));
    }
}
