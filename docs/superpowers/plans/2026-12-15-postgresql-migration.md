# Regulon PostgreSQL Geçişi: Uygulama Planı

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Regulon'u SQLite yerine yalnızca PostgreSQL ile çalışır hale getirmek. Bütün mevcut testler yeşil kalacak, arayüz değişmeyecek.

**Architecture:** Bağlantı katmanı (`ConnectionFactory`) PostgreSQL'e geçiyor. Her çalışma alanı tek bir veritabanı içinde ayrı bir şema oluyor ve `search_path` ile seçiliyor. 22 migration dosyası PostgreSQL diline çevriliyor; tetikleyiciler PL/pgSQL'e dönüşüyor. Yedekleme, Java'nın satırları okuyup mevcut `BackupEncryption` ile şifrelediği mantıksal bir yedeğe dönüşüyor.

**Tech Stack:** Java 21, Maven, düz JDBC, PostgreSQL 16 (Docker), `org.postgresql:postgresql` JDBC sürücüsü, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-12-15-postgresql-migration-design.md`

## Global Constraints

- SQLite tamamen kalkıyor: `sqlite-jdbc` bağımlılığı ve `jdbc:sqlite` geçen hiçbir kod kalmayacak.
- Ekranların, ürün kartlarının, temaların ve uygulama ayarlarının görünümü değişmeyecek. Masaüstünde yalnızca `RegulonDesktop` (demo/geri yükleme) ve `ProductImages` (fotoğraf klasörü) değişecek.
- Testler gevşetilmeyecek. SQLite'a özel bir şeyi doğrulayan test, aynı amacı PostgreSQL'de doğrulayacak şekilde değiştirilecek; silinmeyecek.
- Tetikleyici hata mesajları kelimesi kelimesine aynı kalacak.
- Tarih sütunları `TEXT` ve bugünkü ISO biçiminde kalacak (`YYYY-MM-DDTHH:MM:SS.sssZ`, `YYYY-MM-DD`).
- Migration numaraları ve adları (`V001__foundation` … `V022__shop_floor_bundles`) aynı kalacak.
- Bağlantı ortam değişkenleri: `REGULON_DB_URL` (varsayılan `jdbc:postgresql://localhost:5432/regulon`), `REGULON_DB_USER` (varsayılan `regulon`), `REGULON_DB_PASSWORD` (varsayılan `regulon`). Testler için `REGULON_TEST_DB_URL` verilirse o kullanılır.
- Şema adları: ana alan `regulon`, demo `demo_<id>`, geri yükleme `restored_<yyyymmdd>_<id>`, test `t_<id>`. Yalnızca `[a-z0-9_]`, en fazla 63 karakter.
- Yedek dosyası uzantısı: `.regulon-backup`.
- PostgreSQL 16, `docker-compose.yml` ile.

## Review Focus

- **Aynı anda iki pencereden yazma:** SQLite `BEGIN IMMEDIATE` yazıcıları sıraya sokuyordu. PostgreSQL'in varsayılan `READ COMMITTED` modu bunu yapmaz. Sıraya sokma korunmazsa aynı lot iki kez kesilebilir. → Task 1 (danışma kilidi) + `ConcurrencyTest`.
- **Büyük/küçük harf:** "ABC" ve "abc" kodları bugün aynı sayılıyor (`NOCASE`). Çeviride bu kaybolursa yinelenen kayıtlar oluşur. → Task 2'deki `caseInsensitiveCodesStayUnique` testi.
- **Türkçe karakterli veri:** "Şile Bezi", "Örme" gibi adlar yedekten aynen geri gelmeli. → Task 5'teki yedek testi Türkçe karakterli bir ürün içerir.
- **Sunucu kapalıyken açılış:** Docker çalışmıyorsa uygulama donmamalı. "Veritabanına bağlanılamadı: Docker çalışıyor mu?" türünden anlaşılır bir hata vermeli. → Task 1, `unreachableServerGivesClearMessage`.
- **Eski SQLite yedeği:** Eski bir `.db` dosyası geri yüklenmeye çalışılırsa anlaşılır bir mesajla reddedilmeli ve yarım kalmış bir şema bırakmamalı. → Task 5.

