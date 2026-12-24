-- Stable queue order, per-reader quota and expiry cursor. All existing rows remain intact.
CREATE INDEX idx_loan_queue ON borrow_records (book_id, status, borrow_time, id);
CREATE INDEX idx_loan_reader_status ON borrow_records (user_id, status, book_id, id);
CREATE INDEX idx_pickup_expiry ON borrow_records (status, reservation_expiry_date, id);
