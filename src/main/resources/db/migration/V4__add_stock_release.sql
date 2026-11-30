ALTER TABLE stock_reservations ADD COLUMN released_at TIMESTAMPTZ NULL;

ALTER TABLE stock_reservations DROP CONSTRAINT stock_reservations_result_check;

ALTER TABLE stock_reservations ADD CONSTRAINT stock_reservations_result_check CHECK (
    (status = 'RESERVED' AND reason IS NULL
        AND reserved_at IS NOT NULL AND rejected_at IS NULL AND released_at IS NULL)
    OR
    (status = 'REJECTED' AND reason IS NOT NULL
        AND rejected_at IS NOT NULL AND reserved_at IS NULL AND released_at IS NULL)
    OR
    (status = 'RELEASED' AND reason IS NULL
        AND reserved_at IS NOT NULL AND rejected_at IS NULL AND released_at IS NOT NULL)
);
