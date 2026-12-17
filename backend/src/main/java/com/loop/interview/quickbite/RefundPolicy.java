package com.loop.interview.quickbite;

import java.time.Duration;
import java.time.Instant;
import static com.loop.interview.quickbite.RefundResult.*;
import static com.loop.interview.quickbite.RefundResult.Reason.*;

public final class RefundPolicy {
    public enum Kind { MISSING, WRONG, LATE }

    record Order(Instant promised, Instant delivered, long feePaise, Long itemPaise) {}
    record History(boolean claimed, long refundedPaise, long recentCount) {}

    private RefundPolicy() {}

    static RefundResult decide(Instant at, Order order, Kind kind, Integer lineId, History history) {
        // The schema requires a delivery timestamp exactly when status is DELIVERED.
        if (order.delivered() == null) return new REJECTED(NOT_DELIVERED);
        Duration age = Duration.between(order.delivered(), at);
        if (age.isNegative() || age.compareTo(Duration.ofHours(24)) > 0)
            return new REJECTED(OUTSIDE_WINDOW);

        if (kind == null) return new REJECTED(INVALID_TARGET);
        long amount;
        if (kind == Kind.LATE) {
            if (lineId != null) return new REJECTED(INVALID_TARGET);
            if (Duration.between(order.promised(), order.delivered()).compareTo(Duration.ofMinutes(30)) <= 0)
                return new REJECTED(NOT_LATE);
            if (order.feePaise() == 0) return new REJECTED(NO_FEE);
            amount = order.feePaise();
        } else {
            if (order.itemPaise() == null) return new REJECTED(INVALID_TARGET);
            amount = order.itemPaise();
        }

        if (history.claimed()) return new REJECTED(ALREADY_PROCESSED);
        boolean overLimit = amount > 50_000 - history.refundedPaise();
        boolean frequent = history.recentCount() >= 3;
        if (overLimit && frequent) return new ESCALATED(amount, Review.BOTH);
        if (overLimit) return new ESCALATED(amount, Review.ORDER_LIMIT);
        if (frequent) return new ESCALATED(amount, Review.CUSTOMER_LIMIT);
        return new REFUNDED(amount);
    }
}
