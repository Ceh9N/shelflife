-- Blocking batches and writing units off. Both are kept as records that never change.

ALTER TABLE batch ADD COLUMN blocked_reason text
    CONSTRAINT batch_blocked_reason_known CHECK (blocked_reason IN ('damaged', 'recall', 'quality_hold'));

-- Every block and unblock, oldest first. batch.blocked_reason is the current state.
CREATE TABLE batch_block (
    id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id bigint      NOT NULL REFERENCES batch (id),
    blocked  boolean     NOT NULL,
    reason   text        CONSTRAINT batch_block_reason_known CHECK (reason IN ('damaged', 'recall', 'quality_hold')),
    at       timestamptz NOT NULL,
    CONSTRAINT batch_block_reason_when_blocked CHECK ((reason IS NOT NULL) = blocked)
);

CREATE INDEX batch_block_batch ON batch_block (batch_id, id);

CREATE TABLE write_off (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id       bigint      NOT NULL REFERENCES batch (id),
    units          integer     NOT NULL CONSTRAINT write_off_units_range CHECK (units BETWEEN 1 AND 1000000),
    reason         text        NOT NULL CONSTRAINT write_off_reason_known CHECK (reason IN ('expired', 'damaged', 'recall')),
    written_off_at timestamptz NOT NULL,
    -- The warehouse's date at the time. The report groups by it.
    warehouse_day  date        NOT NULL
);

CREATE INDEX write_off_day ON write_off (warehouse_day, id);

CREATE TRIGGER batch_block_append_only BEFORE UPDATE OR DELETE ON batch_block
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER write_off_append_only BEFORE UPDATE OR DELETE ON write_off
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
