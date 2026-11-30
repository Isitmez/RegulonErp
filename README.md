# REGULON · Tekstil Üretim Yönetimi

Siparişten sevkiyata tekstil üretimini takip eden Java 21 / SQLite uygulaması.
Backend ayrı bir Java kütüphanesidir; masaüstü arayüz JavaFX ile geliştirilmiştir.
Her geliştirici kendi bilgisayarındaki veritabanıyla çalışır.

Yeni modüller ve kullanım: [Tamamlanan ERP iş akışları](docs/completed-workflows.md).

**Atölye:** Kesimde pastal planı (beden oranı, kat, pastal boyu, kumaş ihtiyacı, top sonu iadesi, kesim föyü PDF), dikimde bantlar ve günlük çıktı tablosu (verim, hedef), stokta minimum seviyeler ve rulo bazında sayım, maliyette plan–gerçekleşen karşılaştırması. Tasarım: [docs/superpowers/specs/2026-11-30-shop-floor-design.md](docs/superpowers/specs/2026-11-30-shop-floor-design.md). Sunum akışı: [demo senaryosu](docs/demo-senaryosu.md).

**Tekstil ana verisi:** Master Data altında kumaş/aksesuar kartları (örme/dokuma, örgü tipi, gramaj, en, çekme, elyaf içeriği %), renk kartelası ve beden setleri; Products altında sekmeli ürün kartı (teknik föy, beden × renk varyant üretimi, ölçü tablosu, beden bazlı reçete). Tasarım: [docs/superpowers/specs/2026-11-30-textile-master-data-design.md](docs/superpowers/specs/2026-11-30-textile-master-data-design.md).


## Gereksinimler

- JDK **21**; `JAVA_HOME` JDK klasörünü göstermelidir.
- Maven **3.9+**; `mvn` komutu terminalden erişilebilir olmalıdır.
- Windows ve PowerShell, aşağıdaki başlatma betiği için gereklidir.
- İlk çalıştırmada bağımlılıkları indirmek için internet bağlantısı gerekir.

Kurulumu kontrol edin:

```powershell
& "$env:JAVA_HOME/bin/java.exe" -version
mvn -version
```

`mvn -version` çıktısındaki Java sürümü de 21 olmalıdır. Taşınabilir JDK ve
Maven önbelleği repoya dahil değildir; bağımlılıklar Maven tarafından indirilir.

## Hızlı başlangıç

GitHub'da **Code → HTTPS** adresini kopyalayıp klonlayın veya **Download ZIP**
ile indirip açın. Terminali `pom.xml` ve `start-desktop.ps1` bulunan proje
klasöründe açın:

```powershell
.\start-desktop.ps1
```

Betik backend paketini oluşturur ve masaüstü uygulamasını açar. İlk açılışta:

- **Örnek sistem:** Hazır tekstil üretim akışını ayrı bir demo dosyasında açar.
  Kullanıcı adı `demo-admin`; 12–128 karakterlik parolayı siz belirlersiniz.
- **İlk kurulum:** Boş çalışma alanında kendi yönetici hesabınızı oluşturur.
- **Giriş yap:** Daha önce oluşturduğunuz hesapla devam eder.

Ortak veya varsayılan parola yoktur. Standart çalışma veritabanı
`%LOCALAPPDATA%\Regulon\regulon.db` altında tutulur. Farklı bir dosya kullanmak için:

```powershell
.\start-desktop.ps1 -Database 'C:\RegulonData\ekip-demo.db'
```

Betik depo kökünden (`regulonapp`) de çalıştırılabilir; oradaki `start-desktop.ps1` bu betiğe yönlendirir.

PowerShell "running scripts is disabled" hatası verirse betik çalıştırma kapalıdır. Kalıcı çözüm, yalnızca kendi
kullanıcınız için yerel betiklere izin vermektir (bir kez çalıştırmanız yeterli):

```powershell
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
```

Yalnızca o terminal oturumu için: `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass`.

Betik her açılışta `clean` ile derler. Böylece IDE'lerin (ör. VS Code Java eklentisi) `target/classes` içine farklı bir
Java sürümüyle yazdığı sınıf dosyaları kullanılmaz; aksi halde uygulama pencere açmadan takılabilir.

## İçerik

Ürün/fotoğraf/varyant yönetimi, müşteriler, siparişler, reçete ve malzeme ihtiyacı,
satın alma, stok/depolar, üretim planlama, kesim, dikim, kalite, maliyet,
sevkiyat, raporlar ve rol tabanlı kullanıcı yönetimi bulunur.

Ana sayfa genel özet ve son siparişleri gösterir. Ürün ekleme yolu
**Ürünler → + Yeni ürün → Fotoğraf seç** şeklindedir. İşlemler ve mevcut
sınırlar [masaüstü rehberinde](desktop/README.md) açıklanır.

Uygulama yerel masaüstü sistemidir; ortak sunucu veya çok bilgisayarlı eşzamanlı
çalışma kurulumu içermez. Ürün fotoğrafları yerel `desktop-assets` klasöründe
tutulur ve veritabanı yedeğine dahil değildir.

## Derleme

Java 21 ve Maven ile:

```powershell
mvn -B -ntp "-Dmaven.repo.local=.m2/repository" install -DskipTests
$repo = '-Dmaven.repo.local=' + (Join-Path (Get-Location) '.m2/repository')
mvn -B -ntp -f desktop/pom.xml $repo package -DskipTests
```

### Testler

Backend davranışı `src/test/java` altındaki JUnit 5 testleriyle korunur (~25 sn):

```powershell
mvn -B -ntp "-Dmaven.repo.local=.m2/repository" test
```

Testler her seferinde geçici bir klasörde yeni bir SQLite çalışma alanı açar ve backend'i yalnızca genel servisleri üzerinden çalıştırır: uçtan uca demo akışı (miktar, stok, fire ve maliyet toplamları), güvenlik ve roller, sipariş/ana veri kuralları, stok defteri ve satın alma, üretim–kesim–dikim–kalite–sevkiyat kuralları, iade/fason/teslimat/koleksiyon modülleri, raporlar, yedekleme. `start-desktop.ps1` hızlı açılış için testleri atlar; backend kodu değiştiğinde testleri ayrıca çalıştırın.

Tüm repository'ler SQL ifadelerini `common/infrastructure/database/Sql.java` yardımcısıyla çalıştırır (`Sql.list`, `Sql.one`, `Sql.number`, `Sql.exists`, `Sql.update`, `Sql.insert`). Yazma işlemlerindeki benzersizlik ihlalleri her yerde tutarlı biçimde `DUPLICATE_OPERATION` hatasına çevrilir.

## Proje düzeni

| Konum | İçerik |
| --- | --- |
| `src/main/java/com/regulon` | İş modülleri ve backend servisleri |
| `src/main/resources/db/migration` | Sıralı SQLite migration dosyaları |
| `desktop/src` | JavaFX arayüzü ve görseller |
| `docs` | Mimari, güncel iş akışları ve yedekleme rehberi |

`target`, `tmp`, `.m2`, `.tools`, yerel veritabanları ve kullanıcı fotoğrafları
Git dışında tutulur. Kaynaklar, migration'lar ve paketli örnek ürün
görseli repo içindedir.

Katkı için [CONTRIBUTING.md](CONTRIBUTING.md), teknik ayrıntılar için
[mimari](docs/architecture.md), [masaüstü rehberi](desktop/README.md) ve
[yedekleme rehberi](docs/operations.md) ile devam edin.
