CREATE TABLE llm_daily_spend (
    day date PRIMARY KEY,
    rupees numeric NOT NULL CHECK (rupees >= 0)
);

-- Replace the V2 outcome check, retaining the payout ceiling.
ALTER TABLE claims DROP CONSTRAINT claims_check1,
    ADD CONSTRAINT claim_outcome CHECK (
        (outcome = 'REFUNDED' AND amount_paise <= 50000 AND review_reason IS NULL)
        OR (outcome = 'ESCALATED' AND review_reason IS NOT NULL
            AND review_reason IN ('ORDER_LIMIT', 'CUSTOMER_LIMIT', 'BOTH', 'MANUAL_REVIEW'))
    );
