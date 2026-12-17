package com.loop.interview.quickbite;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static com.loop.interview.quickbite.RefundPolicy.Kind.*;
import static com.loop.interview.quickbite.RefundResult.*;
import static com.loop.interview.quickbite.RefundResult.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=24")
class RefundIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("loop_java_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired RefundService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired Operations operations;

    @Test
    @Transactional
    void seededOrdersAndClock() {
        assertEquals(Instant.parse("2026-12-17T14:30:00Z"), clock.instant());
        assertEquals(new REFUNDED(18000), service.requestRefund("C1", "O101", MISSING, 1));
        assertEquals(new REJECTED(ALREADY_PROCESSED), service.requestRefund("C1", "O101", WRONG, 1));
        assertEquals(new REFUNDED(12000), service.requestRefund("C1", "O101", WRONG, 2));
        assertEquals(new REFUNDED(5000), service.requestRefund("C1", "O102", LATE, null));
        assertEquals(new REJECTED(ALREADY_PROCESSED), service.requestRefund("C1", "O102", LATE, null));
        assertEquals(new ESCALATED(26000, Review.CUSTOMER_LIMIT), service.requestRefund("C1", "O102", WRONG, 1));
    }

    @Test
    @Transactional
    void unavailableOrdersAreIndistinguishableAndInvalidClaimsWriteNothing() {
        var unavailable = new REJECTED(ORDER_UNAVAILABLE);
        assertEquals(unavailable, service.requestRefund("C1", "O201", WRONG, 1));
        assertEquals(unavailable, service.requestRefund("C1", "absent", WRONG, 1));
        assertEquals(unavailable, service.requestRefund("absent", "O201", WRONG, 1));
        assertEquals(new REJECTED(NOT_DELIVERED), service.requestRefund("C3", "O301", MISSING, 1));
        assertEquals(new REJECTED(OUTSIDE_WINDOW), service.requestRefund("C1", "O103", WRONG, 1));
        assertEquals(new REJECTED(NOT_LATE), service.requestRefund("C1", "O101", LATE, null));
        assertEquals(new REJECTED(INVALID_TARGET), service.requestRefund("C1", "O101", LATE, 1));
        assertEquals(new REJECTED(INVALID_TARGET), service.requestRefund("C1", "O101", MISSING, null));
        assertEquals(new REJECTED(INVALID_TARGET), service.requestRefund("C1", "O101", WRONG, 3));
        assertEquals(new REJECTED(INVALID_TARGET), service.requestRefund("C1", "O101", null, 1));
        for (String id : List.of("C1", "C2", "C3")) assertEquals(0, claimCount(id));
    }

    @Test
    @Transactional
    void reviewsAreRecordedOnceAndNeverCountAsPayments() {
        assertEquals(new ESCALATED(90000, Review.ORDER_LIMIT), service.requestRefund("C1", "O102", MISSING, 2));
        assertEquals(new REJECTED(ALREADY_PROCESSED), service.requestRefund("C1", "O102", WRONG, 2));
        assertEquals(new ESCALATED(11000, Review.CUSTOMER_LIMIT), service.requestRefund("C2", "O201", WRONG, 2));
        assertEquals(1, claimCount("C1"));
        assertEquals(1, claimCount("C2"));
        assertEquals(2, jdbc.queryForObject("""
            SELECT count(*) FROM claims WHERE customer_id IN (?, ?) AND outcome = 'ESCALATED'
            """, Integer.class, "C1", "C2"));
        assertEquals(new REFUNDED(26000), service.requestRefund("C1", "O102", MISSING, 1));
        assertEquals(new REFUNDED(5000), service.requestRefund("C1", "O102", LATE, null));
        assertEquals(new REFUNDED(18000), service.requestRefund("C1", "O101", WRONG, 1));
    }

    @ParameterizedTest
    @CsvSource({"-1,false", "0,true", "86400,true", "86401,false"})
    @Transactional
    void deliveryWindow(long ageSeconds, boolean eligible) {
        String id = customer(0);
        String order = order(id, ageSeconds, 0, 0, 12345);
        assertEquals(eligible ? new REFUNDED(12345) : new REJECTED(OUTSIDE_WINDOW),
            service.requestRefund(id, order, MISSING, 1));
    }

    @ParameterizedTest
    @CsvSource({"1799,false", "1800,false", "1801,true"})
    @Transactional
    void lateFee(long delaySeconds, boolean eligible) {
        String id = customer(0);
        String order = order(id, 0, delaySeconds, 3987, 12345);
        assertEquals(eligible ? new REFUNDED(3987) : new REJECTED(NOT_LATE),
            service.requestRefund(id, order, LATE, null));
        String free = order(id, 0, 3600, 0, 12345);
        assertEquals(new REJECTED(NO_FEE), service.requestRefund(id, free, LATE, null));
    }

    @ParameterizedTest
    @CsvSource({"0,50000,true", "0,50001,false", "4000,46000,true", "4000,46001,false"})
    @Transactional
    void orderLimitIncludesTheFee(long fee, long price, boolean eligible) {
        String id = customer(0);
        String order = order(id, 0, 3600, fee, price);
        if (fee > 0) assertEquals(new REFUNDED(fee), service.requestRefund(id, order, LATE, null));
        assertEquals(eligible ? new REFUNDED(price) : new ESCALATED(price, Review.ORDER_LIMIT),
            service.requestRefund(id, order, MISSING, 1));
    }

    @Test
    @Transactional
    void bothLimitsApplyToDeliveryFeesToo() {
        String id = customer(3);
        String order = order(id, 0, 3600, 50001, 100);
        assertEquals(new ESCALATED(50001, Review.BOTH), service.requestRefund(id, order, LATE, null));
    }

    @ParameterizedTest
    @CsvSource({"2592000,true", "2592001,false"})
    @Transactional
    void rollingWindowIncludesExactlyThirtyDays(long ageSeconds, boolean counted) {
        String id = customer(2);
        String old = order(id, ageSeconds, 0, 0, 100);
        jdbc.update("""
            INSERT INTO claims (customer_id, order_id, line_id, kind, amount_paise, outcome, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """, id, old, 1, "MISSING", 100, "REFUNDED", clock.instant().minusSeconds(ageSeconds).atOffset(ZoneOffset.UTC));
        String fresh = order(id, 0, 0, 0, 200);
        assertEquals(counted ? new ESCALATED(200, Review.CUSTOMER_LIMIT) : new REFUNDED(200),
            service.requestRefund(id, fresh, WRONG, 1));
    }

    @ParameterizedTest
    @CsvSource({"MISSING,1", "LATE,"})
    @Transactional
    void databaseAlsoPreventsDuplicatesWithoutServiceChecks(RefundPolicy.Kind kind, Integer lineId) {
        assertInstanceOf(REFUNDED.class, service.requestRefund("C1", "O102", kind, lineId));
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("""
            INSERT INTO claims (customer_id, order_id, line_id, kind, amount_paise, outcome, created_at)
            SELECT customer_id, order_id, line_id, kind, amount_paise, outcome, created_at
            FROM claims WHERE order_id = ? AND line_id IS NOT DISTINCT FROM ?
            """, "O102", lineId));
    }

    // These tests need independently committed transactions on the worker threads.
    @Test
    void twentyFourConcurrentRequestsProduceExactlyOnePayment() throws Exception {
        String id = customer(0);
        String order = order(id, 0, 0, 0, 12345);
        double paid = (double) operations.snapshot().get("refund.rupees");
        double refunds = (double) operations.snapshot().get("refunds");
        var results = race(24, i -> service.requestRefund(id, order, i % 2 == 0 ? MISSING : WRONG, 1));
        assertEquals(1, results.stream().filter(new REFUNDED(12345)::equals).count());
        assertEquals(23, results.stream().filter(new REJECTED(ALREADY_PROCESSED)::equals).count());
        assertEquals(1, claimCount(id));
        assertEquals(paid + 123.45, (double) operations.snapshot().get("refund.rupees"), 0.001);
        assertEquals(refunds + 1, (double) operations.snapshot().get("refunds"));
        assertEquals(12345L, jdbc.queryForObject("""
            SELECT amount_paise FROM claims WHERE customer_id = ? AND outcome = 'REFUNDED' AND created_at = ?
            """, Long.class, id, clock.instant().atOffset(ZoneOffset.UTC)));
    }

    @Test
    void simultaneousOrdersShareTheLastAutomaticRefundSlot() throws Exception {
        String id = customer(2);
        var orders = List.of(order(id, 0, 0, 0, 100), order(id, 0, 0, 0, 100));
        var results = race(2, i -> service.requestRefund(id, orders.get(i), WRONG, 1));
        assertTrue(results.contains(new REFUNDED(100)));
        assertTrue(results.contains(new ESCALATED(100, Review.CUSTOMER_LIMIT)));
        assertEquals(2, claimCount(id));
    }

    @Test
    void simultaneousItemsCannotExceedOrderLimit() throws Exception {
        String id = customer(0);
        String order = order(id, 0, 0, 0, 30000, 30000);
        var results = race(2, i -> service.requestRefund(id, order, MISSING, i + 1));
        assertTrue(results.contains(new REFUNDED(30000)));
        assertTrue(results.contains(new ESCALATED(30000, Review.ORDER_LIMIT)));
        assertEquals(2, claimCount(id));
    }

    private List<RefundResult> race(int size, IntFunction<RefundResult> request) throws Exception {
        var start = new CyclicBarrier(size);
        try (var workers = Executors.newFixedThreadPool(size)) {
            var futures = IntStream.range(0, size).mapToObj(i -> workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return request.apply(i);
            })).toList();
            var results = new java.util.ArrayList<RefundResult>();
            for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
            return results;
        }
    }

    private String customer(int prior) {
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO customers (id, name, prior_refund_count) VALUES (?, ?, ?)", id, "Test", prior);
        return id;
    }

    private String order(String customer, long age, long delay, long fee, long... prices) {
        String id = UUID.randomUUID().toString();
        var delivered = clock.instant().minusSeconds(age).atOffset(ZoneOffset.UTC);
        jdbc.update("""
            INSERT INTO orders (id, customer_id, status, promised_at, delivered_at, delivery_fee_paise)
            VALUES (?, ?, ?, ?, ?, ?)
            """, id, customer, "DELIVERED", delivered.minusSeconds(delay), delivered, fee);
        for (int i = 0; i < prices.length; i++) {
            jdbc.update("INSERT INTO order_items (order_id, line_id, name, price_paise) VALUES (?, ?, ?, ?)",
                id, i + 1, "Test item", prices[i]);
        }
        return id;
    }

    private int claimCount(String customer) {
        return jdbc.queryForObject("SELECT count(*) FROM claims WHERE customer_id = ?", Integer.class, customer);
    }
}
