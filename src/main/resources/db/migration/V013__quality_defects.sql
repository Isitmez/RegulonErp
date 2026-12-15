CREATE TABLE defect_types (
 id INTEGER PRIMARY KEY,
 code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
 name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 120),
 category TEXT NOT NULL CHECK(category IN ('FABRIC','SEWING','MEASUREMENT','PRINT','FINISHING','TRIMS','PACKAGING','OTHER')),
 severity TEXT NOT NULL CHECK(severity IN ('CRITICAL','MAJOR','MINOR')),
 active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0,1))
) STRICT;
-- @statement
INSERT INTO defect_types(code,name,category,severity) VALUES
 ('FAB-HOLE','Hole in fabric','FABRIC','MAJOR'),
 ('FAB-STAIN','Stain or soiling','FABRIC','MAJOR'),
 ('FAB-SHADE','Shade variation between panels','FABRIC','MAJOR'),
 ('FAB-BARRE','Barré stripes in knit','FABRIC','MAJOR'),
 ('FAB-SKEW','Skewing or torque','FABRIC','MAJOR'),
 ('FAB-SLUB','Slub or thick yarn','FABRIC','MINOR'),
 ('FAB-PILLING','Pilling','FABRIC','MINOR'),
 ('SEW-BROKEN','Broken stitch','SEWING','MAJOR'),
 ('SEW-SKIP','Skipped stitch','SEWING','MAJOR'),
 ('SEW-OPEN','Open seam','SEWING','MAJOR'),
 ('SEW-RAW','Raw edge visible','SEWING','MAJOR'),
 ('SEW-NEEDLE','Needle holes or damage','SEWING','MAJOR'),
 ('SEW-TWIST','Twisted seam','SEWING','MAJOR'),
 ('SEW-PUCKER','Seam puckering','SEWING','MINOR'),
 ('SEW-UNEVEN','Uneven stitching','SEWING','MINOR'),
 ('SEW-TENSION','Loose thread tension','SEWING','MINOR'),
 ('MEA-OUT','Measurement out of tolerance','MEASUREMENT','MAJOR'),
 ('MEA-SYMMETRY','Left and right not symmetrical','MEASUREMENT','MAJOR'),
 ('PRT-SMEAR','Print smear','PRINT','MAJOR'),
 ('PRT-CRACK','Print cracking','PRINT','MAJOR'),
 ('PRT-POSITION','Print or embroidery misplaced','PRINT','MINOR'),
 ('FIN-THREADS','Untrimmed threads','FINISHING','MINOR'),
 ('FIN-PRESS','Poor pressing or creases','FINISHING','MINOR'),
 ('FIN-ODOUR','Odour','FINISHING','MAJOR'),
 ('TRM-LABEL','Wrong or missing label','TRIMS','MAJOR'),
 ('TRM-BUTTON','Missing or loose button','TRIMS','MAJOR'),
 ('TRM-SIZE','Wrong size label','TRIMS','CRITICAL'),
 ('TRM-METAL','Broken needle or metal contamination','TRIMS','CRITICAL'),
 ('PKG-FOLD','Wrong folding','PACKAGING','MINOR'),
 ('PKG-BAG','Damaged polybag','PACKAGING','MINOR'),
 ('PKG-COUNT','Wrong pieces per carton','PACKAGING','MAJOR');
-- @statement
CREATE TABLE inspection_defects (
 inspection_id INTEGER NOT NULL REFERENCES quality_inspections(id),
 defect_type_id INTEGER NOT NULL REFERENCES defect_types(id),
 quantity INTEGER NOT NULL CHECK(quantity BETWEEN 1 AND 1000000000),
 PRIMARY KEY(inspection_id,defect_type_id)
) STRICT;
-- @statement
CREATE INDEX idx_inspection_defects_type ON inspection_defects(defect_type_id);
-- @statement
CREATE TABLE inspection_audits (
 inspection_id INTEGER PRIMARY KEY REFERENCES quality_inspections(id),
 sample_size INTEGER NOT NULL CHECK(sample_size BETWEEN 1 AND 1000000000),
 major_aql TEXT NOT NULL CHECK(major_aql IN ('0.65','1.0','1.5','2.5','4.0','6.5')),
 minor_aql TEXT NOT NULL CHECK(minor_aql IN ('0.65','1.0','1.5','2.5','4.0','6.5')),
 critical_found INTEGER NOT NULL CHECK(critical_found>=0),
 major_found INTEGER NOT NULL CHECK(major_found>=0),
 minor_found INTEGER NOT NULL CHECK(minor_found>=0),
 verdict TEXT NOT NULL CHECK(verdict IN ('PASS','FAIL')),
 audited_by INTEGER NOT NULL REFERENCES users(id),
 audited_at TEXT NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now'))
) STRICT;
