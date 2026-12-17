package com.loop.interview.quickbite;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.loop.interview.quickbite.RefundPolicy.*;
import static com.loop.interview.quickbite.RefundResult.*;

@Service
public class RefundService {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    private final Safety safety;
    private final Operations operations;

    public RefundService(JdbcTemplate jdbc, Clock clock, Safety safety, Operations operations) {
        this.safety = safety;
        this.operations = operations;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public RefundResult requestRefund(String customerId, String orderId, Kind kind, Integer lineId) {
        var result = decideAndRecord(customerId, orderId, kind, lineId);
        operations.decision(result);
        return result;
    }

    private RefundResult decideAndRecord(String customerId, String orderId, Kind kind, Integer lineId) {
        // Serialize even different orders for the same customer's rolling limit.
        var counts = jdbc.queryForList(
            "SELECT prior_refund_count FROM customers WHERE id = ? FOR UPDATE", Integer.class, customerId);
        if (counts.isEmpty()) return new REJECTED(Reason.ORDER_UNAVAILABLE);

        var orders = jdbc.query("""
            SELECT o.promised_at, o.delivered_at, o.delivery_fee_paise, i.price_paise
            FROM orders o LEFT JOIN order_items i ON i.order_id = o.id AND i.line_id = ?
            WHERE o.customer_id = ? AND o.id = ? FOR UPDATE OF o
            """, (rs, row) -> {
                var delivered = rs.getObject("delivered_at", OffsetDateTime.class);
                return new Order(rs.getObject("promised_at", OffsetDateTime.class).toInstant(),
                    delivered == null ? null : delivered.toInstant(),
                    rs.getLong("delivery_fee_paise"), rs.getObject("price_paise", Long.class));
            }, lineId, customerId, orderId);
        if (orders.isEmpty()) return new REJECTED(Reason.ORDER_UNAVAILABLE);

        Instant at = clock.instant();
        var history = history(customerId, orderId, lineId, counts.getFirst(), at);
        var order = orders.getFirst();
        RefundResult result = RefundPolicy.decide(at, order, kind, lineId, history);
        // Even expired claims go to review during a freeze. Never bypass ownership or target uniqueness.
        if (safety.manualReview() && kind != null && !history.claimed()) {
            if (kind == Kind.LATE && lineId == null && order.feePaise() > 0)
                result = new ESCALATED(order.feePaise(), Review.MANUAL_REVIEW);
            if (kind != Kind.LATE && order.itemPaise() != null)
                result = new ESCALATED(order.itemPaise(), Review.MANUAL_REVIEW);
        }
        if (result instanceof REJECTED) return result;

        long amount;
        Review review = null;
        if (result instanceof ESCALATED escalation) {
            amount = escalation.amountPaise();
            review = escalation.reason();
        } else {
            amount = ((REFUNDED) result).amountPaise();
        }
        int inserted = jdbc.update("""
            INSERT INTO claims (customer_id, order_id, line_id, kind, amount_paise, outcome, review_reason, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (order_id, line_id) DO NOTHING
            """, customerId, orderId, lineId, kind.name(), amount,
            review == null ? "REFUNDED" : "ESCALATED", review == null ? null : review.name(),
            at.atOffset(ZoneOffset.UTC));
        return inserted == 1 ? result : new REJECTED(Reason.ALREADY_PROCESSED);
    }

    private History history(String customerId, String orderId, Integer lineId, int priorCount, Instant at) {
        return jdbc.queryForObject("""
            SELECT count(*) FILTER (WHERE order_id = ? AND line_id IS NOT DISTINCT FROM ?) > 0 AS claimed,
                   coalesce(sum(amount_paise) FILTER (WHERE order_id = ? AND outcome = 'REFUNDED'), 0) AS paid,
                   count(*) FILTER (WHERE outcome = 'REFUNDED' AND created_at BETWEEN ? AND ?) AS recent
            FROM claims WHERE customer_id = ?
            """, (rs, row) -> new History(rs.getBoolean("claimed"), rs.getLong("paid"),
                priorCount + rs.getLong("recent")), orderId, lineId, orderId,
            at.minus(Duration.ofDays(30)).atOffset(ZoneOffset.UTC), at.atOffset(ZoneOffset.UTC), customerId);
    }
}
