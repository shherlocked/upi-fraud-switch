-- Accounts, the transactions that move money between them, and the double-entry ledger.
CREATE TABLE accounts (
    id             UUID           PRIMARY KEY,
    account_number VARCHAR(34)    NOT NULL UNIQUE,
    holder_name    VARCHAR(255)   NOT NULL,
    balance        NUMERIC(19, 2) NOT NULL CHECK (balance >= 0),
    currency       VARCHAR(3)     NOT NULL DEFAULT 'INR',
    status         VARCHAR(20)    NOT NULL DEFAULT 'ACTIVE',
    version        BIGINT         NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE TABLE transactions (
    id               UUID           PRIMARY KEY,
    idempotency_key  VARCHAR(255)   NOT NULL UNIQUE,
    from_account_id  UUID           NOT NULL REFERENCES accounts (id),
    to_account_id    UUID           NOT NULL REFERENCES accounts (id),
    amount           NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    status           VARCHAR(20)    NOT NULL DEFAULT 'PENDING'
                     CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    failure_reason   VARCHAR(255),
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now()
);

-- One row per account movement, so a transfer produces a DEBIT and a CREDIT entry.
CREATE TABLE ledger_entries (
    id            UUID           PRIMARY KEY,
    transaction_id UUID          NOT NULL REFERENCES transactions (id),
    account_id    UUID           NOT NULL REFERENCES accounts (id),
    direction     VARCHAR(10)    NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount        NUMERIC(19, 2) NOT NULL CHECK (amount > 0),
    balance_after NUMERIC(19, 2) NOT NULL CHECK (balance_after >= 0),
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX idx_transactions_from_account_id ON transactions (from_account_id);
CREATE INDEX idx_transactions_to_account_id ON transactions (to_account_id);
CREATE INDEX idx_ledger_entries_account_id ON ledger_entries (account_id);
