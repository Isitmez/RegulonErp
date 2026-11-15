CREATE TABLE application_metadata (
    key TEXT PRIMARY KEY NOT NULL CHECK(length(trim(key)) > 0),
    value TEXT NOT NULL
) STRICT;
-- @statement
INSERT INTO application_metadata(key, value) VALUES ('application', 'REGULON');
