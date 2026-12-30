-- Synthetic products, loaded only with the "demo" profile.
INSERT INTO products (id, sku, name, price_minor, currency) VALUES
    ('00000000-0000-7000-8000-000000000001', 'MUG-01', 'Stoneware mug', 49900, 'INR'),
    ('00000000-0000-7000-8000-000000000002', 'BAG-01', 'Canvas tote bag', 79950, 'INR'),
    ('00000000-0000-7000-8000-000000000003', 'LMP-01', 'Desk lamp', 249900, 'INR')
ON CONFLICT DO NOTHING;

INSERT INTO stock (product_id, on_hand) VALUES
    ('00000000-0000-7000-8000-000000000001', 100),
    ('00000000-0000-7000-8000-000000000002', 5),
    ('00000000-0000-7000-8000-000000000003', 0)
ON CONFLICT DO NOTHING;
