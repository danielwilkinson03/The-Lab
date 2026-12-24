-- Changes Claude suggested, until the phone says what became of them, and after that so Claude can look back.
-- `change` is the change exactly as the app reads it (docs/SYNC_FORMAT.md, "Proposals").
CREATE TABLE proposals (
  id TEXT PRIMARY KEY,
  type TEXT NOT NULL,           -- the kind of record it would add, so switching a kind off can delete it
  change TEXT NOT NULL,
  reason TEXT NOT NULL,
  base_rev INTEGER,             -- the rev of what it replaces; NULL for something new
  at TEXT NOT NULL,             -- when it was suggested, in the phone's local time
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'waiting',
  decided_at TEXT
) WITHOUT ROWID;
CREATE INDEX proposals_by_time ON proposals (created_at);
