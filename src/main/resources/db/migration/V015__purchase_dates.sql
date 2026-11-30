CREATE TABLE purchase_order_dates (
 purchase_order_id INTEGER PRIMARY KEY REFERENCES purchase_orders(id),
 expected_date TEXT NOT NULL CHECK(length(expected_date)=10)
) STRICT;
