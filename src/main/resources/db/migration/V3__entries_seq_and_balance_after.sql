-- Spec 002: statement ordering key and running balance on entries.
--
-- seq orders an account's statement. It is monotonic PER ACCOUNT only because entries are
-- inserted while holding the account's row lock until commit (ADR-0003, spec 002 rule 2).
-- Keep the default CACHE 1: a per-session sequence cache would hand out out-of-order values
-- across connections. Gaps (from rolled-back inserts) are harmless for keyset pagination.
--
-- balance_after is the account's balance right after the entry. The transfer writes it in the
-- same transaction and under the same lock as accounts.balance; it is never computed at read time.
ALTER TABLE entries
    ADD COLUMN seq           BIGINT GENERATED ALWAYS AS IDENTITY, -- fills existing rows, in scan order
    ADD COLUMN balance_after BIGINT;

ALTER TABLE entries ADD CONSTRAINT entries_seq_uq UNIQUE (seq);

-- Backfill: running balance per account in seq order. The only UPDATE ever run on entries.
UPDATE entries e
SET balance_after = r.running
FROM (SELECT id,
             SUM(amount) OVER (PARTITION BY account_id ORDER BY seq
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS running
      FROM entries) r
WHERE e.id = r.id;

ALTER TABLE entries ALTER COLUMN balance_after SET NOT NULL;

CREATE INDEX entries_account_seq_idx ON entries (account_id, seq);

-- Guard: I4 must hold right after the backfill. It fails only if existing data violates I1.
DO $$
BEGIN
    IF EXISTS (SELECT 1
               FROM accounts a
               LEFT JOIN LATERAL (SELECT balance_after
                                  FROM entries
                                  WHERE account_id = a.id
                                  ORDER BY seq DESC
                                  LIMIT 1) last_entry ON true
               WHERE a.balance <> COALESCE(last_entry.balance_after, 0)) THEN
        RAISE EXCEPTION 'V3 backfill: latest balance_after differs from accounts.balance (I1 is violated)';
    END IF;
END $$;
