-- Batches of stock and the picks taken from them. The checks repeat the API's input rules,
-- so a bug or a manual change cannot store what the API would refuse.

CREATE TABLE batch (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sku         text        NOT NULL CONSTRAINT batch_sku_format CHECK (sku ~ '^[A-Z0-9][A-Z0-9-]{0,39}$'),
    lot         text        NOT NULL CONSTRAINT batch_lot_format CHECK (lot ~ '^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$'),
    -- The last day the goods may be used, in the warehouse's calendar.
    expires_on  date        NOT NULL,
    received_at timestamptz NOT NULL,
    received    integer     NOT NULL CONSTRAINT batch_received_range CHECK (received BETWEEN 1 AND 1000000),
    units_left  integer     NOT NULL,
    CONSTRAINT batch_units_left_range CHECK (units_left BETWEEN 0 AND received)
);

-- Picking reads a product's batches with units left in FEFO order.
CREATE INDEX batch_pick_order ON batch (sku, expires_on, received_at, id) WHERE units_left > 0;

CREATE TABLE pick (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sku           text        NOT NULL CONSTRAINT pick_sku_format CHECK (sku ~ '^[A-Z0-9][A-Z0-9-]{0,39}$'),
    units         integer     NOT NULL CONSTRAINT pick_units_range CHECK (units BETWEEN 1 AND 1000000),
    picked_at     timestamptz NOT NULL,
    -- The warehouse's date at the time, which decided which batches had expired.
    warehouse_day date        NOT NULL
);

CREATE TABLE pick_line (
    pick_id  bigint   NOT NULL REFERENCES pick (id),
    batch_id bigint   NOT NULL REFERENCES batch (id),
    position smallint NOT NULL CONSTRAINT pick_line_position_range CHECK (position >= 1),
    units    integer  NOT NULL CONSTRAINT pick_line_units_range CHECK (units >= 1),
    PRIMARY KEY (pick_id, batch_id),
    UNIQUE (pick_id, position)
);

CREATE INDEX pick_line_batch ON pick_line (batch_id);

-- A pick records what left the shelf. It is never changed or removed.
CREATE FUNCTION refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'rows in % are never changed or removed', TG_TABLE_NAME;
END
$$;

CREATE TRIGGER pick_append_only BEFORE UPDATE OR DELETE ON pick
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
CREATE TRIGGER pick_line_append_only BEFORE UPDATE OR DELETE ON pick_line
    FOR EACH ROW EXECUTE FUNCTION refuse_change();
