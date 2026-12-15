CREATE TABLE colors (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 80),
 pantone TEXT CHECK(pantone IS NULL OR length(trim(pantone)) BETWEEN 1 AND 40),
 hex TEXT CHECK(hex IS NULL OR (length(hex)=7 AND substr(hex,1,1)='#'))
) STRICT;
-- @statement
CREATE TABLE size_sets (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200)
) STRICT;
-- @statement
CREATE TABLE size_set_sizes (
 size_set_id INTEGER NOT NULL REFERENCES size_sets(id),
 position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 30),
 label TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(label)) BETWEEN 1 AND 20),
 PRIMARY KEY(size_set_id,position),
 UNIQUE(size_set_id,label)
) STRICT;
-- @statement
CREATE TABLE material_specs (
 material_id INTEGER PRIMARY KEY REFERENCES materials(id),
 category TEXT NOT NULL CHECK(category IN ('FABRIC','TRIM','THREAD','LABEL','PACKAGING','OTHER')),
 construction TEXT CHECK(construction IS NULL OR construction IN ('KNIT','WOVEN','NON_WOVEN')),
 structure TEXT CHECK(structure IS NULL OR length(trim(structure)) BETWEEN 1 AND 80),
 gsm INTEGER CHECK(gsm IS NULL OR gsm BETWEEN 20 AND 1500),
 width_mm INTEGER CHECK(width_mm IS NULL OR width_mm BETWEEN 100 AND 4000),
 shrink_length_pm INTEGER CHECK(shrink_length_pm IS NULL OR shrink_length_pm BETWEEN 0 AND 300),
 shrink_width_pm INTEGER CHECK(shrink_width_pm IS NULL OR shrink_width_pm BETWEEN 0 AND 300),
 color_reference TEXT CHECK(color_reference IS NULL OR length(trim(color_reference)) BETWEEN 1 AND 80),
 notes TEXT CHECK(notes IS NULL OR length(notes) <= 2000),
 CHECK(category='FABRIC' OR (construction IS NULL AND gsm IS NULL AND width_mm IS NULL))
) STRICT;
-- @statement
CREATE TABLE material_compositions (
 material_id INTEGER NOT NULL REFERENCES material_specs(material_id),
 fiber TEXT NOT NULL CHECK(fiber IN ('COTTON','ORGANIC_COTTON','POLYESTER','RECYCLED_POLYESTER','ELASTANE','VISCOSE','MODAL','LINEN','WOOL','ACRYLIC','NYLON','OTHER')),
 percent INTEGER NOT NULL CHECK(percent BETWEEN 1 AND 100),
 PRIMARY KEY(material_id,fiber)
) STRICT;
-- @statement
CREATE TABLE product_specs (
 product_id INTEGER PRIMARY KEY REFERENCES products(id),
 garment_type TEXT NOT NULL CHECK(garment_type IN ('T_SHIRT','POLO','SWEATSHIRT','HOODIE','SHIRT','BLOUSE','DRESS','SKIRT','TROUSERS','SHORTS','JACKET','OTHER')),
 target_group TEXT NOT NULL CHECK(target_group IN ('WOMEN','MEN','UNISEX','GIRLS','BOYS','BABY')),
 fit TEXT CHECK(fit IS NULL OR fit IN ('SLIM','REGULAR','RELAXED','OVERSIZE')),
 neckline TEXT CHECK(neckline IS NULL OR neckline IN ('CREW','V_NECK','POLO_COLLAR','SHIRT_COLLAR','HOODED','MOCK_NECK','BOAT','NONE')),
 sleeve TEXT CHECK(sleeve IS NULL OR sleeve IN ('SLEEVELESS','SHORT','THREE_QUARTER','LONG')),
 main_fabric_id INTEGER REFERENCES materials(id),
 size_set_id INTEGER REFERENCES size_sets(id),
 season TEXT CHECK(season IS NULL OR length(trim(season)) BETWEEN 1 AND 100),
 description TEXT CHECK(description IS NULL OR length(description) <= 2000),
 care TEXT CHECK(care IS NULL OR length(care) <= 1000)
) STRICT;
-- @statement
CREATE TABLE product_measurements (
 product_id INTEGER NOT NULL REFERENCES products(id),
 point TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(point)) BETWEEN 1 AND 80),
 point_order INTEGER NOT NULL CHECK(point_order BETWEEN 1 AND 100),
 size_label TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(size_label)) BETWEEN 1 AND 20),
 value_mm INTEGER NOT NULL CHECK(value_mm BETWEEN 1 AND 5000),
 tolerance_mm INTEGER NOT NULL CHECK(tolerance_mm BETWEEN 0 AND 200),
 PRIMARY KEY(product_id,point,size_label)
) STRICT;
-- @statement
CREATE INDEX idx_product_specs_size_set ON product_specs(size_set_id);
