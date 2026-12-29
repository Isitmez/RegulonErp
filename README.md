# REGULON · Tekstil Üretim Yönetimi

Siparişten sevkiyata tekstil üretimini takip eden Java 21 / PostgreSQL uygulaması.
Backend ayrı bir Java kütüphanesidir; masaüstü arayüz JavaFX ile geliştirilmiştir.
Veriler PostgreSQL 16 sunucusunda durur: her geliştirici kendi bilgisayarındaki Docker sunucusunu kullanır,
[Docker olmadan çalışır](#docker-olmadan-çalıştırmak) veya ekip [bir laptopu sunucu yapar](#bir-laptopu-sunucu-yapmak).

Yeni modüller ve kullanım: [Tamamlanan ERP iş akışları](docs/completed-workflows.md).

**Atölye:** Kesimde pastal planı (beden oranı, kat, pastal boyu, kumaş ihtiyacı, top sonu iadesi, kesim föyü PDF), dikimde bantlar ve günlük çıktı tablosu (verim, hedef), stokta minimum seviyeler ve rulo bazında sayım, maliyette plan–gerçekleşen karşılaştırması. Tasarım: [docs/superpowers/specs/2026-11-30-shop-floor-design.md](docs/superpowers/specs/2026-11-30-shop-floor-design.md). Sunum akışı: [demo senaryosu](docs/demo-senaryosu.md).

**Tekstil ana verisi:** Master Data altında kumaş/aksesuar kartları (örme/dokuma, örgü tipi, gramaj, en, çekme, elyaf içeriği %), renk kartelası ve beden setleri; Products altında sekmeli ürün kartı (teknik föy, beden × renk varyant üretimi, ölçü tablosu, beden bazlı reçete). Tasarım: [docs/superpowers/specs/2026-11-30-textile-master-data-design.md](docs/superpowers/specs/2026-11-30-textile-master-data-design.md).

**Fatura ve cari hesap:** Onaylanmış siparişten satış faturası, satın alma siparişine tedarikçi faturası; tahsilat, ödeme ve müşteri/tedarikçi bakiyeleri (**Invoices & Accounts**, TRY defter). **Kumaş tonu:** mal kabulünde lot tonu; bir siparişte farklı ton yalnızca nedenli onayla kesilir. **Transfer iptali** ve **şifreli yedekleme** (AES-256, giriş ekranından geri yükleme). Kurallar: [Tamamlanan ERP iş akışları](docs/completed-workflows.md).


Ortak işyeri kurulumu ve çalışan hesapları için [LAN pilot rehberini](docs/ortak-erp.md) izleyin.

## Gereksinimler

- JDK **21**; `JAVA_HOME` JDK klasörünü göstermelidir.
- Maven **3.9+**; `mvn` komutu terminalden erişilebilir olmalıdır.
- Windows ve PowerShell, aşağıdaki başlatma betiği için gereklidir.
- **Docker Desktop**; veritabanı (PostgreSQL 16) `docker-compose.yml` ile konteynerde çalışır.
  Başka bir bilgisayardaki sunucuya bağlanacaksanız veya Windows'a kurulu PostgreSQL (16+) kullanacaksanız
  ([Docker olmadan çalıştırmak](#docker-olmadan-çalıştırmak)) gerekmez.
- İlk çalıştırmada bağımlılıkları indirmek için internet bağlantısı gerekir.

Kurulumu kontrol edin:

```powershell
& "$env:JAVA_HOME/bin/java.exe" -version
mvn -version
docker --version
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

Betik önce PostgreSQL konteynerini başlatır (`docker compose up -d --wait`; Docker Desktop açık olmalı), sonra
backend paketini oluşturur ve masaüstü uygulamasını açar. Docker yoksa veya kapalıysa yalnızca uyarı verir; uygulama
yine açılır. Veritabanını elle yönetmek için:

```powershell
docker compose up -d      # PostgreSQL'i arka planda başlatır
docker compose ps         # STATUS: healthy ise hazırdır
docker compose down       # durdurur (veriler regulon-data volume'unda kalır)
```

İlk açılışta:

- **Örnek sistem:** Hazır tekstil üretim akışını ayrı bir demo çalışma alanında açar.
  Kullanıcı adı `demo-admin`; 12–128 karakterlik parolayı siz belirlersiniz.
- **İlk kurulum:** Boş çalışma alanında kendi yönetici hesabınızı oluşturur.
- **Giriş yap:** Daha önce oluşturduğunuz hesapla devam eder.

Ortak veya varsayılan parola yoktur. Her çalışma alanı aynı veritabanında ayrı bir PostgreSQL **şeması**dır:
standart alan `regulon`, demolar `demo_…`, geri yüklenen yedekler `restored_…`. Ürün fotoğrafları
`%LOCALAPPDATA%\Regulon\desktop-assets\<şema>.images` altında tutulur. Farklı bir çalışma alanı kullanmak için
(küçük harf, rakam ve `_`):

```powershell
.\start-desktop.ps1 -Database 'ekip_demo'
```

Uygulama hangi sunucuya bağlanacağına şu sırayla karar verir:

1. `REGULON_SERVER_URL` ortam değişkeni (ör. `https://erp.firma.internal`): [ortak ERP sunucusu](docs/ortak-erp.md). Tanımlıysa
   veritabanına doğrudan bağlanılmaz, giriş ekranında yalnızca kişisel hesapla giriş vardır.
2. `REGULON_DB_URL` ortam değişkeni (ör. `jdbc:postgresql://sunucu:5432/regulon`; `REGULON_DB_USER` ve
   `REGULON_DB_PASSWORD` ile birlikte). Tanımlıysa betik Docker'ı başlatmaz.
3. Giriş ekranındaki **Server…** ile kaydedilen sunucu.
4. Bu bilgisayar: `localhost:5433`, veritabanı/kullanıcı/parola `regulon` (`docker-compose.yml` ile aynı).

Eski SQLite (`.db`) çalışma alanları ve yedekleri bu sürümde açılamaz.

Betik depo kökünden (`regulonapp`) de çalıştırılabilir; oradaki `start-desktop.ps1` bu betiğe yönlendirir.

PowerShell "running scripts is disabled" hatası verirse betik çalıştırma kapalıdır. Kalıcı çözüm, yalnızca kendi
kullanıcınız için yerel betiklere izin vermektir (bir kez çalıştırmanız yeterli):

```powershell
Set-ExecutionPolicy -Scope CurrentUser -ExecutionPolicy RemoteSigned
```

Yalnızca o terminal oturumu için: `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass`.

Betik her açılışta `clean` ile derler. Böylece IDE'lerin (ör. VS Code Java eklentisi) `target/classes` içine farklı bir
Java sürümüyle yazdığı sınıf dosyaları kullanılmaz; aksi halde uygulama pencere açmadan takılabilir.

## Docker olmadan çalıştırmak

Docker yerine Windows'a normal bir program gibi kurulan PostgreSQL de kullanılabilir; örneğin sunum yapılacak
bilgisayarda Docker yoksa.

1. [PostgreSQL'i indirip kurun](https://www.postgresql.org/download/windows/) (sürüm **16 veya üstü**). Kurulumda
   belirlediğiniz `postgres` parolasını unutmayın, 2. adımda gerekir. **Locale** için `en-US` (English, United States)
   seçin: Türkçe Windows'ta varsayılan seçenek PostgreSQL 18'de veritabanının hazırlanmasını engelleyebilir.
2. Proje klasöründeki terminalde:

   ```powershell
   .\setup-postgres.ps1
   ```

   Betik yönetici izni ister ve yeni bir pencerede devam eder. Önce `postgres` parolasını, sonra Regulon veritabanı için
   belirleyeceğiniz parolayı sorar (boş bırakılırsa `regulon`). PostgreSQL servisini başlatır, `regulon` kullanıcısını ve
   veritabanını oluşturur. Tekrar çalıştırmak verileri silmez, ama `regulon` parolasını yeniden belirler.

   Windows betiği engellerse: `powershell -ExecutionPolicy Bypass -File .\setup-postgres.ps1`
3. Uygulamayı açın, giriş ekranında **Server…** düğmesine basıp şunları girin (bir kez yeter, ayar hatırlanır):

   | Alan | Değer |
   | --- | --- |
   | Server address | `localhost` |
   | Port | betiğin gösterdiği port, normalde `5432` |
   | Database | `regulon` |
   | User name | `regulon` |
   | Password | 2. adımda belirlediğiniz parola |

   **Default server on this computer** kutusunu işaretlemeyin: o seçenek Docker'daki veritabanına (`5433`) döner.

PostgreSQL bundan sonra Windows ile birlikte kendiliğinden başlar. `start-desktop.ps1` yine Docker'ı başlatmayı dener;
Docker yoksa verdiği uyarı önemli değildir.

**Docker'daki veriler kendiliğinden taşınmaz**; yeni veritabanı boştur. Taşımak için:

1. Docker'daki veritabanına bağlıyken Administration → **Create backup** ile yedek alın.
2. Çıkış yapın, **Server…** ile yeni sunucuya geçin, sonra **Restore backup…** ile yedeği seçin.
3. Yedek, `restored_…` adlı **ayrı** bir çalışma alanına açılır. Uygulama bu adı hatırlamaz: kapatıp açınca (veya
   **Server…** ile sunucuyu yeniden seçince) standart `regulon` alanı gelir. Giriş ekranındaki `Workspace - restored_…`
   yazısından tam adı not edin ve uygulamayı her seferinde o adla açın:

   ```powershell
   .\start-desktop.ps1 -Database 'restored_…'
   ```

   Adı yanlış yazarsanız giriş yapılamaz ve o adla boş bir alan oluşur. Kurulum dosyasıyla kurulan uygulamada adı
   `REGULON_DATABASE` adlı Windows ortam değişkenine yazıp uygulamayı yeniden açın.

**Geri almak için** yönetici olarak açılmış PowerShell'de (sürüm 18 değilse servis adındaki sayıyı değiştirin):

```powershell
Set-Service postgresql-x64-18 -StartupType Manual   # artık Windows ile başlamaz
Stop-Service postgresql-x64-18
```

Docker'daki veritabanına dönmek için **Server…** içinde **Default server on this computer** kutusunu işaretleyin.
Windows'taki PostgreSQL'de veriler durmaya devam eder; pgAdmin'de `regulon` veritabanını silmek içindeki **bütün Regulon
verilerini kalıcı olarak siler**.

## Bir laptopu sunucu yapmak

Ekip aynı verilerle çalışacaksa veritabanı tek bir laptopta çalışır, diğerleri ağdan ona bağlanır. Varsayılan ayarda
veritabanına yalnızca kendi bilgisayarından erişilir. Bu bölümdeki komutlar ve `5433` portu Docker'daki veritabanı
içindir; [Windows'a kurulu PostgreSQL](#docker-olmadan-çalıştırmak) bu adımlarla ağa açılmaz.

Bu yolda her laptop veritabanı parolasını bilir ve bağlantı şifresizdir. Parolanın yalnızca sunucuda kaldığı, bağlantının
şifreli ve ürün fotoğraflarının ortak olduğu kurulum için [ortak ERP rehberini](docs/ortak-erp.md) izleyin.

**Sunucu laptopta** (Docker Desktop açık, terminal proje klasöründe):

1. Veritabanını başlatın, herkesin bildiği `regulon` parolasını değiştirin ve ağa açın:

   ```powershell
   docker compose up -d --wait
   docker compose exec postgres psql -U regulon -c "ALTER USER regulon PASSWORD 'yeni-parolaniz'"
   Set-Content .env 'REGULON_DB_BIND=0.0.0.0'
   docker compose up -d --wait
   ```

2. Windows'ta bağlı olduğunuz ağı **Özel (Private)** yapın: Ayarlar → Ağ ve İnternet → ağın özellikleri. Sonra
   **yönetici olarak açılmış** PowerShell'de yalnızca özel ağlar için izin verin:

   ```powershell
   New-NetFirewallRule -DisplayName 'Regulon PostgreSQL' -Direction Inbound -Protocol TCP -LocalPort 5433 -Profile Private -Action Allow
   ```

3. IP adresini öğrenin: `ipconfig` → Wi-Fi bağdaştırıcısındaki **IPv4** satırı (ör. `192.168.1.20`; `vEthernet`
   satırları değil). Adres ağ değişince değişebilir.
4. Bu laptoptaki uygulamada da **Server…** ile yeni parolayı girin; adres `localhost`.

**Diğer laptoplarda** giriş ekranında **Server…** düğmesine basın (Docker gerekmez):

| Alan | Değer |
| --- | --- |
| Server address | sunucu laptopun IP adresi |
| Port | `5433` |
| Database | `regulon` |
| User name | `regulon` |
| Password | 1. adımda belirlediğiniz parola |

Bu, veritabanının parolasıdır; ardından kendi Regulon kullanıcınızla giriş yaparsınız.

- **Bağlanmıyorsa** `Test-NetConnection 192.168.1.20 -Port 5433` çalıştırın. `TcpTestSucceeded : False` ise sunucu
  laptop uykuda olabilir, IP değişmiş olabilir veya ağ engelliyordur. Okul Wi-Fi'ları cihazların birbirine erişmesini
  çoğu zaman engeller; hepiniz aynı telefonun hotspot'una bağlanın.
- Herkes aynı Regulon sürümünü kullanmalıdır; farklı sürümün veritabanı açılmaz.
- Ürün fotoğrafları veritabanında değildir: her bilgisayarda yalnızca orada eklenen fotoğraflar görünür.
- Ağdaki bağlantı şifreli değildir; yalnızca güvendiğiniz ağda kullanın.

**Paylaşımı kapatmak** için sunucu laptopta (veriler ve yeni parola kalır):

```powershell
Remove-Item .env
docker compose down
docker compose up -d
Remove-NetFirewallRule -DisplayName 'Regulon PostgreSQL'   # yönetici PowerShell'de
```

Portu asıl kapatan `.env` dosyasını silmektir: Docker Desktop'ın kendi güvenlik duvarı izni de olabilir, kuralı
kaldırmak tek başına yetmeyebilir.

## İçerik

Ürün/fotoğraf/varyant yönetimi, müşteriler, siparişler, reçete ve malzeme ihtiyacı,
satın alma, stok/depolar, üretim planlama, kesim, dikim, kalite, maliyet,
sevkiyat, raporlar ve rol tabanlı kullanıcı yönetimi bulunur.

Ana sayfa genel özet ve son siparişleri gösterir. Ürün ekleme yolu
**Ürünler → + Yeni ürün → Fotoğraf seç** şeklindedir. İşlemler ve mevcut
sınırlar [masaüstü rehberinde](desktop/README.md) açıklanır.

Birden çok bilgisayar aynı PostgreSQL sunucusuna bağlanıp birlikte çalışabilir
([kurulum](#bir-laptopu-sunucu-yapmak)). Ürün fotoğrafları her bilgisayarın kendi `desktop-assets` klasöründe
tutulur. Administration'daki **Create backup** yedeği yöneticinin belirlediği 12–128 karakterlik
parolayla şifreler (AES-256-GCM) ve fotoğrafları yedek dosyasının yanına kopyalar; giriş ekranındaki
**Restore backup…** yedeği fotoğraflarıyla yeni bir çalışma alanına geri yükler. Parolası kaybolan yedek
açılamaz. Ayrıntılar: [yedekleme rehberi](docs/operations.md).

## Derleme

Java 21 ve Maven ile:

```powershell
mvn -B -ntp "-Dmaven.repo.local=.m2/repository" install -DskipTests
$repo = '-Dmaven.repo.local=' + (Join-Path (Get-Location) '.m2/repository')
mvn -B -ntp -f desktop/pom.xml $repo package -DskipTests
```

### Windows kurulum dosyası

Java kurulu olmayan kullanıcılar için Java çalışma ortamını içeren kurulum dosyası (`dist\Regulon-Setup.exe`):

```powershell
.\package-desktop.ps1                 # sürüm 1.3.0
.\package-desktop.ps1 -Version 1.4.0
```

JDK 21 (`jpackage`) ve WiX Toolset 3.x gerekir; `.tools/wix314` içinde taşınabilir kopya varsa o kullanılır. Kurulum
yönetici izni istemez, `%LOCALAPPDATA%\Regulon Desktop` altına kurulur, Başlat menüsü ve masaüstü kısayolu ekler; önceki
sürümün üzerine yükseltme olarak kurulur. Kurulum dosyası veritabanı içermez: uygulamanın çalışması için erişilebilir bir
PostgreSQL sunucusu gerekir (bu bilgisayarda Docker ile ya da [Docker olmadan](#docker-olmadan-çalıştırmak), veya **Server…** ile seçilen başka bir bilgisayarda). Dosya imzasız olduğu için Windows SmartScreen ilk açılışta uyarı gösterebilir
(**Ek bilgi → Yine de çalıştır**). Yeni bir kütüphane eklenirse betikteki `$modules` listesini `jdeps --print-module-deps`
ile güncelleyin; `jdeps`'in göremediği ek modüller betikte yazılıdır, onları silmeyin.

### Testler

Backend davranışı `src/test/java` altındaki JUnit 5 testleriyle korunur. Testler PostgreSQL'e bağlanır, bu yüzden önce
`docker compose up -d` çalıştırın (başka bir sunucu için `REGULON_TEST_DB_URL`):

```powershell
mvn -B -ntp "-Dmaven.repo.local=.m2/repository" test
```

Testler her seferinde rastgele adlı yeni bir PostgreSQL şeması açar (test bitince silinir) ve backend'i yalnızca genel servisleri üzerinden çalıştırır: uçtan uca demo akışı (miktar, stok, fire ve maliyet toplamları), güvenlik ve roller, sipariş/ana veri kuralları, stok defteri ve satın alma, üretim–kesim–dikim–kalite–sevkiyat kuralları, iade/fason/teslimat/koleksiyon modülleri, raporlar, yedekleme, fatura ve cari hesap, kumaş tonu, transfer iptali, QR demet
takibi ve parça başı ücret, hat ekranı ve hat dengeleme (algoritma 200 rastgele örnekte kaba kuvvet çözümüyle karşılaştırılır),
eşzamanlılık (iki pencere aynı anda aynı işlemi yaptığında yalnızca biri geçer) ve sürüm uyumluluğu (başka sürümün veritabanı
veya yedeği açık bir mesajla reddedilir). `start-desktop.ps1` hızlı açılış için testleri atlar; backend kodu değiştiğinde testleri
ayrıca çalıştırın.

Satır/dal kapsamı (isteğe bağlı, projeye bağımlılık eklemez; rapor `target/site/jacoco/index.html`):

```powershell
mvn -B -ntp "-Dmaven.repo.local=.m2/repository" org.jacoco:jacoco-maven-plugin:0.8.12:prepare-agent test org.jacoco:jacoco-maven-plugin:0.8.12:report
```

Kod `javac -Xlint:all` ile uyarısız derlenir (2 Aralık 2026: backend 251 test, masaüstü 15 test, satır kapsamı %94,8).

Tüm repository'ler SQL ifadelerini `common/infrastructure/database/Sql.java` yardımcısıyla çalıştırır (`Sql.list`, `Sql.one`, `Sql.number`, `Sql.exists`, `Sql.update`, `Sql.insert`). Yazma işlemlerindeki benzersizlik ihlalleri her yerde tutarlı biçimde `DUPLICATE_OPERATION` hatasına çevrilir.

## Proje düzeni

| Konum | İçerik |
| --- | --- |
| `src/main/java/com/regulon` | İş modülleri ve backend servisleri |
| `src/main/resources/db/migration` | Sıralı PostgreSQL migration dosyaları |
| `desktop/src` | JavaFX arayüzü ve görseller |
| `docs` | Mimari, güncel iş akışları ve yedekleme rehberi |

`target`, `tmp`, `.m2`, `.tools`, yerel veritabanları ve kullanıcı fotoğrafları
Git dışında tutulur. Kaynaklar, migration'lar ve paketli örnek ürün
görseli repo içindedir.

Katkı için [CONTRIBUTING.md](CONTRIBUTING.md), teknik ayrıntılar için
[mimari](docs/architecture.md), [masaüstü rehberi](desktop/README.md) ve
[yedekleme rehberi](docs/operations.md) ile devam edin.
