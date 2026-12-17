package com.loop.interview.quickbite;

public sealed interface RefundResult {
    enum Review { ORDER_LIMIT, CUSTOMER_LIMIT, BOTH, MANUAL_REVIEW }
    enum Reason { ORDER_UNAVAILABLE, NOT_DELIVERED, OUTSIDE_WINDOW, INVALID_TARGET,
                  NOT_LATE, NO_FEE, ALREADY_PROCESSED }

    record REFUNDED(long amountPaise) implements RefundResult {}
    record ESCALATED(long amountPaise, Review reason) implements RefundResult {}
    record REJECTED(Reason reason) implements RefundResult {}
}
