CREATE TABLE sewing_operations (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),
 machine TEXT NOT NULL CHECK(machine IN ('LOCKSTITCH','OVERLOCK','COVERSTITCH','FLATLOCK','BUTTONHOLE','BUTTON_SEW','BARTACK','IRON','MANUAL','OTHER')),
 sam_milli INTEGER NOT NULL CHECK(sam_milli BETWEEN 1 AND 600000)
) STRICT;
-- @statement
INSERT INTO sewing_operations(code,name,machine,sam_milli) VALUES
 ('SHOULDER-JOIN','Join shoulders with tape','OVERLOCK',350),
 ('NECK-RIB-RING','Close neck rib into a ring','LOCKSTITCH',200),
 ('NECK-RIB-ATTACH','Attach neck rib','OVERLOCK',550),
 ('NECK-TAPE','Back neck tape','COVERSTITCH',450),
 ('NECK-TOPSTITCH','Topstitch neckline','COVERSTITCH',400),
 ('SLEEVE-ATTACH','Attach sleeves','OVERLOCK',700),
 ('SIDE-CLOSE','Close side and sleeve seams','OVERLOCK',800),
 ('SLEEVE-HEM','Hem sleeves','COVERSTITCH',500),
 ('BOTTOM-HEM','Hem body bottom','COVERSTITCH',450),
 ('LABEL-NECK','Attach neck label','LOCKSTITCH',250),
 ('LABEL-CARE','Attach care label in side seam','LOCKSTITCH',200),
 ('PLACKET-PREP','Prepare placket','LOCKSTITCH',900),
 ('PLACKET-ATTACH','Attach and box placket','LOCKSTITCH',1200),
 ('COLLAR-ATTACH','Attach flat-knit collar','LOCKSTITCH',1100),
 ('SIDE-VENT','Sew side vents','LOCKSTITCH',600),
 ('BUTTONHOLE-3','Buttonholes (3)','BUTTONHOLE',450),
 ('BUTTON-SEW-3','Sew buttons (3)','BUTTON_SEW',400),
 ('CUFF-RING','Close cuff and waist ribs into rings','LOCKSTITCH',300),
 ('CUFF-ATTACH','Attach sleeve cuffs','OVERLOCK',650),
 ('WAIST-RIB','Attach waist rib','OVERLOCK',700),
 ('HOOD-ASSEMBLE','Assemble hood','OVERLOCK',900),
 ('HOOD-ATTACH','Attach hood','OVERLOCK',800),
 ('KANGAROO-POCKET','Kangaroo pocket','COVERSTITCH',1200),
 ('DRAWCORD','Insert drawcord','MANUAL',350),
 ('BARTACK','Bartacks','BARTACK',300),
 ('FLATLOCK-SEAM','Flatlock decorative seam','FLATLOCK',600),
 ('TRIM-THREADS','Trim threads','MANUAL',400),
 ('INSPECT','In-line inspection','MANUAL',350),
 ('FINAL-PRESS','Final press','IRON',600),
 ('FOLD-BAG','Fold, tag and bag','MANUAL',500);
-- @statement
CREATE TABLE product_operations (
 product_id INTEGER NOT NULL REFERENCES products(id),
 position INTEGER NOT NULL CHECK(position BETWEEN 1 AND 200),
 operation_id INTEGER REFERENCES sewing_operations(id),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),
 machine TEXT NOT NULL CHECK(machine IN ('LOCKSTITCH','OVERLOCK','COVERSTITCH','FLATLOCK','BUTTONHOLE','BUTTON_SEW','BARTACK','IRON','MANUAL','OTHER')),
 sam_milli INTEGER NOT NULL CHECK(sam_milli BETWEEN 1 AND 600000),
 PRIMARY KEY(product_id,position)
) STRICT;
-- @statement
CREATE INDEX idx_product_operations_operation ON product_operations(operation_id);
-- @statement
CREATE TABLE costing_settings (
 id INTEGER PRIMARY KEY CHECK(id=1),
 minute_cost_minor INTEGER NOT NULL CHECK(minute_cost_minor BETWEEN 0 AND 1000000000),
 efficiency_bp INTEGER NOT NULL CHECK(efficiency_bp BETWEEN 1000 AND 15000)
) STRICT;
-- @statement
INSERT INTO costing_settings(id,minute_cost_minor,efficiency_bp) VALUES (1,450,8000);
