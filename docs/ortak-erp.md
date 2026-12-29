# Ortak ERP pilotu (Windows)

Bir işyeri sunucusu Java servisini, PostgreSQL 16'yı ve Caddy 2'yi çalıştırır. Çalışanlar aynı sürümün JavaFX uygulamasını kullanır. Aşağıdaki adresleri işyerinizin gerçek DNS adı, sabit IPv4 adresi ve ağ aralığıyla değiştirin.

## Sunucuda ilk kurulum

1. JDK 21, Maven 3.9+, Docker ve Caddy 2 kurun. Özel DNS üzerinde örneğin `erp.firma.internal` adını sunucunun LAN adresine yönlendirin.
2. Sunucu hesabında `REGULON_DB_PASSWORD` değerini parola yöneticisinden alınan benzersiz bir parolaya ayarlayın. Bu değer ilk PostgreSQL kurulumu ve sonraki ERP servis çalıştırmaları için aynı olmalıdır. Yeni pilotu boş PostgreSQL birimiyle başlatın. Var olan bir birimin parolası ortam değişkeniyle değişmez.
3. Depo kökünde aşağıdaki komutları çalıştırın. İlk komut PostgreSQL'i yalnızca sunucunun geri döngü arabiriminde yayımlar. İkinci komut ilk yöneticinin parolasını terminalde gizli olarak sorar.

```powershell
docker compose up -d --wait
.\start-server.ps1 -BootstrapUser yonetici
.\start-server.ps1
```

4. Sunucuda ikinci bir PowerShell açın. Aşağıdaki örnekte HTTPS erişimini yalnızca işyeri alt ağına verin. Güvenlik duvarı komutunu yönetici oturumunda bir kez çalıştırın. Yönlendiricide port yönlendirme açmayın.

```powershell
$env:REGULON_LAN_HOST = 'erp.firma.internal'
$env:REGULON_LAN_IP = '192.168.10.5'
$env:REGULON_LAN_CIDR = '192.168.10.0/24'
New-NetFirewallRule -DisplayName 'REGULON ERP LAN' -Direction Inbound -Action Allow -Protocol TCP -LocalPort 443 -LocalAddress $env:REGULON_LAN_IP -RemoteAddress $env:REGULON_LAN_CIDR -Profile Domain,Private
caddy run --config deploy/Caddyfile --adapter caddyfile
```

Java servisi 127.0.0.1:8181 üzerinde dinler. Caddy, HTTPS isteklerini belirtilen LAN adresinde kabul eder ve kaynak adresi belirtilen alt ağın dışındaysa reddeder. PostgreSQL ve Java servis portlarını güvenlik duvarında açmayın. Pilot boyunca sunucu ve Caddy işlemleri açık kalmalıdır.

## Çalışan bilgisayarları

Sunucunun Caddy veri klasöründeki `pki/authorities/local/root.crt` **açık sertifikasını** dağıtın. Sertifika parmak izini sunucu yöneticisiyle doğrulayın. İstemcide uygulamanın kullandığı Java çalışma zamanının güven deposuna içe aktarın. Paketli uygulamada güven deposu paketin kendi `runtime/lib/security/cacerts` dosyasıdır. Aşağıdaki örnek JDK ile kaynak koddan çalıştırma içindir.

```powershell
& "$env:JAVA_HOME/bin/keytool.exe" -importcert -cacerts -alias regulon-isyeri -file .\root.crt
$env:REGULON_SERVER_URL = 'https://erp.firma.internal'
.\start-desktop.ps1
```

Kurulu uygulamada aynı URL'yi kullanıcı ortam değişkeni olarak kaydedip uygulamayı yeniden başlatın. Çalışan bilgisayarına PostgreSQL parolası verilmez. Sunucu adresi ayarlıyken masaüstü yalnızca kişisel hesapla giriş sunar. Sunucu erişilemezse bağlantı hatası gösterir.

## Hesaplar, yedekler ve kabul

Yönetici **Administration** ekranından çalışan oluşturur ve görev rollerini seçer. Roller birlikte kullanılabilir. **VIEWER** tüm departmanların operasyon kayıtlarını okur. Yönetim paneli, kullanıcı listesi, güvenlik kayıtları ve yedekler yöneticiye ayrılmıştır. Rol değişiminden sonra çalışan yeni izinleriyle tekrar giriş yapar.

Fatura, tahsilat ve ödeme kaydı için **Accounting staff** rolü gerekir. Önceden **Production manager** rolüyle bu işlemleri yapan çalışanlara yönetici, gerekiyorsa muhasebe rolünü de atamalıdır.

Sunucu yedekleri varsayılan olarak sunucunun çalışma klasöründeki `backups` dizininde, istenirse `REGULON_BACKUP_DIR` altında oluşur. Ortak ürün fotoğrafları veritabanına kaydedilir ve bu yedeğe dahildir. İlk pilotta boş bir ortak çalışma alanı kullanın. Eski yerel fotoğraflar ve SQLite verileri kendiliğinden taşınmaz.

İki bilgisayarla kabul için yönetici bir depo çalışanı oluşturur. Çalışan stok hareketi kaydeder, yönetici aynı hareketi görür. Çalışan üretim kaydını okuyabilmeli, düzenleyememeli ve yönetim panelini menüde veya aramada bulamamalıdır. Yönetici rolü kaldırdıktan sonra eski oturumdan yazmanın, hesabı kapattıktan sonra okumanın da reddedildiğini doğrulayın.
