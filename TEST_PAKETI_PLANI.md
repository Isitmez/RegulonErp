# REGULON ERP — Birim ve Entegrasyon Test Paketi Planı (Madde 4.3)

**Tarih:** 18 Kasım 2026  
**İlgili Rapor:** [IYILESTIRME_RAPORU.md](IYILESTIRME_RAPORU.md) — Madde 4.3  
**Kapsam:** `regulon-backend` (`src/test/java`) ve `regulon-desktop` (`desktop/src/test/java`)

Bu belge, REGULON ERP projesinde regresyonları önlemek, veritabanı bütünlüğünü/trigger kurallarını doğrulamak ve `1.1`–`4.2` maddelerinde tamamlanan tüm iyileştirmeleri güvence altına almak için tasarlanan **4 katmanlı otomatik test mimarisini** tanımlar.

---

## 1. Test Altyapısı ve İzolasyon İlkeleri

| Bileşen | Yapılandırma / Kural |
| :--- | :--- |
| **Test Çerçevesi** | JUnit 5 (`org.junit.jupiter:junit-jupiter:5.11.4`, `<scope>test</scope>`) |
| **Maven Eklentisi** | `org.apache.maven.plugins:maven-surefire-plugin:3.6.1` |
| **Veritabanı İzolasyonu** | Tüm entegrasyon testleri JUnit `@TempDir` altında oluşturulan tek kullanımlık geçici SQLite dosyaları (`tempDir.resolve("test.db")`) üzerinde çalışır. Geliştiricinin yerel çalışma veritabanına (`%LOCALAPPDATA%\Regulon\regulon.db`) kesinlikle dokunulmaz. |
| **Çalıştırma Komutu** | `mvn test` (hem kök `pom.xml` hem `desktop/pom.xml` için) |

---

## 2. Katmanlı Test Mimarisi ve Dosya Planı

```text
C:\RegulonErp
├── pom.xml                                              (JUnit 5 + Surefire yapılandırması)
├── src/test/java/com/regulon
│   ├── domain/DomainValidationAndMoneyTest.java         (Katman 1: Saf Domain & Matematik Birim Testleri)
│   ├── infrastructure/DatabaseAndBackupIntegrationTest.java (Katman 2: Migration, Şema ve Yedekleme Testleri)
│   ├── security/AuthAndSecurityIntegrationTest.java     (Katman 2: Kimlik Doğrulama, Yetki ve Parola Testleri)
│   └── workflow/ErpEndToEndWorkflowTest.java            (Katman 3: Uçtan Uca ERP ve V006–V008 İş Akışı Testleri)
└── desktop
    ├── pom.xml                                          (JUnit 5 + Surefire yapılandırması)
    └── src/test/java/com/regulon/desktop
        └── DesktopFormattingAndAssetsTest.java          (Katman 4: Biçimlendirme, Fotoğraf Yedekleme ve Rapor Testleri)
```

---

## 3. Test Sınıfları ve Kapsanan Senaryolar

### Katman 1 — Domain ve Değer Nesnesi Birim Testleri (`regulon-backend`)

#### `com.regulon.domain.DomainValidationAndMoneyTest`
Veritabanı bağlantısı açmadan milisaniyeler içinde çalışan saf iş kuralı ve finansal matematik testleri:
1. **`MinorMoney` Finansal Hesaplama Testleri:**
   - Kuruş (`minor unit`) toplama ve taşma (`ArithmeticException` / `BUSINESS_RULE`) koruması.
   - Negatif tutar ve izin verilen üst sınırı aşan tutarların reddedilmesi.
   - `MinorMoney.materialCost(quantityThousandths, unitCostMinor)` metodunun binde birlik malzeme miktarı ile birim fiyatı çarpıp `HALF_UP` ile kuruşa yuvarlama doğruluğu.
