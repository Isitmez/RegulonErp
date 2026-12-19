# Database server, backup and restore

Setup: [README](../README.md). Current features: [completed workflows](completed-workflows.md).

## Database server

The application connects to the first of these that is set:

1. `REGULON_DB_URL`, with `REGULON_DB_USER` and `REGULON_DB_PASSWORD` (environment variables);
2. the server saved with **Server…** on the sign-in screen (saved only after a successful connection);
3. this computer: `localhost:5433/regulon`, user and password `regulon`, as in `docker-compose.yml`.

The Docker server accepts connections only from its own computer. `REGULON_DB_BIND=0.0.0.0` in `.env` opens port 5433 to the network; change the password first. Steps, firewall rule and how to undo them: [README](../README.md#bir-laptopu-sunucu-yapmak). `POSTGRES_PASSWORD` only applies when the data volume is created, so an existing server's password is changed with `ALTER USER`.

Without Docker, `setup-postgres.ps1` prepares a PostgreSQL 16 or newer installed on Windows (automatic service start, `regulon` user and database). It normally listens on port 5432 and must be chosen with **Server…**, because the default stays `localhost:5433`; steps, moving data from Docker and undoing it: [README](../README.md#docker-olmadan-çalıştırmak).

Connections are pooled (HikariCP). Transactions in one workspace run one at a time; if another window or computer holds the workspace for more than about 10 seconds, the waiting operation stops without saving anything and asks the user to try again.

## Consistent backup

An authenticated administrator calls `backend.backups().create(session,newBackupPath,backupPassword)`. It first authorizes and records BACKUP_REQUESTED, then reads the workspace with Regulon's own logical backup (`LogicalBackup`; no `pg_dump` needed). All tables are read in one `REPEATABLE READ` transaction, so they come from the same moment, parents before children (foreign-key order). The stream starts with a format version and the schema version.

Before reading, the backup checks application identity, the migration history (descriptions and checksums) and every required column, constraint, index, trigger and trigger function against a reference built from the bundled migrations (inside a savepoint that is always rolled back). A hand-edited or partial schema is refused. BACKUP_REQUESTED records an authorized attempt, not a guarantee of completion; only a successfully returned final path denotes a completed backup.

The data is written in a private temporary directory and then encrypted into the backup file (`.regulon-backup`) with AES-256-GCM; the key is derived from the backup password (12–128 characters) with PBKDF2-HMAC-SHA256, 600,000 iterations and a random 128-bit salt. The file header (format version, iterations, salt, nonce) is authenticated, so a wrong password, a changed header or any changed byte is refused the same way. The plaintext is deleted before the call returns, and an existing file is never overwritten. There is no password recovery: a backup whose password is lost cannot be restored.

In the desktop application, Administration → **Create backup** asks for the backup password twice, then writes the encrypted file and copies the product photos beside it (`desktop-assets/<backup file>.images`).

## Restore to a new workspace

A restore always creates a NEW workspace (PostgreSQL schema); the current one is never changed.

In the desktop application, **Restore backup…** on the sign-in screen does this without signing in: choose the backup and enter its password; a new `restored_…` workspace is created, the photos come back too and the sign-in screen switches to it. Programmatically:

```java
DatabaseConfig restored = BackupService.restore(selectedRegulonBackup, backupPassword,
        DatabaseConfig.defaultConfig().withSchema(Workspaces.newName("restored")));
Backend backend = Backend.initialize(restored);
// Authenticate again; sessions are never restored from a backup.
```

The backup is decrypted first, so a wrong password or damaged file is refused before anything is created. Then the new schema is created and migrated, the backup's schema version and migration history are compared with this version's, and the rows are loaded in one transaction: business-rule triggers are paused while historical rows are inserted (they passed those rules when first written), foreign keys, checks and unique constraints stay enforced, and identity counters continue after the largest restored id. If anything fails, the new schema is dropped again. Backups from an older or newer schema version, and backups from the earlier SQLite versions of Regulon (`.db` files), are refused with a clear message.

Product photos are stored separately, on the computer where they were added, under `%LOCALAPPDATA%\Regulon\desktop-assets\<workspace>.images` (for another server, its address is part of the folder name). A backup therefore holds everyone's records but only the photos of the computer that creates it. The desktop backup copies them beside the backup file and the desktop restore copies them back; when moving a workspace by hand, copy that folder as well.
