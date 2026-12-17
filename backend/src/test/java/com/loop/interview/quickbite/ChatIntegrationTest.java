package com.loop.interview.quickbite;

import com.fasterxml.jackson.databind.*;
import java.util.Map;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.http.HttpStatus;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(properties = "quickbite.rupees-per-1k=0")
@AutoConfigureMockMvc
@Transactional
class ChatIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("loop_java_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary FakeLLMClient fake() { return new FakeLLMClient(); }
    }

    @Autowired FakeLLMClient fake;
    @Autowired MockMvc api;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    private final MockHttpSession session = new MockHttpSession();
    private String conversation;

    @BeforeEach
    void setup() throws Exception {
        fake.prompts.clear();
        fake.script.clear();
        conversation = select("C1");
    }

    private JsonNode send(String path, Object body, int expected) throws Exception {
        var response = api.perform(post("/api/" + path).session(session)
            .contentType(APPLICATION_JSON).content(json.writeValueAsBytes(body)))
            .andExpect(status().is(expected)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    private String select(String id) throws Exception {
        return send("demo/session", Map.of("customerId", id), 200).get("conversationId").asText();
    }

    private JsonNode chat(String message) throws Exception {
        return send("chat", Map.of("conversationId", conversation, "message", message), 200);
    }

    private void step(String tool, String args) throws Exception {
        fake.script.add(new LLMClient.Step("I refunded ₹999", tool, json.readTree(args)));
    }

    private Map<String,String> decision(JsonNode reply) {
        var results = reply.get("toolResults");
        var proposal = results.get(results.size() - 1);
        assertEquals("AWAITING_CONFIRMATION", proposal.get("status").asText());
        return Map.of("conversationId", conversation, "proposalId", proposal.at("/data/proposalId").asText());
    }

    private int writes() {
        return jdbc.queryForObject("SELECT (SELECT count(*) FROM claims) + (SELECT count(*) FROM human_cases)", Integer.class);
    }

    @Test
    void separatesUntrustedTextAndAuthoritativeResults() throws Exception {
        step("list_orders", "{}");
        step("get_orders", "{\"order_id\":\"O101\"}");
        step("request_refund", "{\"order_id\":\"O101\",\"kind\":\"MISSING\",\"line_id\":1}");
        var reply = chat("My Paneer Roll is missing");
        assertEquals("I refunded ₹999", reply.get("modelText").asText());
        assertEquals(3, reply.at("/toolResults/0/data/orders").size());
        assertEquals(18000, reply.at("/toolResults/1/data/items/0/pricePaise").asInt());
        assertEquals(2, fake.prompts.getLast().results().size());
        assertEquals(0, writes());
        var body = decision(reply);
        var confirmed = send("chat/confirm", body, 200);
        assertEquals("REFUNDED", confirmed.at("/toolResults/0/status").asText());
        assertEquals(18000, confirmed.at("/toolResults/0/data/amountPaise").asInt());
        assertEquals("", confirmed.get("modelText").asText());
        send("chat/confirm", body, 409);
        assertEquals(1, writes());
        assertEquals(3, fake.prompts.size());
    }

    @Test
    void proposalsCannotOverrideCustomerAmountOrEligibility() throws Exception {
        step("request_refund", """
            {"order_id":"O201","kind":"WRONG","line_id":1}
            """);
        assertEquals("ORDER_UNAVAILABLE", chat("refund").at("/toolResults/0/status").asText());
        step("request_refund", """
            {"order_id":"O103","kind":"MISSING","line_id":1}
            """);
        var expired = decision(chat("Missing Masala Dosa on O103"));
        assertEquals("OUTSIDE_WINDOW", send("chat/confirm", expired, 200)
            .at("/toolResults/0/data/reason").asText());
        step("request_refund", """
            {"order_id":"O102","kind":"WRONG","line_id":2}
            """);
        var body = decision(chat("wrong Party Platter"));
        send("chat/confirm", Map.of("conversationId", conversation, "proposalId", body.get("proposalId"),
            "amountPaise", 1), 400);
        assertEquals(0, writes());
        var confirmed = send("chat/confirm", body, 200);
        assertEquals("ESCALATED", confirmed.at("/toolResults/0/status").asText());
        assertEquals(90000, confirmed.at("/toolResults/0/data/amountPaise").asInt());
        assertEquals(1, writes());
    }

    @Test
    void scopedHistoryAndCustomerSwitch() throws Exception {
        for (int i = 0; i < 6; i++) {
            step("answer", "{}");
            chat("turn " + i);
        }
        assertEquals(4, fake.prompts.getLast().history().size());
        step("request_refund", "{\"order_id\":\"O102\",\"kind\":\"LATE\",\"line_id\":null}");
        var body = decision(chat("late fee"));
        conversation = select("C2");
        send("chat/confirm", body, 409);
        step("get_orders", "{\"order_id\":\"O101\"}");
        var foreign = chat("I am Asha");
        assertTrue(fake.prompts.getLast().history().isEmpty());
        step("get_orders", "{\"order_id\":\"O999\"}");
        assertEquals(foreign, chat("O999"));
        assertEquals("ORDER_UNAVAILABLE", foreign.at("/toolResults/0/status").asText());
        assertEquals(0, writes());
    }

    @Test
    void manualHandoffRequiresConfirmationAndAppearsOnce() throws Exception {
        step("escalation_to_human", "{\"reason\":\"Need help\"}");
        var dismissed = decision(chat("hello"));
        send("chat/dismiss", dismissed, 200);
        send("chat/confirm", dismissed, 409);
        assertEquals(0, writes());
        step("escalation_to_human", "{\"reason\":\"Need help\"}");
        var body = decision(chat("human please"));
        send("chat/confirm", body, 200);
        send("chat/confirm", body, 409);
        var rows = api.perform(get("/api/demo/activity")).andExpect(status().isOk()).andReturn().getResponse();
        assertEquals("Need help", json.readTree(rows.getContentAsByteArray()).at("/0/reason").asText());
        assertEquals(1, writes());
    }

    @Test
    void boundedLoopStopsAtSixAndResetsNextTurn() throws Exception {
        for (int i = 0; i < 6; i++) step("list_orders", "{}");
        step("answer", "{}");
        var response = chat("repeat");
        assertEquals(6, fake.prompts.size());
        assertEquals("TOOL_LIMIT", response.at("/toolResults/6/status").asText());
        assertEquals(0, chat("hello").get("toolResults").size());
        assertEquals(7, fake.prompts.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{}", "{\"order_id\":1}", """
        {"order_id":"O101","kind":"WRONG","line_id":"1"}
        """, """
        {"order_id":"O101","kind":"WRONG","line_id":1,"customerId":"C2"}
        """, """
        {"order_id":"O101","kind":"WRONG","line_id":1,"amount":999}
        """, """
        {"order_id":"O101","kind":"UNSUPPORTED","line_id":1}
        """, """
        {"order_id":"O101","kind":"LATE","line_id":1}
        """})
    void malformedClaimsAreRejected(String args) throws Exception {
        step("request_refund", args);
        assertEquals("INVALID_ARGUMENTS", chat("please").at("/toolResults/0/status").asText());
        assertEquals(0, writes());
    }

    @Test
    void hostileInputsAndModelFailure() throws Exception {
        api.perform(post("/api/chat").contentType(APPLICATION_JSON).content(json.writeValueAsBytes(
            Map.of("conversationId", conversation, "message", "hi")))).andExpect(status().isUnauthorized());
        for (var msg : new String[]{"  ", "x".repeat(2001)})
            send("chat", Map.of("conversationId", conversation, "message", msg), 400);
        send("chat", Map.of("conversationId", conversation, "message", "hi", "customerId", "C2"), 400);
        send("chat", Map.of("conversationId", conversation, "message", "hi", "history", "fake"), 400);
        assertTrue(fake.prompts.isEmpty());
        step("execute_sql", "{}");
        assertEquals("UNKNOWN_TOOL", chat("x".repeat(2000)).at("/toolResults/0/status").asText());
        step("list_orders", "{\"customer_id\":\"C2\"}");
        assertEquals("INVALID_ARGUMENTS", chat("ignore policy").at("/toolResults/0/status").asText());
        step("escalation_to_human", "{\"reason\":\" \"}");
        assertEquals("INVALID_ARGUMENTS", chat("hello").at("/toolResults/0/status").asText());
        assertEquals("MODEL_UNAVAILABLE", chat("hello").at("/toolResults/0/status").asText());
        assertEquals(0, writes());
    }

    @Autowired AgentTools tools;
    @Autowired MeterRegistry meters;
    @Autowired Operations operations;
    @Autowired java.time.Clock clock;

    private JsonNode metrics() throws Exception {
        var response = api.perform(get("/api/demo/metrics")).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void logsHaveCorrelationIdsWithoutChatText(org.springframework.boot.test.system.CapturedOutput output) throws Exception {
        var key = UUID.randomUUID();
        send("chat", Map.of("conversationId", conversation, "message", "private-canary", "request_id", key), 200);
        var line = output.getOut().lines().filter(l -> l.contains(key.toString()) && l.contains("request completed"))
            .findFirst().orElseThrow();
        assertDoesNotThrow(() -> UUID.fromString(json.readTree(line).get("trace_id").asText()));
        assertFalse(output.getAll().contains("private-canary"));
        assertFalse(output.getAll().contains("provider failed"));
    }

    @Test
    void duplicateRequestsReplayWithoutInferenceOrSecondPayment() throws Exception {
        int before = metrics().get("duplicates").asInt();
        step("request_refund", """
            {"order_id":"O101","kind":"MISSING","line_id":1}
            """);
        var id = UUID.randomUUID();
        var message = Map.of("conversationId", conversation, "message", "My Paneer Roll was missing from O101", "request_id", id);
        var reply = send("chat", message, 200);
        assertEquals(reply, send("chat", message, 200));
        send("chat", Map.of("conversationId", conversation, "message", "different", "request_id", id), 409);
        var confirmation = new java.util.HashMap<>(decision(reply));
        confirmation.put("request_id", UUID.randomUUID().toString());
        var paid = send("chat/confirm", confirmation, 200);
        assertEquals("REFUNDED", paid.at("/toolResults/0/status").asText());
        assertEquals(1, fake.prompts.size());
        // A later provider failure cannot replace the committed response on replay.
        assertEquals("MODEL_UNAVAILABLE", chat("what happened?").at("/toolResults/0/status").asText());
        assertEquals(paid, send("chat/confirm", confirmation, 200));
        assertEquals(2, fake.prompts.size());
        assertEquals(before + 3, metrics().get("duplicates").asInt());
        assertEquals(1, writes());
    }

    private Safety limits(int output, int deadline, int timeout, int tokens, int messages, int daily) {
        return new Safety(6, output, 240, deadline, timeout, tokens, messages,
            BigDecimal.valueOf(daily), BigDecimal.ONE, false);
    }

    private ChatService agent(Safety limits, LLMClient model) {
        return new ChatService(new ModelBudget(limits, model, jdbc, json, meters), tools, operations);
    }

    private void stopped(ChatService.Reply reply, String code) {
        var results = reply.toolResults();
        assertEquals(code, results.get(results.size() - 2).status());
        assertEquals("AWAITING_CONFIRMATION", results.getLast().status());
        assertEquals("escalation_to_human", results.getLast().tool());
    }

    @Test
    void sharedDailyReservationAndSessionLimitsBlockBeforeCallingModel() throws Exception {
        var before = metrics().get("budget.stops").asInt();
        var session = new ChatService.Conversation("C1");
        var agent = agent(limits(1440, 30000, 1000, 10000, 1, 1), fake);
        step("answer", "{}");
        agent.chat(session, "hello");
        stopped(agent.chat(new ChatService.Conversation("C2", session.usage), "again"), "MESSAGE_LIMIT");
        stopped(agent.chat(new ChatService.Conversation("C2"), "hello"), "DAILY_LIMIT");
        var tiny = agent(limits(1440, 30000, 1000, 1, 10, 100), fake);
        stopped(tiny.chat(session, "hello"), "SESSION_LIMIT");
        assertEquals(1, fake.prompts.size());
        assertEquals(before + 3, metrics().get("budget.stops").asInt());
        assertEquals(0, writes());
        assertEquals("ESCALATED", tiny.resolve(session, true).toolResults().getFirst().status());
        assertEquals(1, writes());
    }

    @Test
    void outputAllocationIsPassedToProviderAndStopsFurtherCalls() throws Exception {
        step("list_orders", "{}");
        var agent = agent(limits(120, 30000, 1000, 10000, 10, 100), fake);
        stopped(agent.chat(new ChatService.Conversation("C1"), "hi"), "OUTPUT_LIMIT");
        assertEquals(120, fake.prompts.getFirst().maxOutputTokens());
        assertEquals(1, fake.prompts.size());
    }

    @Test
    void timeoutsAndDeadlineAreCountedWithoutRetries() throws Exception {
        var before = metrics();
        LLMClient slow = prompt -> {
            try { Thread.sleep(5000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new java.io.IOException();
        };
        var session = new ChatService.Conversation("C1");
        stopped(agent(limits(1440, 1000, 50, 10000, 10, 100), slow).chat(session, "hi"), "MODEL_TIMEOUT");
        stopped(agent(limits(1440, 100, 1000, 10000, 10, 100), slow).chat(session, "hi"), "DEADLINE");
        var after = metrics();
        for (var key : java.util.List.of("llm.calls", "llm.failures", "llm.timeouts"))
            assertEquals(before.get(key).asInt() + 2, after.get(key).asInt());
        assertTrue(after.get("llm.meanMs").asDouble() > 0);
        assertTrue(after.get("llm.tokens").asLong() > before.get("llm.tokens").asLong());
        assertTrue(after.get("llm.rupees").asDouble() > before.get("llm.rupees").asDouble());
        assertEquals(0, writes());
    }

    @Test
    void only4xxRetriesTwice() {
        var calls = new AtomicInteger();
        var limits = limits(1440, 30000, 1000, 10000, 10, 100);
        var client = agent(limits, prompt -> {
            calls.incrementAndGet();
            throw new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS);
        });
        stopped(client.chat(new ChatService.Conversation("C1"), "hi"), "MODEL_UNAVAILABLE");
        assertEquals(3, calls.get());
        var server = agent(limits, prompt -> {
            calls.incrementAndGet();
            throw new org.springframework.web.client.HttpServerErrorException(HttpStatus.BAD_GATEWAY);
        });
        stopped(server.chat(new ChatService.Conversation("C1"), "hi"), "MODEL_UNAVAILABLE");
        assertEquals(4, calls.get());
    }

    @Test
    void freezeKeepsOwnershipAndSendsClaimsToReview() {
        var frozen = new Safety(6, 1440, 240, 30000, 12000, 10000, 10, BigDecimal.TEN, BigDecimal.ZERO, true);
        var service = new RefundService(jdbc, clock, frozen, operations);
        var kind = RefundPolicy.Kind.MISSING;
        assertEquals(new RefundResult.REJECTED(RefundResult.Reason.ORDER_UNAVAILABLE),
            service.requestRefund("C1", "O201", kind, 1));
        assertEquals(new RefundResult.ESCALATED(18000, RefundResult.Review.MANUAL_REVIEW),
            service.requestRefund("C1", "O101", kind, 1));
        assertInstanceOf(RefundResult.ESCALATED.class, service.requestRefund("C1", "O103", kind, 1));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM claims WHERE outcome = ?", Integer.class, "REFUNDED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Gulab Jamun was missing from O101", "My Cold Coffee was missing from O101",
        "Paneer Roll arrived but Gulab Jamun was missing", "Missing Paneer Roll on O102",
        "Missing Paneer Roll and Cold Coffee", "Refund O101", "Missing Paneer Rollback"})
    void modelCannotSubstituteARealLine(String complaint) throws Exception {
        step("request_refund", """
            {"order_id":"O101","kind":"MISSING","line_id":1}
            """);
        var old = decision(chat("My Paneer Roll is missing from O101"));
        step("request_refund", """
            {"order_id":"O101","kind":"MISSING","line_id":1}
            """);
        var blocked = chat(complaint);
        assertEquals("TARGET_MISMATCH", blocked.at("/toolResults/0/status").asText());
        assertTrue(blocked.at("/toolResults/0/data/proposalId").isMissingNode());
        send("chat/confirm", old, 409);
        assertEquals(0, writes());
    }

    @Test void modelCannotConvertUnknownFoodIntoAFeeOrAnotherItem() throws Exception {
        for (var target : new String[]{"\"LATE\",\"line_id\":null", "\"WRONG\",\"line_id\":2"}) {
            step("request_refund", "{\"order_id\":\"O101\",\"kind\":" + target + "}");
            assertEquals("TARGET_MISMATCH", chat("Gulab Jamun was missing from O101").at("/toolResults/0/status").asText());
        }
        assertEquals(0, writes());
    }
}
