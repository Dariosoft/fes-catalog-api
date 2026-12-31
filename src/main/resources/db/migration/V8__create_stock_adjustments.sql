CREATE TABLE stock_adjustments (
    command_id UUID PRIMARY KEY,
    order_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('APPLIED', 'REJECTED')),
    reason VARCHAR(30) NULL CHECK (reason IN (
        'OUT_OF_STOCK',
        'PRODUCT_NOT_FOUND',
        'PRODUCT_NOT_AVAILABLE',
        'INVALID_QUANTITY',
        'INVALID_ORDER'
    )),
    processed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT stock_adjustments_result_check CHECK (
        (status = 'APPLIED' AND reason IS NULL)
        OR
        (status = 'REJECTED' AND reason IS NOT NULL)
    )
);

CREATE INDEX stock_adjustments_order_id_idx
    ON stock_adjustments (order_id);

CREATE TABLE stock_adjustment_items (
    command_id UUID NOT NULL REFERENCES stock_adjustments (command_id) ON DELETE CASCADE,
    product_id UUID NOT NULL,
    delta INTEGER NOT NULL,
    outcome VARCHAR(20) NOT NULL CHECK (outcome IN ('APPLIED', 'REJECTED')),
    reason VARCHAR(30) NULL CHECK (reason IN (
        'OUT_OF_STOCK',
        'PRODUCT_NOT_FOUND',
        'PRODUCT_NOT_AVAILABLE',
        'INVALID_QUANTITY',
        'INVALID_ORDER'
    )),
    PRIMARY KEY (command_id, product_id),
    CONSTRAINT stock_adjustment_items_result_check CHECK (
        (outcome = 'APPLIED' AND reason IS NULL)
        OR
        (outcome = 'REJECTED' AND reason IS NOT NULL)
    )
);
