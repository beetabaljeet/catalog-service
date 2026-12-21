-- Local profile only: sample products with the same ids and prices the cart service uses.
INSERT INTO catalog_items (id, title, description, category, price, available_quantity, active, created_at, updated_at, version)
VALUES ('cheerios',   'Cheerios',   'Wholegrain oat hoops',        'cereal', 8.43, 100, TRUE, now(), now(), 0),
       ('cornflakes', 'Corn Flakes', 'Toasted flakes of corn',     'cereal', 2.52, 100, TRUE, now(), now(), 0),
       ('frosties',   'Frosties',   'Frosted flakes of corn',      'cereal', 4.99, 100, TRUE, now(), now(), 0),
       ('shreddies',  'Shreddies',  'Wholegrain wheat squares',    'cereal', 4.68, 100, TRUE, now(), now(), 0),
       ('weetabix',   'Weetabix',   'Wholegrain wheat biscuits',   'cereal', 9.98,   3, TRUE, now(), now(), 0)
ON CONFLICT (id) DO NOTHING;
