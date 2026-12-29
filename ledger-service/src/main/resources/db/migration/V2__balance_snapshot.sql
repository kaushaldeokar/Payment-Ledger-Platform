-- Balance = snapshot + SUM(entries after snapshot_entry_id). Entries stay the source of truth;
-- the snapshot is a compaction checkpoint that bounds the SUM scan on hot accounts.
ALTER TABLE ledger_accounts ADD COLUMN balance_snapshot NUMERIC(19, 4) DEFAULT 0 NOT NULL;
ALTER TABLE ledger_accounts ADD COLUMN snapshot_entry_id BIGINT DEFAULT 0 NOT NULL;
