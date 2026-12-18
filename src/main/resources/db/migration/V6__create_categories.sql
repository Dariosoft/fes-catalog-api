CREATE TABLE categories (
    id UUID PRIMARY KEY,
    owner_account_id UUID NOT NULL,
    name VARCHAR(30) NOT NULL,
    sort_order INTEGER NOT NULL,
    background_color VARCHAR(7) NULL,
    border_color VARCHAR(7) NULL,
    background_color_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    border_color_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX categories_owner_account_id_idx ON categories (owner_account_id);

CREATE UNIQUE INDEX categories_owner_account_id_lower_name_idx
    ON categories (owner_account_id, lower(name));

ALTER TABLE products
    ADD COLUMN category_id UUID NULL REFERENCES categories (id) ON DELETE SET NULL;

CREATE INDEX products_category_id_idx ON products (category_id);
