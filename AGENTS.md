# REGULON backend development rules

- Requested Phases 1–6 are implemented and validated. Maintain the backend-only capstone scope; do not introduce excluded subsystems without explicit authorization. Final verification uses Java 21 and the complete SQLite regression suite.
- Java 21, Maven, plain Java constructor injection, JDBC and SQLite. Backend only; no UI, HTTP server, Spring or ORM.
- Never inspect, restore, migrate or modify the legacy ERP backup.
- Organize populated packages by feature under `com.regulon`; use domain, application, persistence and infrastructure responsibilities. Domain code must not depend on JDBC, JavaFX or infrastructure.
- Application services own transactions. Pass one transaction connection to every participating repository. Repositories never commit, roll back or close the caller's connection. Never nest transaction callbacks or call another manager inside a callback.
- Use prepared statements for all data values; hard-coded SQL identifiers only. Never log credentials or SQL parameter values.
- Every SQLite connection must enforce foreign keys and a bounded busy timeout. Keep write transactions short; no external side effects inside callbacks and no automatic callback retries.
- Store runtime databases under application data, never inside packaged resources. Test against temporary databases only.
- Quantities use documented fixed-point integer units; money uses integer minor units or controlled BigDecimal. No floating-point financial values.
- Migrations have one owner per change. Applied migrations are immutable. Register contiguous versions in `MigrationRunner.standard`; separate SQL statements with an exact `-- @statement` line. One SQLite statement per block; triggers may contain internal semicolons. The marker is reserved and must not occur inside SQL literals/comments.
- Before parallel changes, define contracts and assign disjoint file ownership. Review architecture, database integrity, security and tests at each phase.
- Run `mvn -B -ntp "-Dmaven.repo.local=.m2/repository" verify`. Tests for transactional code must use real temporary SQLite databases; add focused rollback, duplicate and contention tests with business modules.
- No fabricated test results, empty placeholder modules, unrelated rewrites, destructive Git operations, pushes or merges.