---

### Task 1: PostgreSQL ortamı ve bağlantı katmanı

**Files:**
- Create: `docker-compose.yml`
- Create: `src/main/java/com/regulon/common/infrastructure/database/PostgresConnectionFactory.java`
- Create: `src/main/java/com/regulon/common/infrastructure/database/Workspaces.java`
- Modify: `pom.xml` (`sqlite-jdbc` çıkar; `org.postgresql:postgresql:42.7.x` ekle)
- Modify: `DatabaseConfig.java`, `Sql.java`, `TransactionManager.java`, `Backend.java`
- Delete: `SqliteConnectionFactory.java` (`SqliteSnapshots.java` Task 5'te silinecek)
- Modify: `src/test/java/com/regulon/support/BackendTest.java`
- Test: `src/test/java/com/regulon/infrastructure/PostgresConnectionTest.java`

**Interfaces:**
- Produces:
  - `record DatabaseConfig(String url, String user, String password, String schema)`
  - `DatabaseConfig.defaultConfig()`: ortam değişkenleri + `regulon` şeması.
  - `DatabaseConfig.withSchema(String schema)`: aynı sunucuda başka bir şema.
  - `Workspaces.create(DatabaseConfig)`, `Workspaces.drop(DatabaseConfig)`, `Workspaces.exists(DatabaseConfig)`, `Workspaces.newName(String prefix)`.
  - `PostgresConnectionFactory implements ConnectionFactory`: `open()` bağlantıyı açar ve `search_path` değerini `"<schema>"` yapar.
  - `Sql.insert(...)`: `RETURNING id` ekleyerek kimliği döndürür.
  - `Sql.translate(...)`: SQLState `23505` → `ErrorCode.DUPLICATE_OPERATION`.
  - `TransactionManager.inTransaction`: işlemin başında `SELECT pg_advisory_xact_lock(7262)` çalıştırır, böylece yazıcılar SQLite'taki gibi sıraya girer.

- [ ] **Step 1:** `docker-compose.yml` dosyasını yaz: `postgres:16` imajı, 5432 portu, kullanıcı/parola/veritabanı `regulon`, veri için adlandırılmış bir volume. Sonra `docker compose up -d` ve `docker compose ps` çalıştır. Beklenen: durum `healthy` ya da `running`.
- [ ] **Step 2: Failing test yaz** (`PostgresConnectionTest`):
  - `opensInItsOwnSchema`: `Workspaces.create(cfg)` çağrılıp açılan bağlantıda `SELECT current_schema()` sorgusu `cfg.schema()` döndürür.
  - `unreachableServerGivesClearMessage`: port 1 için `Backend.initialize(...)` çağrısı `DatabaseException` fırlatır ve mesajı `"Docker"` içerir.
  - `schemaNamesAreValidated`: `new DatabaseConfig(..., "Bad-Name;")` çağrısı `IllegalArgumentException` fırlatır.
- [ ] **Step 3:** `mvn -q test -Dtest=PostgresConnectionTest` çalıştır. Beklenen: derleme hatası ya da FAIL.
- [ ] **Step 4:** Yukarıdaki Interfaces bölümünü uygula. `BackendTest` her test için `Workspaces.newName("t")` ile bir şema açsın, `@AfterEach` içinde silsin.
- [ ] **Step 5:** `mvn -q test -Dtest=PostgresConnectionTest` çalıştır. Beklenen: PASS. Diğer testler Task 2 bitene kadar kırmızı kalabilir.
- [ ] **Step 6:** Commit: `"PostgreSQL bağlantı katmanı ve Docker ortamı"`.

### Task 2: Migration'lar V001–V011

**Files:**
- Modify: `src/main/resources/db/migration/V001…V011*.sql`
- Modify: `MigrationRunner.java` (`HISTORY_DDL`)
- Test: `src/test/java/com/regulon/infrastructure/MigrationTest.java`

**Interfaces:**
- Consumes: Task 1'deki `Workspaces`, `DatabaseConfig`.
- Produces: Tablo ve sütun adları değişmez; Java tarafı aynı adlarla sorgulamaya devam eder.

Çeviri kuralları (her dosyada aynen uygulanır):
- `INTEGER PRIMARY KEY` → `BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY`; diğer `INTEGER` → `BIGINT`; `STRICT` kaldırılır.
- `strftime('%Y-%m-%dT%H:%M:%fZ','now')` → `to_char(clock_timestamp() AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.MS"Z"')`.
- `COLLATE NOCASE` → `citext` sütun tipi (V001'de `CREATE EXTENSION IF NOT EXISTS citext`).
- `CREATE TRIGGER … BEGIN SELECT RAISE(ABORT,'msg') WHERE … ; END` → `plpgsql` fonksiyonu + `CREATE TRIGGER … EXECUTE FUNCTION`. Fonksiyon `RAISE EXCEPTION 'msg' USING ERRCODE = 'P0001'` kullanır.
- Her `-- @statement` ayırıcısı korunur. Fonksiyon gövdeleri `$$ … $$` içinde olduğu için noktalı virgül sorun çıkarmaz.

- [ ] **Step 1: Failing test yaz** (`MigrationTest`):
  - `freshSchemaMigratesToLatest`: boş bir şemada `MigrationRunner.standard(...).migrate()` çalışır ve `schema_history` 22 satır içerir. (Task 3'e kadar 11 satır beklenir; sayı `bundledMigrations().size()` ile kıyaslanır.)
  - `stockMovementsAreImmutable`: `stock_movements` üzerinde UPDATE `SQLException` fırlatır ve mesajı `"Stock movements are immutable"` içerir.
  - `caseInsensitiveCodesStayUnique`: aynı müşteri kodunun büyük ve küçük harfli hali ikinci kez eklenirken `DUPLICATE_OPERATION` hatası alınır.
- [ ] **Step 2:** `mvn -q test -Dtest=MigrationTest` çalıştır. Beklenen: FAIL.
- [ ] **Step 3:** V001'den V011'e kadar dosyaları kurallara göre çevir. Her dosyadan sonra Step 4'ü çalıştır.
- [ ] **Step 4:** `mvn -q test -Dtest=MigrationTest` çalıştır. Beklenen: PASS (geçici olarak `bundledMigrations` yalnızca V001–V011'i listeler).
- [ ] **Step 5:** Commit: `"Migration V001–V011 PostgreSQL'e çevrildi"`.

### Task 3: Migration'lar V012–V022 ve tetikleyici kapsamı

**Files:** `V012…V022*.sql`, `MigrationRunner.java` (listeyi tam haline döndür), `MigrationTest.java`

- [ ] **Step 1:** `MigrationTest.everySqliteTriggerHasAPostgresTwin` testini ekle. Test, orijinal SQLite dosyalarından çıkarılmış 65 hata mesajının listesi (`src/test/resources/expected-trigger-messages.txt`) her mesaj için `pg_proc.prosrc` içinde geçtiğini doğrular. Listeyi SQLite dosyaları silinmeden önce şu komutla çıkar: `grep -ohP "RAISE\((ABORT|FAIL),\s*'\K[^']+" src/main/resources/db/migration/*.sql`.
- [ ] **Step 2:** Testi çalıştır. Beklenen: FAIL.
- [ ] **Step 3:** V012'den V022'ye kadar dosyaları Task 2'deki kurallarla çevir. `bundledMigrations` listesini 22 dosyanın tamamına geri döndür.
- [ ] **Step 4:** `mvn -q test -Dtest=MigrationTest` çalıştır. Beklenen: PASS (22 satır, 65 mesaj).
- [ ] **Step 5:** Commit.

### Task 4: Depo sorguları ve şema bütünlüğü

**Files:**
- Modify: `strftime`, `total(`, `printf(`, `instr(`, `substr(` geçen bütün `*Repository.java` dosyaları ve `MigrationRunner.java` (bulmak için `grep -rln` kullan)
- Modify: `SchemaIntegrity.java`
- Test: mevcut bütün backend testleri; `VersionCompatibilityTest`

Eşlemeler:
- `total(x)` → `COALESCE(SUM(x),0)`.
- `printf('%05d',n)` → `lpad(n::text,5,'0')`.
- `instr(a,b)` → `strpos(a,b)`.
- `strftime('%Y-%m', d)` (metin tarih) → `substr(d,1,7)`.
- Diğer `strftime` biçimleri → eşdeğer `to_char(d::timestamp, …)`.
- `ON CONFLICT` ifadelerinde çakışma hedefi açıkça yazılmalı.
- Tam sayı bölmelerinde SQLite ile aynı sonuç alındığı kontrol edilmeli.
- `SchemaIntegrity.verify(Connection)`: Referans şema `Workspaces.newName("ref")` ile açılır, migration'lar orada çalıştırılır ve şu iki tanım karşılaştırılır: `information_schema.columns` (tablo, sütun, tip, nullable, default) ve `pg_get_triggerdef` / `pg_get_functiondef` (şema adı çıkarılmış hali). Referans şema `finally` içinde silinir. Sonuç bugünkü gibi önbelleğe alınır.

- [ ] **Step 1:** `mvn -q test` çalıştır ve kırmızı testleri listele. Bu, bu görevin yapılacaklar listesidir.
- [ ] **Step 2:** Sorguları depo depo çevir. Her depodan sonra o modülün testini çalıştır, ör. `mvn -q test -Dtest='com.regulon.inventory.*'`.
- [ ] **Step 3:** `SchemaIntegrity` için `VersionCompatibilityTest` testine `aHandEditedSchemaIsRefused` ekle (bir sütun silinmiş şema açılmaya çalışılınca reddedilir). Sonra `VersionCompatibilityTest` testindeki dosya tabanlı kurulumu şema tabanlıya çevir; dört testin amacı aynı kalsın.
- [ ] **Step 4:** `mvn -q test` çalıştır. Beklenen: `EncryptedBackupTest` dışında hepsi PASS (o test Task 5'te ele alınıyor). `ConcurrencyTest` mutlaka PASS olmalı.
- [ ] **Step 5:** Commit.

### Task 5: Mantıksal yedekleme ve geri yükleme

**Files:**
- Create: `src/main/java/com/regulon/maintenance/infrastructure/LogicalBackup.java`
- Modify: `BackupService.java`, `ErpDemo.java`
- Delete: `SqliteSnapshots.java`
- Modify: `src/test/java/com/regulon/maintenance/EncryptedBackupTest.java`

**Interfaces:**
- Produces:
  - `LogicalBackup.write(Connection source, OutputStream out)`: `REPEATABLE READ`, salt okunur bir işlem içinde çalışır. Önce başlık yazar: `{"format":"regulon-backup","version":1,"schemaVersion":22}`. Sonra tabloları yabancı anahtar sırasıyla (`pg_constraint` üzerinden topolojik sıra) gezer ve her satırı JSON satırı olarak yazar. `schema_history` tablosu da dahil.
  - `LogicalBackup.read(InputStream in, Connection target)`: önce `SET LOCAL session_replication_role = replica` çalıştırır, sonra satırları ekler ve her identity sütununu `setval` ile en büyük değere ilerletir.
  - `BackupService.backup(Session, Path destination, char[] password)`: imza aynı kalır.
  - `BackupService.restore(Path backup, char[] password, DatabaseConfig server) → DatabaseConfig`: Yeni bir `restored_…` şeması açar, migration'ları çalıştırır, `verifyCurrentSchema` uygular ve veriyi yükler. Herhangi bir hata olursa şemayı siler ve hatayı yeniden fırlatır.
- Şifreleme `BackupEncryption` ile bugünkü gibi yapılır; o dosyaya dokunulmaz.

- [ ] **Step 1: Testleri güncelle:**
  - `backupFileHoldsNoReadableDataAndRestoresWithItsPassword`: Mevcut test, ek olarak `"Şile Bezi Örme"` adlı bir ürün içerir. Geri yüklenen şemada ürün adı aynen okunur ve sipariş sayıları eşittir.
  - `restoredWorkspaceKeepsNumbering`: Geri yüklenen alanda yeni eklenen kaydın kimliği, eskilerin en büyüğünden büyüktür.
  - `plainBackupsFromEarlierVersionsStillRestore` → `sqliteBackupsAreRefusedClearly`: Bir SQLite dosyası geri yüklenmeye çalışılınca `INVALID_INPUT` hatası alınır, mesaj `"older SQLite"` içerir ve sunucuda yeni bir `restored_` şeması kalmaz.
  - `wrongPasswordOrAlteredFileIsRefusedWithoutCreatingADatabase`: Aynı test, "veritabanı" yerine "şema oluşmadı" kontrolüyle.
- [ ] **Step 2:** `mvn -q test -Dtest=EncryptedBackupTest` çalıştır. Beklenen: FAIL.
- [ ] **Step 3:** `LogicalBackup` sınıfını ve `BackupService` değişikliklerini uygula. `ErpDemo` dosya kontrolleri yerine `Workspaces.exists` kullansın.
- [ ] **Step 4:** `mvn -q test` çalıştır. Beklenen: backend testlerinin hepsi PASS. `grep -rn "sqlite" src/main` hiçbir sonuç vermemeli.
- [ ] **Step 5:** Commit.

### Task 6: Masaüstündeki zorunlu değişiklikler, README ve son doğrulama

**Files:**
- Modify: `desktop/src/main/java/com/regulon/desktop/RegulonDesktop.java`, `ProductImages.java`, `start-desktop.ps1`, `README.md`

Değişecek davranış:
- Demo: `home.withSchema(Workspaces.newName("demo"))`.
- Geri yükleme: Yedek seçme penceresi kalıyor, filtresi `*.regulon-backup` oluyor. "Nereye kaydedeyim" penceresi kaldırılıyor. Açılan alan `BackupService.restore(...)` sonucu.
- `ProductImages(DatabaseConfig)`: Fotoğraf klasörü `%LOCALAPPDATA%\Regulon\desktop-assets\<schema>.images` (Windows dışında `~/.local/share/Regulon/...`).
- `start-desktop.ps1 -Database <ad>` artık şema adı alıyor.
- README: "Gereksinimler"e Docker eklenecek. "Hızlı başlangıç"a `docker compose up -d` eklenecek. `.db` dosyası anlatımı şemalarla değiştirilecek.
- Diğer stil, CSS ve ekran dosyalarına dokunulmayacak. Kontrol: `git diff --stat desktop/` yalnızca bu iki Java dosyasını göstermeli.

- [ ] **Step 1:** `desktop` modülündeki mevcut testleri çalıştır: `mvn -q -pl desktop test` (ya da desktop klasöründe `mvn -q test`). Beklenen: derleme hatası, çünkü yapıcılar değişti.
- [ ] **Step 2:** Değişiklikleri uygula.
- [ ] **Step 3:** Backend ve desktop testlerinin hepsini çalıştır. Beklenen: hepsi PASS.
- [ ] **Step 4: Elle kontrol** (Çağrı ile birlikte): `.\start-desktop.ps1` çalıştır.
  - Örnek sistemi aç ve ürün listesinde DEMO-TEE fotoğrafını gör.
  - Bir ürüne fotoğraf ekle, uygulamayı kapatıp aç, fotoğrafın durduğunu gör.
  - Yedek al, giriş ekranından geri yükle ve verinin geldiğini gör.
  - Docker'ı durdur ve açılışta anlaşılır bir hata çıktığını gör.
- [ ] **Step 5:** Commit: `"PostgreSQL geçişi tamamlandı"`.
