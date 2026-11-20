# REGULON ERP — Dokümantasyon ve Bağımsız Dağıtım Paketi Planı (Madde 4.4)

**Tarih:** 18 Kasım 2026  
**İlgili Rapor:** [IYILESTIRME_RAPORU.md](IYILESTIRME_RAPORU.md) — Madde 4.4  
**Kapsam:** `CONTRIBUTING.md`, `desktop/src/main/java/com/regulon/desktop/DesktopLauncher.java`, `desktop/pom.xml` ve `build-release.ps1`

Bu plan, [README.md](README.md) içinde bağlantısı bulunan eksik katkı rehberinin (`CONTRIBUTING.md`) oluşturulmasını ve son kullanıcının bilgisayarında **Java veya Maven kurulu olmasına gerek kalmadan** doğrudan çalıştırabileceği bağımsız Windows uygulama paketinin (`RegulonERP.exe`) üretilmesini kapsar.

---

## 1. Katkı ve Ekip Geliştirme Rehberi (`CONTRIBUTING.md`)

Kök dizinde oluşturulacak `CONTRIBUTING.md` dosyası, ekip içi geliştirmelerde kod ve veri bütünlüğünü koruyan şu kuralları standartlaştıracaktır:

1. **Mimari Sınırlar:**
   - `desktop` katmanı doğrudan JDBC/SQL veya `TransactionManager` kullanmaz; tüm işlemler `Backend` üzerindeki yetkilendirilmiş uygulama servisleri üzerinden yürütülür.
   - Parasal tutarlar `MinorMoney` (kuruş / tam sayı), malzeme miktarları `StockQuantities` (binde birlik tam sayı), adetler ise tam sayı olarak tutulur; `float` / `double` kullanılmaz.
2. **Veritabanı ve Migration Kuralları:**
   - Mevcut `V001`–`V008` migration dosyaları (`MigrationRunner` checksum ve `SchemaIntegrity` kontrolü nedeniyle) **değiştirilemez**.
   - Yeni şema değişiklikleri yeni bir sürüm dosyası (`V009__...sql`) olarak eklenmeli ve her SQL ifadesi `-- @statement` satırıyla ayrılmalıdır.
3. **Arayüz Standartları:**
   - Tablolarda referans ve kimlik sütunları **`#ID · Kod/Ad`** hibrit gösterim formatına uymalıdır.
   - Para birimi gösteriminde `Display.money` (`₺`), miktarlarda `Display.quantity`, tarih/saatlerde `Display.time` (`Europe/Istanbul`) kullanılmalıdır.
4. **Test ve Kalite Kapısı:**
   - Her PR/birleştirme öncesinde `mvn test` ve `mvn -f desktop/pom.xml test` komutları çalıştırılmalı, yeni iş kuralları `@TempDir` kullanan test sınıflarına eklenmelidir.

---

## 2. Son Kullanıcı İçin Bağımsız Çalıştırılabilir Paket Mimarisi

Mevcut durumda uygulama yalnızca geliştirici makinelerinde `start-desktop.ps1` (Maven + yerel JDK 21) ile başlatılabilmektedir. Son kullanıcı için **sıfır kurulum gereksinimli (portable / self-contained)** bir Windows uygulama paketi üretilecektir.

### 2.1. Hedef Çıktı Yapısı

```text
C:\RegulonErp\dist
├── RegulonERP\
│   ├── RegulonERP.exe          (Son kullanıcının çift tıklayarak açacağı yerel Windows uygulaması)
│   ├── app\                    (Uygulama ve tüm bağımlılık JAR'ları: SQLite, JavaFX Windows DLL/JAR, Logback)
│   └── runtime\                (jlink/jpackage tarafından kırpılmış gömülü Java 21 çalışma zamanı)
└── RegulonERP-win-x64.zip      (Başka bilgisayarlara tek dosyada kopyalanabilir taşınabilir arşiv)
```

### 2.2. Teknik Uygulama Adımları

#### Adım 1: JavaFX Başlatıcı Sınıfı (`DesktopLauncher.java`)
- **Neden Gerekli?** `RegulonDesktop` sınıfı doğrudan `javafx.application.Application` sınıfından türediği için JVM, bu sınıf doğrudan `Main-Class` olarak başlatıldığında JavaFX'in `module-path` üzerinde olmasını zorunlu tutar.
- **Çözüm:** `desktop/src/main/java/com/regulon/desktop/DesktopLauncher.java` adında `Application` sınıfından türemeyen ince bir başlatıcı sınıf oluşturulup `RegulonDesktop.main(args)` çağrılacak. Böylece uygulama tüm bağımlılıklarıyla tek bir `app/` klasöründen sorunsuzca başlayabilecek.

#### Adım 2: `desktop/pom.xml` Manifest Yapılandırması
- `maven-jar-plugin` yapılandırmasına `<mainClass>com.regulon.desktop.DesktopLauncher</mainClass>` eklenecek.

#### Adım 3: Otomatik Paketleme Betiği (`build-release.ps1`)
Kök dizine eklenecek `build-release.ps1` betiği şu adımları otomatik olarak çalıştıracaktır:
1. **Derleme ve Test:** `regulon-backend` ve `regulon-desktop` modüllerini derler ve paketler (`-SkipTests` parametresi verilmedikçe önce birim/entegrasyon testlerini doğrular).
2. **Bağımlılık Toplama (`target/release-input`):**
   - `regulon-desktop-0.1.0-SNAPSHOT.jar` ve `regulon-backend-0.1.0-SNAPSHOT.jar`
   - Yerel `.m2/repository` içindeki çalışma zamanı bağımlılıkları (`sqlite-jdbc`, `slf4j-api`, `logback-classic`, `logback-core` ve `javafx-base`, `javafx-graphics`, `javafx-controls` Windows x64 JAR'ları)
3. **`jpackage` ile Yerel `.exe` ve Gömülü Runtime Üretimi:**
   - JDK 21 içindeki `jpackage.exe` aracını `--type app-image --name RegulonERP --main-jar regulon-desktop-0.1.0-SNAPSHOT.jar --main-class com.regulon.desktop.DesktopLauncher` parametreleriyle çalıştırarak `dist/RegulonERP/RegulonERP.exe` uygulamasını üretir.
4. **Taşınabilir ZIP Paketi:**
   - `Compress-Archive` ile `dist/RegulonERP` klasörünü `dist/RegulonERP-win-x64.zip` olarak paketler.
5. **Dokümantasyon Güncellemesi:**
   - `README.md` ve `desktop/README.md` dosyalarına `build-release.ps1` kullanımı ve `dist/RegulonERP/RegulonERP.exe` çalıştırma bilgisi eklenir.

---

## 3. Doğrulama Kriterleri
1. `CONTRIBUTING.md` dosyasının kök dizinde mevcut olması ve `README.md` içindeki bağlantının çalışması.
2. `.\build-release.ps1` çalıştırıldığında `dist\RegulonERP\RegulonERP.exe` ve `dist\RegulonERP-win-x64.zip` dosyalarının hatasız üretilmesi.
3. Üretilen `RegulonERP.exe` ikili dosyasının harici `JAVA_HOME` veya Maven gerektirmeden kendi gömülü `runtime` klasörüyle çalışabilir durumda olması.
