CREATE TABLE users (
    id INTEGER PRIMARY KEY,
    username TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(username) BETWEEN 3 AND 64),
    password_hash TEXT NOT NULL CHECK(length(password_hash) > 0),
    active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0,1)),
    failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK(failed_attempts >= 0),
    locked_until INTEGER CHECK(locked_until IS NULL OR locked_until >= 0),
    security_version INTEGER NOT NULL DEFAULT 0 CHECK(security_version >= 0)
) STRICT;
-- @statement
CREATE TABLE roles (
    name TEXT PRIMARY KEY NOT NULL CHECK(name IN (
        'ADMIN','PRODUCTION_MANAGER','INVENTORY_MANAGER','PURCHASING_STAFF','QUALITY_INSPECTOR','VIEWER'))
) STRICT;
-- @statement
INSERT INTO roles(name) VALUES ('ADMIN'),('PRODUCTION_MANAGER'),('INVENTORY_MANAGER'),
    ('PURCHASING_STAFF'),('QUALITY_INSPECTOR'),('VIEWER');
-- @statement
CREATE TABLE user_roles (
    user_id INTEGER NOT NULL REFERENCES users(id),
    role_name TEXT NOT NULL REFERENCES roles(name),
    PRIMARY KEY(user_id,role_name)
) STRICT;
-- @statement
CREATE INDEX idx_user_roles_role ON user_roles(role_name,user_id);
-- @statement
CREATE TABLE security_audit (
    id INTEGER PRIMARY KEY,
    actor_user_id INTEGER REFERENCES users(id),
    event_type TEXT NOT NULL CHECK(length(trim(event_type)) > 0),
    subject_user_id INTEGER REFERENCES users(id),
    occurred_at INTEGER NOT NULL CHECK(occurred_at >= 0)
) STRICT;
-- @statement
CREATE INDEX idx_security_audit_actor_time ON security_audit(actor_user_id,occurred_at);
-- @statement
CREATE TABLE customers (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200),
    email TEXT CHECK(email IS NULL OR length(email) BETWEEN 1 AND 254),
    phone TEXT CHECK(phone IS NULL OR length(phone) BETWEEN 1 AND 40)
) STRICT;
-- @statement
CREATE TABLE suppliers (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200),
    email TEXT CHECK(email IS NULL OR length(email) BETWEEN 1 AND 254),
    phone TEXT CHECK(phone IS NULL OR length(phone) BETWEEN 1 AND 40)
) STRICT;
-- @statement
CREATE TABLE products (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200)
) STRICT;
-- @statement
CREATE TABLE product_variants (
    id INTEGER PRIMARY KEY,
    product_id INTEGER NOT NULL REFERENCES products(id),
    sku TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(sku)) BETWEEN 1 AND 64),
    size TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(size)) BETWEEN 1 AND 40),
    color TEXT NOT NULL COLLATE NOCASE CHECK(length(trim(color)) BETWEEN 1 AND 80),
    UNIQUE(product_id,size,color)
) STRICT;
-- @statement
CREATE TABLE materials (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200),
    unit TEXT NOT NULL CHECK(unit IN ('METER','KILOGRAM','PIECE'))
) STRICT;
-- @statement
CREATE TABLE warehouses (
    id INTEGER PRIMARY KEY,
    code TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(code)) BETWEEN 1 AND 64),
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 200)
) STRICT;
