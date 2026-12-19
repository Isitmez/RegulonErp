CREATE TABLE product_photos (
    product_id BIGINT PRIMARY KEY REFERENCES products(id) ON DELETE CASCADE,
    photo TEXT NOT NULL
);
