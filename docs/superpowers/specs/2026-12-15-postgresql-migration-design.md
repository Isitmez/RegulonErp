# Regulon: SQLite'tan PostgreSQL'e geçiş (tasarım)

Tarih: 2026-12-15 · Sorumlu: Çağrı (veritabanı) · Durum: onay bekliyor

## Amaç ve neden

Ekip, Regulon'un veritabanını SQLite'tan PostgreSQL'e taşımaya karar verdi. Çağrı bu işin
sahibi. İş iki aşamadan oluşuyor:

1. **Geçiş (bu belge):** Uygulamanın tamamı PostgreSQL üzerinde, bugün nasıl çalışıyorsa
   aynen öyle çalışacak.
2. **Zengin demo verisi (ayrı belge, sonra):** Görselli, varyantlı, bol ve detaylı ürün verisi.
   Geçiş bittikten sonra ayrıca tasarlanacak. Böylece bir şey bozulursa sebebin geçiş mi
   yoksa veri mi olduğu ayırt edilebilir.

## Hedefler

- SQLite tamamen kalkacak. Uygulama yalnızca PostgreSQL ile çalışacak.
- Mevcut otomatik testlerin hepsi PostgreSQL üzerinde geçecek. "Projeyi bozmama" şartı bu
  testlerle ölçülecek.
- Şifreli yedekleme ve geri yükleme özelliği çalışmaya devam edecek.
- Ekipteki herkes PostgreSQL'i tek bir komutla (Docker) ayağa kaldırabilecek.

## Hedef olmayanlar

- Yeni özellik eklemek.
- Arayüzü yeniden tasarlamak.
- Tarih alanlarını gerçek DATE/TIMESTAMP tiplerine çevirmek. Bu ileride yapılabilir.

## Kesinlikle olmaması gerekenler

- **Arayüzün görünümü, ekranlar, ürün kartları, temalar ve uygulama ayarları değişmeyecek.**
  Masaüstü koduna yalnızca "veritabanı bir dosyadır" varsayımının zorunlu kıldığı yerlerde
  dokunulacak (aşağıda listelendi). Bu yerlerde de görünüm aynı kalacak.
- Testleri geçirmek için testleri gevşetmek. Bir test yalnızca SQLite'a özel bir şeyi
  doğruluyorsa, aynı amacı PostgreSQL'de doğrulayacak şekilde değiştirilir; silinmez.
- İş kurallarının (tetikleyicilerin, kısıtların) sessizce kaybolması.

## Bugünkü durum (incelemede bulunanlar)

- Java 21 ve Maven. ORM yok: sorgular elle yazılmış SQL ve düz JDBC kullanılıyor.
  Hepsi ortak `Sql` yardımcı sınıfından geçiyor.
- Şema, projenin kendi migration sistemiyle (`MigrationRunner`) kuruluyor: 22 dosya, yaklaşık
  100 tablo. Her dosyanın sağlama toplamı (checksum) kaydediliyor.
- SQLite'a özel kullanımlar:
  - Tabloların tümü `STRICT`. Kimlikler `INTEGER PRIMARY KEY` (85 tablo).
  - İş kurallarını uygulayan **65 tetikleyici** var, hepsi `RAISE(...)` ile hata veriyor.
    İşin en büyük parçası bu.
  - Büyük/küçük harf duyarsız karşılaştırmalar için 31 yerde `COLLATE NOCASE` var.
  - Tarihler ISO metni olarak tutuluyor ve yaklaşık 55 yerde `strftime` ile üretiliyor.
  - Java tarafında `last_insert_rowid()`, `total()`, `printf()`, `substr/instr` ve SQLite
    hata kodları kullanılıyor (`Sql.translate`).
  - `SchemaIntegrity`, şemayı bellekteki bir SQLite kopyasıyla `sqlite_schema` üzerinden
    karşılaştırıyor.
- "Çalışma alanı = bir .db dosyası" varsayımı birkaç yerde var:
  - `DatabaseConfig` bir dosya yolu tutuyor.
  - Demo modu her açılışta yeni bir dosya oluşturuyor.
  - Geri yükleme, yedeği yeni bir .db dosyasına açıyor.
  - Ürün fotoğrafları veritabanı dosyasının yanındaki bir klasörde duruyor (`ProductImages`).
  - Testler her test için geçici bir klasörde yeni bir dosya açıyor (`BackendTest`).
- Yedekleme: `BackupService` canlı SQLite dosyasının kopyasını alıyor. `BackupEncryption`
  bu kopyayı AES-256-GCM ile şifreliyor.

## Değerlendirilen yaklaşımlar

