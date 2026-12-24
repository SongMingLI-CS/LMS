-- MySQL 8.0.16+ enforces CHECK constraints. Invalid historical rows must be
-- reconciled against circulation records before applying this migration.
ALTER TABLE books ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE borrow_records ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
ALTER TABLE books
    ADD CONSTRAINT chk_books_inventory
    CHECK (stock >= 0 AND available >= 0 AND available <= stock);
