CREATE TABLE accounts (
    id         UUID         PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    currency   CHAR(3)      NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now()
);