**Geçiş kapsamı**
- *Tamamen geçiş* **(seçildi, ekip kararı).**
- *İki veritabanını birlikte desteklemek.* Reddedildi: her tarih sorgusunun ve tetikleyicinin
  iki ayrı sürümünü tutmak gerekirdi.

**Yedekleme**
- *pg_dump kullanmak.* Her bilgisayarda bu aracın kurulu olması gerekirdi.
- *Yedeği Java'nın kendisinin alması* **(seçildi).** Dışarıdan bir araç gerekmez. Özellik ve
  testi korunur.
- *Özelliği kaldırmak.* Bir özellik ve testi kaybedilirdi.

## Kararlar

### Ortam
- PostgreSQL, projeye eklenecek bir `docker-compose.yml` ile çalıştırılacak (PostgreSQL 16).
  README'ye kurulum adımları eklenecek.
- Bağlantı bilgileri ortam değişkenlerinden okunacak (`REGULON_DB_URL`, `REGULON_DB_USER`,
  `REGULON_DB_PASSWORD`). Değişken yoksa Docker'daki yerel varsayılanlar kullanılacak.
  *(Claude'un kararı.)*
- `sqlite-jdbc` bağımlılığı kaldırılacak, PostgreSQL JDBC sürücüsü eklenecek.

### Çalışma alanları
- Bugün her çalışma alanı ayrı bir dosya. Yeni yapıda **her çalışma alanı aynı veritabanı
  içinde ayrı bir PostgreSQL şeması (schema)** olacak. Ana çalışma alanı `regulon`, demolar
  `demo_<id>`, geri yüklenen yedekler `restored_<tarih>` adını alacak. Bağlantı açılırken
  `search_path` ilgili şemaya ayarlanacak. *(Claude'un kararı.)*
  - Neden: Demo ve testler her seferinde temiz bir alan istiyor. Şema oluşturmak hızlıdır ve
    ek yetki gerektirmez. Ayrı veritabanı açmak hem daha yavaş olurdu hem de ek yetki isterdi.
- `DatabaseConfig` artık dosya yolu yerine bağlantı bilgisi ve şema adı tutacak.
- Başlatma betiğindeki `-Database` parametresi şema adı alacak.

### Şema çevirisi
- 22 migration dosyası PostgreSQL'e uygun olarak yeniden yazılacak. Numaralar ve adlar aynı
  kalacak. Eski SQLite veritabanlarıyla uyum aranmayacak; zaten her geliştirici yeni ve boş
  bir veritabanıyla başlayacak.
- `INTEGER PRIMARY KEY` yerine `BIGINT GENERATED BY DEFAULT AS IDENTITY` kullanılacak.
  Diğer `INTEGER` alanlar `BIGINT` olacak, çünkü Java bu alanları `long` olarak okuyor.
- `STRICT` kaldırılacak; PostgreSQL tipleri zaten katı.
- Tarihler şimdilik `TEXT` olarak ve aynı ISO biçiminde kalacak. `strftime(...)` yerine
  aynı çıktıyı veren `to_char(... AT TIME ZONE 'UTC', ...)` kullanılacak. *(Claude'un kararı.)*
  - Neden: Java kodu tarihleri metin olarak okuyup yazıyor. Tipi değiştirmek bütün depo
    sınıflarına dokunmak demek ve "bozmama" şartı açısından riskli.
- `COLLATE NOCASE` gereken yerlerde büyük/küçük harf duyarsız karşılaştırma korunacak
  (`citext` ya da `lower(...)` üzerine benzersiz indeks). Hangisinin seçileceği sütun sütun
  uygulama sırasında belirlenecek; davranış aynı kalacak.
- **Tetikleyiciler:** Her `RAISE` tetikleyicisi, aynı kuralı uygulayan bir PL/pgSQL
  fonksiyonu ve tetikleyiciye çevrilecek. Hata mesajları kelimesi kelimesine korunacak,
  çünkü Java tarafı ve testler bu mesajlara bakıyor olabilir.

### Java tarafı
- `SqliteConnectionFactory` yerine `PostgresConnectionFactory` gelecek. Yabancı anahtarlar
  PostgreSQL'de zaten zorunlu olduğundan ayrıca açılmasına gerek yok.
- `Sql.insert`, yeni kaydın kimliğini `RETURNING id` ile alacak.
- `Sql.translate`, PostgreSQL hata kodlarını eşleyecek: `23505` (benzersizlik ihlali) yine
  "kayıt zaten var" hatasına dönüşecek. Tetikleyici hataları da bugünkü karşılıklarına
  eşlenecek.
- Depo sınıflarındaki SQLite'a özel ifadeler PostgreSQL karşılıklarıyla değiştirilecek:
  `strftime`, `total()`, `printf()`, `instr()`. Ayrıca `ON CONFLICT` ve `RETURNING`
  kullanımları kontrol edilecek; ikisi de PostgreSQL'de var ama yazımı biraz farklı.
- `TransactionManager`'daki SQLite'a özel davranış ("IMMEDIATE" işlem modu, bekleme süresi)
  PostgreSQL'deki karşılığıyla değiştirilecek. Eşzamanlılık testi (`ConcurrencyTest`)
  aynı güvenceyi PostgreSQL'de de doğrulamalı.
- `SchemaIntegrity`, karşılaştırmayı `sqlite_schema` yerine PostgreSQL kataloğu üzerinden
  yapacak. Referans şema, geçici bir şemada migration'lar çalıştırılarak kurulacak; iş
  bitince bu şema silinecek. Amaç aynı kalıyor: elle değiştirilmiş bir şemayı fark etmek.

### Yedekleme ve geri yükleme (Java ile mantıksal yedek)
- **Yedek alma:** Çalışma alanının şeması tek bir tutarlı okuma işlemi içinde
  (`REPEATABLE READ`) okunacak. Tablolar yabancı anahtar sırasına göre gezilecek, satırlar
  sürüm bilgisiyle birlikte tek bir dosyaya yazılacak. Bu dosya mevcut `BackupEncryption`
  ile aynen bugünkü gibi şifrelenecek. Şifreleme koduna dokunulmayacak.
- **Geri yükleme:** Yeni bir şema oluşturulacak ve migration'lar orada çalıştırılacak.
  Yedeğin şema sürümü kontrol edilecek (bugünkü `verifyCurrentSchema` mantığı). Ardından
  satırlar yüklenecek ve kimlik sayaçları (identity) en büyük değere ilerletilecek.
  - Yükleme sırasında tetikleyiciler geçici olarak devre dışı bırakılacak. Neden: geçmiş
    veriyi geri yüklerken iş kuralları ikinci kez çalışırsa geçerli kayıtları reddedebilir.
- Eski SQLite yedekleri geri yüklenemeyecek. Uygulama bunu anlaşılır bir mesajla söyleyecek.
- Yedek dosyasının uzantısı `.db` olmaktan çıkacak, `.regulon-backup` olacak.

### Masaüstü tarafında zorunlu küçük değişiklikler (görünüm aynı kalır)
- `RegulonDesktop`: Demo, yeni dosya yerine yeni şema açacak. Geri yüklemede "yeni .db
  dosyasını nereye kaydedeyim" penceresi gereksizleşiyor; yedek otomatik olarak yeni bir
  şemaya açılacak. Seçim penceresindeki dosya filtresi yeni uzantıyı gösterecek.
- `ProductImages`: Fotoğraf klasörü veritabanı dosyasının yanı yerine
  `%LOCALAPPDATA%\Regulon\desktop-assets\<şema>.images` yolunda olacak. Fotoğraflar görünmeye
  devam edecek.
- Bunların dışında masaüstü koduna dokunulmayacak.

### Testler
- `BackendTest` her test için rastgele adlı yeni bir şema açacak, test bitince silecek.
- Testler, Docker'daki PostgreSQL'e (ya da `REGULON_TEST_DB_URL` ile verilen bir sunucuya)
  bağlanacak.
- Başarı ölçütü: backend ve desktop modüllerindeki bütün testler yeşil.

## Uygulamacıya bırakılanlar

- Her tetikleyicinin PL/pgSQL'e çevrilirken nasıl bölüneceği (tablo başına tek fonksiyon ya
  da kural başına bir fonksiyon).
- `NOCASE` sütunları için `citext` mi `lower()` indeksi mi kullanılacağı.
- Yedek dosyasının iç biçimi (ör. satır satır JSON). Sürüm bilgisi taşıması ve şifrelenmeden
  önce tek bir akışa yazılması şart.

## Çalışma şekli

Çağrı ile adım adım, her adımda ne yapıldığı ve neden yapıldığı açıklanarak ilerlenecek.
Önerilen sıra:
1. Docker ile PostgreSQL'i çalıştırmak.
2. Bağlantı katmanı ve `Sql` yardımcı sınıfı.
3. Migration'ları dosya dosya çevirmek; her dosyadan sonra testleri çalıştırmak.
4. Depo sınıflarındaki sorgular.
5. `SchemaIntegrity`.
6. Yedekleme ve geri yükleme.
7. Masaüstündeki zorunlu değişiklikler.
8. README.
