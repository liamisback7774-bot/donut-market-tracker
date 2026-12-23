CREATE TABLE IF NOT EXISTS sales (
    id           BIGSERIAL PRIMARY KEY,
    source       TEXT NOT NULL CHECK (source IN ('official','player')),
    dedup_key    TEXT NOT NULL UNIQUE,
    item_id      TEXT NOT NULL,
    quantity     BIGINT NOT NULL CHECK (quantity > 0),
    total_price  NUMERIC(20,2) NOT NULL CHECK (total_price > 0),
    sold_at      BIGINT NOT NULL,              -- epoch milliseconds
    variant      TEXT NOT NULL CHECK (variant IN ('plain','modified','unknown')),
    approximate  BOOLEAN NOT NULL DEFAULT FALSE,
    buyer        TEXT,
    seller       TEXT,
    has_buy      BOOLEAN NOT NULL DEFAULT FALSE,
    has_sell     BOOLEAN NOT NULL DEFAULT FALSE,
    reporter     TEXT,
    raw          JSONB,
    ingested_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS sales_item_time ON sales (item_id, sold_at DESC);
CREATE INDEX IF NOT EXISTS sales_time ON sales (sold_at DESC);

-- report_id of every accepted player report, so retries are harmless
CREATE TABLE IF NOT EXISTS report_ids (
    reporter  TEXT NOT NULL,
    report_id TEXT NOT NULL,
    PRIMARY KEY (reporter, report_id)
);

CREATE TABLE IF NOT EXISTS collector_state (
    id            INT PRIMARY KEY CHECK (id = 1),
    last_success  BIGINT,
    last_error    TEXT,
    possible_gaps BIGINT NOT NULL DEFAULT 0,
    last_gap_at   BIGINT
);
INSERT INTO collector_state (id) VALUES (1) ON CONFLICT DO NOTHING;
