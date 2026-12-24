-- One row: who is connected, which kinds of data are on, and how far the copy has got.
CREATE TABLE state (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  pairing_id TEXT,              -- changes on every setup; access given under an older one stops working
  key_hash TEXT,                -- SHA-256 of the phone's key
  used_code_hash TEXT,          -- SHA-256 of the setup code last used, so it can't be used twice
  disconnected_key_hash TEXT,   -- lets a phone repeat "disconnect" safely when the first answer got lost
  nutrition_on INTEGER NOT NULL DEFAULT 0,
  weight_on INTEGER NOT NULL DEFAULT 0,
  goals_on INTEGER NOT NULL DEFAULT 0,
  utc_offset_minutes INTEGER NOT NULL DEFAULT 0,
  synced_rev INTEGER,           -- NULL means only a full sync will do
  complete INTEGER NOT NULL DEFAULT 0, -- 1 only while the copy holds everything up to data_as_of
  data_as_of TEXT,              -- start time of the last sync that finished
  last_sync_id TEXT,
  sync_id TEXT,                 -- the sync that is running, if any
  sync_from_rev INTEGER,
  sync_to_rev INTEGER,
  sync_started_at TEXT,
  sync_utc_offset_minutes INTEGER,
  parts_received INTEGER NOT NULL DEFAULT 0,
  sync_last_rev INTEGER,        -- the last record received, where an interrupted sync carries on
  sync_last_kind TEXT,
  sync_last_id TEXT
);
INSERT INTO state (id) VALUES (1);

-- The copy. `data` is the record exactly as described in docs/SYNC_FORMAT.md.
CREATE TABLE records (
  kind TEXT NOT NULL,
  id TEXT NOT NULL,
  rev INTEGER NOT NULL,
  day TEXT NOT NULL,
  sort_at TEXT NOT NULL,
  search TEXT NOT NULL,
  data TEXT NOT NULL,
  PRIMARY KEY (kind, id)
) WITHOUT ROWID;
CREATE INDEX records_by_day ON records (kind, day);

-- At most one sign-in code for Claude at a time.
CREATE TABLE sign_in_code (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  code_hash TEXT NOT NULL,
  pairing_id TEXT NOT NULL,
  expires_at INTEGER NOT NULL,
  tries INTEGER NOT NULL DEFAULT 0
);
