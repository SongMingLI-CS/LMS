-- Manual/imported and historical batches retain NULL. A purchased line may be posted only once.
ALTER TABLE book_batches
    ADD COLUMN purchase_order_item_id BIGINT NULL,
    ADD CONSTRAINT uk_batch_order_line UNIQUE (purchase_order_item_id),
    ADD CONSTRAINT fk_batch_order_line FOREIGN KEY (purchase_order_item_id) REFERENCES purchase_order_items(id);
