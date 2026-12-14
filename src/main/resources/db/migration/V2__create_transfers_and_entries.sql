ALTER TABLE accounts
    ADD COLUMN balance BIGINT  NOT NULL DEFAULT 0,
    ADD COLUMN system  BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT accounts_no_overdraft CHECK (system OR balance >= 0);

CREATE TABLE transfers (
    id              UUID        PRIMARY KEY,
    idempotency_key UUID        NOT NULL,
    request_hash    CHAR(64)    NOT NULL, -- SHA-256, hex
    from_account_id UUID        NOT NULL,
    to_account_id   UUID        NOT NULL,
    amount          BIGINT      NOT NULL CHECK (amount > 0),
    currency        CHAR(3)     NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT transfers_idempotency_key_uq UNIQUE (idempotency_key),
    -- Deferred: a missing account is detected in Java (404), not by this insert.
    CONSTRAINT transfers_from_account_fk FOREIGN KEY (from_account_id)
        REFERENCES accounts (id) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT transfers_to_account_fk FOREIGN KEY (to_account_id)
        REFERENCES accounts (id) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE entries (
    id          UUID        PRIMARY KEY,
    transfer_id UUID        NOT NULL REFERENCES transfers (id),
    account_id  UUID        NOT NULL REFERENCES accounts (id),
    amount      BIGINT      NOT NULL CHECK (amount <> 0), -- negative = debit, positive = credit
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
