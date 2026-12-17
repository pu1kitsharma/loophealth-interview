CREATE TABLE customers (
    id text PRIMARY KEY,
    name text NOT NULL CHECK (btrim(name) <> ''),
    prior_refund_count integer NOT NULL CHECK (prior_refund_count >= 0)
);

CREATE TABLE orders (
    id text PRIMARY KEY,
    customer_id text NOT NULL REFERENCES customers(id),
    status text NOT NULL,
    promised_at timestamptz NOT NULL,
    delivered_at timestamptz,
    delivery_fee_paise bigint NOT NULL CHECK (delivery_fee_paise >= 0),
    UNIQUE (customer_id, id),
    CHECK ((status = 'DELIVERED' AND delivered_at IS NOT NULL)
        OR (status = 'OUT_FOR_DELIVERY' AND delivered_at IS NULL))
);

CREATE TABLE order_items (
    order_id text REFERENCES orders(id),
    line_id integer CHECK (line_id > 0),
    name text NOT NULL CHECK (btrim(name) <> ''),
    price_paise bigint NOT NULL CHECK (price_paise > 0),
    PRIMARY KEY (order_id, line_id)
);

CREATE TABLE claims (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id text NOT NULL,
    order_id text NOT NULL,
    line_id integer,
    kind text NOT NULL,
    outcome text NOT NULL,
    amount_paise bigint NOT NULL CHECK (amount_paise > 0),
    review_reason text,
    created_at timestamptz NOT NULL,
    FOREIGN KEY (customer_id, order_id) REFERENCES orders(customer_id, id),
    FOREIGN KEY (order_id, line_id) REFERENCES order_items(order_id, line_id),
    -- NULL represents the delivery fee. Two NULLs must conflict too.
    UNIQUE NULLS NOT DISTINCT (order_id, line_id),
    CHECK ((kind IN ('MISSING', 'WRONG') AND line_id IS NOT NULL)
        OR (kind = 'LATE' AND line_id IS NULL)),
    CHECK ((outcome = 'REFUNDED' AND amount_paise <= 50000 AND review_reason IS NULL)
        OR (outcome = 'ESCALATED' AND review_reason IS NOT NULL
            AND review_reason IN ('ORDER_LIMIT', 'CUSTOMER_LIMIT', 'BOTH')))
);

CREATE INDEX refunded_by_customer ON claims (customer_id, created_at) WHERE outcome = 'REFUNDED';
