# REGULON · Tekstil Üretim Yönetimi

Siparişten sevkiyata tekstil üretimini takip eden Java 21 / SQLite uygulaması.
Backend ayrı bir Java kütüphanesidir; masaüstü arayüz JavaFX ile geliştirilmiştir.
Her geliştirici kendi bilgisayarındaki veritabanıyla çalışır.

Yeni modüller ve kullanım: [Tamamlanan ERP iş akışları](docs/completed-workflows.md).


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

PowerShell betik çalıştırmayı engellerse yalnızca o terminal oturumu için:

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\start-desktop.ps1
```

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

## Derleme, Test ve Bağımsız Dağıtım Paketi

Java 21 ve Maven ile derleme ve otomatik testleri çalıştırma:

```powershell
$repo = '-Dmaven.repo.local=' + (Join-Path (Get-Location) '.m2/repository')
mvn -B -ntp $repo test install
mvn -B -ntp -f desktop/pom.xml $repo test package
```

Son kullanıcı için Java veya Maven kurulumu gerektirmeyen bağımsız Windows uygulaması (`dist\RegulonERP\RegulonERP.exe` ve `dist\RegulonERP-win-x64.zip`) üretmek için:

```powershell
.\build-release.ps1
```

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