2. **`StockQuantities` Birim ve Miktar Doğrulama Testleri:**
   - Sıfır, negatif ve maksimum sınırı aşan miktarların reddedilmesi.
   - `MaterialUnit.PIECE` (tam adet) birimli malzemelerde kesirli binde birlik değerlerin (`1_500` gibi) reddedilip yalnızca tam katların (`1_000`, `2_000`) kabul edilmesi.
   - `METER` ve `KILOGRAM` birimlerinde binde birlik hassasiyetin kabul edilmesi.
3. **`ProductionWip` Yarı Mamul Mutabakat Testleri:**
   - Kesim bekleyen (`cuttingPending`), dikim bekleyen (`awaitingSewing`, `sewingPending`) ve kalite bekleyen (`qualityPending`) miktarların doğru hesaplanması.
   - Dikim firesinin (`sewingRejected`) tamamlanan mamul sayısını şişirmemesi ve aşamalar arası tutarsız miktarların (`cutCompleted > plannedQuantity` vb.) reddedilmesi.
4. **`PasswordHasher` Birim Testleri:**
   - 12 karakterden kısa veya 128 karakterden uzun parolaların reddedilmesi.
   - PBKDF2-HMAC-SHA256 hash üretimi, doğru parola doğrulaması ve yanlış parola reddi.

---

### Katman 2 — Altyapı, Şema, Yedekleme ve Güvenlik Entegrasyon Testleri (`regulon-backend`)

#### `com.regulon.infrastructure.DatabaseAndBackupIntegrationTest`
1. **Migration ve Şema Bütünlüğü (`MigrationRunner` & `SchemaIntegrity`):**
   - Yeni bir SQLite dosyasında `V001`–`V008` migration zincirinin eksiksiz uygulanması ve tekrar başlatıldığında idempotent çalışması.
   - Uygulama tablo/trigger tanımları dışarıdan değiştirildiğinde `SchemaIntegrity.verify` kontrolünün veritabanını reddetmesi.
2. **Canlı Yedekleme ve Çevrimdışı Geri Yükleme (`BackupService` & `SqliteSnapshots` — Madde 4.1):**
   - `BackupService.create` ile canlı veritabanından tutarlı snapshot alınması ve `BACKUP_REQUESTED` güvenlik kaydının oluşması.
   - Mevcut bir dosyanın veya kaynak veritabanının üzerine yedek yazılmasının engellenmesi.
   - `SqliteSnapshots.restore` ile alınan yedeğin yeni bir veritabanı dosyasına geri yüklenmesi ve içindeki verilerin doğrulanması.

#### `com.regulon.security.AuthAndSecurityIntegrationTest`
1. **Kurulum, Oturum ve Rol Yetkileri (`AuthService` & `Authorization`):**
   - `bootstrapAdmin` ile ilk yöneticinin oluşturulması ve ikinci kez çağrıldığında `BUSINESS_RULE` hatası vermesi.
   - Farklı rollerde (`VIEWER`, `PRODUCTION_MANAGER`, `INVENTORY_MANAGER`) kullanıcı oluşturulması ve yetkisiz servis çağrılarının `AUTHORIZATION` hatasıyla engellenmesi.
   - Son aktif yöneticinin pasife alınmasının (`setActive(false)`) veya `ADMIN` rolünün kaldırılmasının (`setRoles`) engellenmesi.
2. **Hesap Kilitlenmesi ve Parola Yönetimi (Madde 3.3 & 3.4):**
   - 5 ardışık hatalı parola girişinde hesabın kilitlenmesi (`ACCOUNT_LOCKED`) ve doğru parola girilse bile kilit süresince girişin reddedilmesi.
   - Kullanıcının `changePassword` ile mevcut parolasını doğrulayarak yeni parola belirlemesi (`PASSWORD_CHANGED`).
   - Yöneticinin `resetPassword` ile kilitlenmiş bir kullanıcının parolasını sıfırlaması, kilidin kalkması (`PASSWORD_RESET`) ve kullanıcının eski oturumunun geçersizleşmesi.
   - `ReportingService.securityAudit` çıktısında `actorUserId`, `subjectUserId` ve olay türlerinin doğrulanması.

---

### Katman 3 — Uçtan Uca ERP ve V006–V008 İş Akışı Testleri (`regulon-backend`)

