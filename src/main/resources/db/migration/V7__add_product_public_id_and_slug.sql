ALTER TABLE products
    ADD COLUMN public_id VARCHAR(12) NULL,
    ADD COLUMN slug VARCHAR(200) NULL;

DO $$
DECLARE
    product_row RECORD;
    alphabet CONSTANT TEXT := '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';
    candidate TEXT;
    slug_value TEXT;
BEGIN
    FOR product_row IN SELECT id, name FROM products ORDER BY created_at, id LOOP
        LOOP
            candidate := '';
            FOR i IN 1..12 LOOP
                candidate := candidate || substr(alphabet, floor(random() * 62)::int + 1, 1);
            END LOOP;
            EXIT WHEN NOT EXISTS (SELECT 1 FROM products WHERE public_id = candidate);
        END LOOP;

        slug_value := lower(coalesce(product_row.name, ''));
        slug_value := translate(slug_value,
            'áàâäãéèêëíìîïóòôöõúùûüñçýÿ',
            'aaaaaeeeeiiiiooooouuuuncyy');
        slug_value := regexp_replace(slug_value, '[^a-z0-9]+', '-', 'g');
        slug_value := trim(both '-' from slug_value);
        slug_value := substr(slug_value, 1, 200);
        slug_value := rtrim(slug_value, '-');
        IF slug_value IS NULL OR slug_value = '' THEN
            slug_value := 'producto';
        END IF;

        UPDATE products
        SET public_id = candidate,
            slug = slug_value
        WHERE id = product_row.id;
    END LOOP;
END $$;

ALTER TABLE products
    ALTER COLUMN public_id SET NOT NULL,
    ALTER COLUMN slug SET NOT NULL,
    ADD CONSTRAINT products_public_id_format_check
        CHECK (public_id ~ '^[0-9A-Za-z]{12}$'),
    ADD CONSTRAINT products_slug_not_empty_check
        CHECK (slug <> '');

CREATE UNIQUE INDEX products_public_id_unique_idx ON products (public_id);
