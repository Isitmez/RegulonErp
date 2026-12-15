CREATE TABLE shipment_packing (
 shipment_id INTEGER PRIMARY KEY REFERENCES shipments(id),
 pieces_per_carton INTEGER NOT NULL CHECK(pieces_per_carton BETWEEN 1 AND 10000),
 gross_weight_g INTEGER CHECK(gross_weight_g IS NULL OR gross_weight_g BETWEEN 1 AND 1000000000),
 net_weight_g INTEGER CHECK(net_weight_g IS NULL OR net_weight_g BETWEEN 1 AND 1000000000),
 carrier TEXT CHECK(carrier IS NULL OR length(trim(carrier)) BETWEEN 1 AND 120),
 tracking TEXT CHECK(tracking IS NULL OR length(trim(tracking)) BETWEEN 1 AND 120)
) STRICT;