#### `com.regulon.workflow.ErpEndToEndWorkflowTest`
1. **Genişletilmiş Demo Senaryosu (`ErpDemo.run` — Madde 3.1):**
   - `ErpDemo.run` çalıştırılarak 500 adetlik tişört siparişinin (`DemoResult`) tüm üretim, fire, kalite, sevkiyat ve maliyet toplamlarının doğrulanması.
   - `V006`–`V008` tablolarında oluşturulan koleksiyon/model, depo transferleri (`RECEIVED` ve `IN_TRANSIT`), müşteri iadesi ve değişim sevkiyatı, fason iş emri ve teslimat kayıtlarının varlığının doğrulanması.
2. **Tamamlanan CRUD, Hibrit Gösterim ve İş Kuralları (Madde 1.3, 2.1, 2.2, 2.4, 3.2, 3.4):**
   - **Master Data & Varyant Güncelleme (2.1 & 3.2):** Müşteri, tedarikçi, malzeme, depo ve ürün varyantı (`updateVariant`) güncellemelerinin ve kullanılan malzemenin biriminin değiştirilememesi trigger'ının (`trg_material_unit_preserved`) doğrulanması.
   - **Taslak Kalem Yönetimi ve Arama (2.2):** Müşteri siparişi, satın alma siparişi ve sevkiyatta taslak kalem güncelleme/silme (`updateLine`, `removeLine`, `updateItem`, `removeItem`) ile müşteri bazlı sipariş filtrelemenin (`orders.search`) doğrulanması.
   - **Kritik Stok ve Rezervasyon (2.4):** `inventory.lowStock`, `reserve`, `release` ve `consumeReserved` akışlarının ve kesime tahsis edilmiş rezervasyonun manuel çözülememesi kuralının doğrulanması.
   - **Zaman Çizelgesi ve İşlem Geçmişi (1.3 & 3.4):** `fulfillment.timeline` ve `history.list` çıktılarında `#ID · username` hibrit formatının ve `SubcontractService.create` işlem geçmişi kaydının doğrulanması.

---

### Katman 4 — Masaüstü Biçimlendirme, Fotoğraf Yedekleme ve Rapor Testleri (`regulon-desktop`)

#### `com.regulon.desktop.DesktopFormattingAndAssetsTest`
JavaFX UI thread'ine ihtiyaç duymadan (CI/CD ve terminal ortamında doğrudan çalışabilir şekilde) masaüstü katmanının doğrulanması:
1. **Biçimlendirme (`Display` — Madde 1.1 & 2.4):**
   - `Display.money(123456)` çağrısının `$1,234.56` yerine **`₺1,234.56`** döndürdüğünün doğrulanması.
   - `Display.quantity`, `Display.number`, `Display.time` (UTC → `Europe/Istanbul`) ve `Display.stockKind` (`RESERVE` → `"Reservation"`, `RESERVATION_CONSUMPTION` → `"Reserved consumption"`) testleri.
   - `Display.audit` içinde `PASSWORD_RESET`, `PASSWORD_CHANGED` ve `ACCOUNT_LOCKED` karşılıklarının doğrulanması.
2. **Ürün Fotoğrafları ve Yedekleme (`ProductImages` — Madde 4.2):**
   - Geçerli PNG görselinin kaydedilmesi (`save`), `exportTo` ile yedek veritabanı klasörüne aktarılması ve `copyAssets` ile geri yüklenen veritabanı klasörüne kopyalanmasının `@TempDir` üzerinde doğrulanması.
3. **Rapor Dışa Aktarımı (`ReportExport`):**
   - `ReportExport.xlsx` ile üretilen dosyanın geçerli ZIP/XML yapısında olduğunun ve Türkçe/Unicode karakterler ile formül benzeri metinleri koruduğunun doğrulanması.
   - `ReportExport.pdf` ile üretilen dosyanın geçerli çok sayfalı PDF (`%PDF-1.4`) başlığı ve yapısında olduğunun doğrulanması.
