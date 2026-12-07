-- Keep the V1 demo codes (and all stall IDs / review foreign keys) intact.
-- Official short codes have a separate namespace, even if a demo used the same code.
ALTER TABLE xsz_canteens ALTER COLUMN short_code DROP NOT NULL;
ALTER TABLE xsz_canteens ADD COLUMN real_short_code VARCHAR(8) UNIQUE;
ALTER TABLE xsz_stalls ALTER COLUMN index_code DROP NOT NULL;

CREATE TABLE xsz_canteen_floors (
    id VARCHAR(64) PRIMARY KEY,
    canteen_id VARCHAR(24) NOT NULL REFERENCES xsz_canteens(id),
    floor_number INTEGER NOT NULL CHECK (floor_number > 0),
    name VARCHAR(40) NOT NULL,
    UNIQUE (canteen_id, floor_number),
    UNIQUE (canteen_id, floor_number, id)
);

-- NULL for old/demo rows. The composite key prevents a stall from referencing
-- a floor belonging to another canteen or a different client-visible number.
ALTER TABLE xsz_stalls ADD COLUMN floor_id VARCHAR(64);
ALTER TABLE xsz_stalls ADD CONSTRAINT xsz_stalls_catalog_floor_fk
    FOREIGN KEY (canteen_id, floor, floor_id)
    REFERENCES xsz_canteen_floors(canteen_id, floor_number, id);

CREATE TABLE xsz_catalog_import_lock (id INTEGER PRIMARY KEY CHECK (id = 1));
INSERT INTO xsz_catalog_import_lock (id) VALUES (1);
