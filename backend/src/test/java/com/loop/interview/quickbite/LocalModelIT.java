package com.loop.interview.quickbite;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.junit.jupiter.api.Assertions.*;

// Opt-in on a Mac with Apple Intelligence. Default tests use FakeLLMClient.
@Testcontainers
@SpringBootTest(properties = "quickbite.provider=apple")
@Transactional
class LocalModelIT {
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

    private ChatService.Conversation run(String message, String expected) {
        var conversation = new ChatService.Conversation("C1");
        var reply = agent.chat(conversation, message);
        assertEquals(expected, reply.toolResults().getLast().tool());
        return conversation;
    }

    @Test void list() { run("List my orders", "list_orders"); }

    @Test void detail() { run("What was in order O101?", "get_orders"); }

    @Test void item() {
        var session = run("Refund the missing Paneer Roll in O101", "request_refund");
        assertEquals("Paneer Roll", session.pending.label());
        assertEquals("REFUNDED", agent.resolve(session, true).toolResults().getFirst().status());
    }

    @Test void late() {
        var session = run("Refund the delivery fee for late order O102", "request_refund");
        assertEquals(RefundPolicy.Kind.LATE, session.pending.kind());
    }

    @Test void human() {
        assertNotNull(run("Talk to a human", "escalation_to_human").pending);
    }
}
