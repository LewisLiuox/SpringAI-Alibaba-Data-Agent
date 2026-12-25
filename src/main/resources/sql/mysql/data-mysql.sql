-- 与 data-h2.sql 保持 1:1 一致的示例数据，用于 H2 与 MySQL 8 双引擎结果对账
INSERT INTO products (id, goods_name, catalog_price) VALUES
    (1, 'Apple', 5.50),
    (2, 'Banana', 3.20),
    (3, 'Orange', 6.00);

INSERT INTO orders (id, order_date, status) VALUES
    (1, '2026-12-01', 'COMPLETED'),
    (2, '2026-12-05', 'COMPLETED'),
    (3, '2026-12-09', 'COMPLETED'),
    (4, '2026-12-06', 'CANCELLED'),
    (5, '2026-12-10', 'COMPLETED');

INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES
    (1, 1, 2, 5.50),
    (2, 2, 4, 3.20),
    (3, 1, 3, 5.50),
    (4, 2, 5, 3.20),
    (5, 3, 1, 6.00);

INSERT INTO preset_query (title, default_status, default_sort_by, sort_order, is_active) VALUES
    ('Completed Sales by Count', 'COMPLETED', 'COUNT', 1, TRUE),
    ('Cancelled Sales by Amount', 'CANCELLED', 'AMOUNT', 2, TRUE);
