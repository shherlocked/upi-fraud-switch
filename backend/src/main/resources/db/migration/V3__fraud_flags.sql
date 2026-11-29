-- Flags raised by the rule-based fraud engine. Purely advisory: they never block a transfer.
CREATE TABLE fraud_flags (
    id             UUID         PRIMARY KEY,
    transaction_id UUID         NOT NULL REFERENCES transactions (id),
    rule_code      VARCHAR(50)  NOT NULL,
    severity       VARCHAR(10)  NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    reason         VARCHAR(500) NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_fraud_flags_transaction_id ON fraud_flags (transaction_id);
CREATE INDEX idx_fraud_flags_created_at ON fraud_flags (created_at);
