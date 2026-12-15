# Backup and restore

Setup: [README](../README.md). Current features: [completed workflows](completed-workflows.md).

## Consistent backup

An authenticated administrator calls `backend.backups().create(session,newBackupPath,backupPassword)`. It first authorizes and records BACKUP_REQUESTED, then creates a live SQLite snapshot outside a transaction. It uses parameterized `VACUUM main INTO` rather than copying a live .db file. SQLite documents that [VACUUM INTO creates a consistent snapshot](https://www.sqlite.org/lang_vacuum.html), including committed content when WAL is used.

The implementation checks application identity, current migration descriptions/checksums, integrity_check and foreign_key_check, writes a temporary file in the destination directory, validates that output and publishes it without overwriting any existing main file. It rejects existing target `-journal`, `-wal` or `-shm` files before writing and rechecks before publication, preserving unrelated recovery state. An interrupted process can leave a temporary file; only a successfully returned final path denotes a completed backup. BACKUP_REQUESTED records an authorized attempt, not a guarantee of completion. The authorization applies when the request starts; already-running snapshot work is not cancelled if the account is later disabled.

Current validation also compares every required table/index/trigger definition with a private in-memory reference created from the bundled migrations. Startup and snapshot validation reject missing or altered application schema, even when history hashes and physical integrity checks still pass. Extra custom objects are allowed, including a trigger sharing a table's name. Snapshot paths cannot be a source database's main file or reserved recovery filename; canonical parent paths are checked before work and publication.

The snapshot is made in a private temporary directory and then encrypted into the backup file with AES-256-GCM; the key is derived from the backup password (12–128 characters) with PBKDF2-HMAC-SHA256, 600,000 iterations and a random 128-bit salt. The file header (format version, iterations, salt, nonce) is authenticated, so a wrong password, a changed header or any changed byte is refused the same way. The plaintext snapshot is deleted before the call returns. There is no password recovery: a backup whose password is lost cannot be restored. No cloud upload, schedule or remote service is included. The backup API never reads the legacy backup.

In the desktop application, Administration → **Create backup** asks for the backup password twice, then writes the encrypted file and copies the product photos beside it (`desktop-assets/<backup file>.images`).

## Offline restore to a new file

Close the desktop application before switching database configurations. Restore is a trusted offline maintenance utility, not a live service action:

In the desktop application, **Restore backup…** on the sign-in screen does this without signing in: choose the backup, choose a new workspace file, enter the backup password; the photos come back too and the sign-in screen switches to the restored workspace. Programmatically:

```java
Path restored = BackupService.restore(selectedRegulonBackup, backupPassword,
        new DatabaseConfig(operatorChosenNewDatabasePath, 5000));
Backend backend = Backend.initialize(new DatabaseConfig(restored, 5000));
// Authenticate again; sessions are never restored from a backup.
```

An encrypted backup is first decrypted into a private temporary directory (deleted afterwards); plain SQLite backups made before encryption was introduced are still accepted and the password is ignored for them. The utility opens the selected source read-only, validates REGULON identity, all current migration checksums, SQLite integrity and foreign keys, then snapshots it to a new destination through the same guarded publication path. It rejects corrupt/foreign/future/older-schema sources and any existing target main file or recovery sidecar. It never overwrites the current database or deletes a source/recovery file. Restoring an older application version's backup requires explicit version-specific migration work; there is no automatic legacy import. Direct filesystem/process access is the trust boundary for this offline utility, as for opening a database directly.


Product photos are stored separately under desktop-assets. The desktop backup copies them beside the backup file and the desktop restore copies them back; when moving a workspace by hand, copy that folder as well.

A backup taken before an upgrade that added migrations (V019 transfer cancellation, V020 lot shades, V021 invoices and accounts) does not restore into the newer version; take a new backup after upgrading.
