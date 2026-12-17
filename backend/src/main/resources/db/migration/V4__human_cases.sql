CREATE TABLE human_cases (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id text NOT NULL REFERENCES customers(id),
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 300),
    created_at timestamptz NOT NULL
);
