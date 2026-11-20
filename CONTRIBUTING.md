# REGULON ERP — Katkı ve Ekip Geliştirme Rehberi (Contributing)

Bu belge, REGULON Tekstil Üretim Yönetimi (ERP) projesine katkıda bulunan ekip üyeleri için mimari sınırları, veritabanı kurallarını, arayüz standartlarını ve test/dağıtım süreçlerini tanımlar.

---

## 1. Mimari ve Katman Kuralları

- **Katman Ayrımı:**
  - `src/main/java/com/regulon` (`regulon-backend`): Domain modelleri, uygulama servisleri (`*Service`), JDBC repository'leri (`*Repository`) ve SQLite altyapısını barındırır. JavaFX bağımlılığı **içermez**.
  - `desktop/src/main/java/com/regulon/desktop` (`regulon-desktop`): JavaFX masaüstü istemcisidir. Doğrudan SQL, JDBC `Connection` veya `TransactionManager` **kullanmaz**; tüm okuma ve yazma işlemlerini `Backend` üzerindeki yetkilendirilmiş servis metotları aracılığıyla arka plan iş parçacığında (`worker`) yürütür.
- **Finansal ve Miktar Hassasiyeti:**
  - Parasal tutarlar (`TRY`) kuruş cinsinden tam sayı (`long`, `MinorMoney`) olarak tutulur; `float` veya `double` **kullanılmaz**.
  - Malzeme miktarları temel birimin binde biri (`long`, `StockQuantities`, ör. `1_500 = 1.500 m`) olarak, mamul/giysi adetleri ise tam sayı (`long`) olarak saklanır.
- **Yetkilendirme ve Denetim:**
  - Her servis çağrısı `Authorization.require(connection, session, Permission.*)` ile aktif oturumu, hesap durumunu ve rol iznini veritabanından yeniden doğrular.
  - Veri değiştiren işlemler aynı transaction içinde `ActivityRepository.record(...)` (veya ilgili denetim tablosu) üzerinden kayıt altına alınır.

---

## 2. Veritabanı ve Migration Kuralları

- **Uygulanmış Migration'ların Değişmezliği:**
  - `src/main/resources/db/migration/V001__*.sql` – `V008__*.sql` dosyaları **değiştirilemez** (`MigrationRunner` dosya özeti/checksum ve `SchemaIntegrity` şema doğrulaması nedeniyle mevcut veritabanları reddedilir).
- **Yeni Şema Değişikliği Ekleme:**
  - Yeni bir tablo, sütun, indeks veya trigger gerektiğinde ardışık numaralı yeni bir dosya (`V009__aciklama.sql`) oluşturulmalıdır.
  - Dosya içindeki her tam SQLite ifadesi (özellikle iç noktalı virgül barındıran `CREATE TRIGGER` blokları) tek başına `-- @statement` satırıyla ayrılmalıdır.

---

## 3. Arayüz (JavaFX) ve Gösterim Standartları

- **Hibrit Kimlik Gösterimi (`#ID · Kod/Ad`):**
  - Tablolarda ve seçim kutularında kayıt referansları hem teknik izlenebilirliği hem de okunabilirliği sağlamak için **`#ID · Kod/Ad`** (ör. `#1 · DEMO-MAIN`, `#2 · demo-admin`, `#4 · DEMO-TEE-M-BLUE`) formatında gösterilmelidir.
- **Biçimlendirme Yardımcıları (`Display`):**
  - Para birimi için `Display.money(minor)` (`₺1,234.56`), malzeme miktarları için `Display.quantity(thousandths)`, tam sayılar için `Display.number(value)` ve zaman damgaları için `Display.time(utcIsoString)` (`Europe/Istanbul`, UTC+3) kullanılmalıdır.

---

## 4. Test ve Doğrulama Zorunluluğu

- Projede JUnit 5 (`junit-jupiter`) tabanlı birim ve entegrasyon testleri (`src/test/java` ve `desktop/src/test/java`) yer alır.
- Tüm entegrasyon testleri JUnit `@TempDir` üzerinde tek kullanımlık geçici SQLite veritabanları oluşturmalıdır; geliştiricinin yerel çalışma veritabanına (`%LOCALAPPDATA%\Regulon\regulon.db`) testlerde **dokunulmaz**.
- Yeni bir özellik veya hata düzeltmesi eklendiğinde ilgili katmana (Domain, Altyapı/Güvenlik, Uçtan Uca İş Akışı veya Desktop) test eklenmeli ve aşağıdaki komutlarla tüm testlerin geçtiği doğrulanmalıdır:

```powershell
$repo = '-Dmaven.repo.local=' + (Join-Path (Get-Location) '.m2/repository')
mvn -B -ntp $repo test
mvn -B -ntp -f desktop/pom.xml $repo test
```

---

## 5. Git Branch ve Dağıtım Süreci

- **Branch İsimlendirme:** Yeni özellik ve iyileştirmeler `feature/<kisa-aciklama>` veya `fix/<kisa-aciklama>` branch'lerinde geliştirilir.
- **Atomik Commit'ler:** Her mantıksal adım derlenebilir ve testleri geçer durumda ayrı commit'ler halinde kaydedilir.
- **Bağımsız Dağıtım Paketi Üretimi:** Son kullanıcı için bağımsız Windows uygulama paketi (`dist\RegulonERP\RegulonERP.exe` ve `dist\RegulonERP-win-x64.zip`) üretmek için kök dizinde `.\build-release.ps1` betiği kullanılır.
