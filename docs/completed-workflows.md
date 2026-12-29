# Tamamlanan ERP iş akışları

Güncel durum: 15 Kasım 2026. Arayüz İngilizcedir. Mevcut V001–V007 migration dosyaları değiştirilmedi; yeni akışlar V008 ile eklenir.

| Menü / ekran | Kullanım |
| --- | --- |
| Warehouse Transfers | Taslak transfer oluşturun, Dispatch transfer ile çıkışı, Receive transfer ile hedef depoya girişi kaydedin. |
| Models & Collections | Sezon/koleksiyon ve ürün kartına bağlı model/teknik not oluşturun veya düzenleyin. |
| Returns & Rework | Sevk kaleminden iade alın; düzeltmeyi tamamlayın, kalite kontrolünde kabul/ret miktarlarını kaydedin. Kabul edilen iade stoğundan değişim sevkiyatı çıkarıp teslim kaydedin. |
| Subcontracting | Fason işi açın, aynı üretime ait devam eden dikim kaydına bağlayın, atölyeye gönderin ve kısmi teslimleri kaydedin. Tam teslim sonrası yetkili kullanıcı anlaşılan ücreti bir kez maliyete işler. |
| Order Details → Timeline & Delivery Date | Teslim tarihi belirleyin; sipariş, üretim, kesim, dikim, kalite, maliyet, iade ve fason olaylarını izleyin. |
| Home → Overdue orders | Teslim tarihi geçmiş, kapatılmamış siparişleri açın. |
| Delivery Tracking | Alıcı, adres ve planlanan sevk tarihini düzenleyin; işlenmiş sevkiyatı teslim edildi olarak kaydedin. |
| Activity History | Kaydı, işlemi ve kullanıcıyı arayın; modüle göre filtreleyin. Geçmişteki mevcut sayfayı PDF/Excel olarak dışa aktarın. |
| Reports | Sipariş, stok, üretim ve maliyet tablolarını PDF/Excel olarak dışa aktarın. Fabric traceability eski lot/rulo raporunu açar. |
| Warehouse Transfers › **Cancel transfer…** | Yola çıkmamış (Waiting to leave) veya yoldaki (On the road) transferi nedenini yazarak iptal edin. Yoldaki miktar kaynak lota (aynı lot, rulo ve ton) geri döner; iptal geri alınamaz, transfer **Cancelled** görünümünde listelenir ve nedeni Activity History'ye yazılır. Teslim alınmış transfer iptal edilemez. |
| Purchasing › Receive goods / Inventory › Receive material | Lot koduna ek olarak isteğe bağlı **Shade** (ton, ör. tedarikçinin boya partisi tonu) girin. Ton lota bağlanır ve değişmez; lot listesi, pastal rulo tablosu ve izlenebilirlik raporu tonu gösterir. |
| Production Planning › iş emri › **Allocate a lot manually** | Aynı siparişin aynı kumaşı başka bir tonla kesilmişse uyarı çıkar; **Approve mixed shade** formunda nedeni yazılarak onaylanır. Onay, kullanıcı ve zamanla kaydedilir, değiştirilemez ve Reports › Traceability'de "· mixed" ile görünür. Otomatik ayırma ve pastal ayırması siparişin tonunda kalır: başka tondaki lotları atlar ve eksik miktarı açık olarak bildirir. |
| **Invoices & Accounts** › **+ Sales invoice** | Onaylanmış, fiyatlı siparişi seçin; satırlar siparişte kilitlenen kurla TRY'ye çevrilmiş olarak gösterilir. Fatura numarası (boş = sıradaki INV-0001), KDV % ve not girin. Fatura ve cari hesap kaydı aynı işlemde oluşur; değiştirilemez ve faturalanmış sipariş iptal edilemez. |
| Invoices & Accounts › **Supplier invoice** | Verilmiş (placed) satın alma siparişine tedarikçinin fatura numarasıyla fatura kaydedin; tutar siparişte kilitlenen kurla TRY'dir. Aynı tedarikçide aynı numara ikinci kez kullanılamaz; faturalanmış satın alma siparişi iptal edilemez. |
| Invoices & Accounts › **Record collection** / **Record payment** | Müşteriden tahsilatı veya tedarikçiye ödemeyi TRY tutar ve referansla (ör. EFT no.) kaydedin. **Customers** / **Suppliers** görünümü fatura, tahsilat/ödeme ve bakiyeyi; seçili hesabın ekstresi yürüyen bakiyeyi gösterir. **Invoices** görünümü tüm faturaları listeler; hepsi PDF/Excel olarak dışa aktarılabilir. |
| Administration › **Create backup** / giriş ekranı › **Restore backup…** | Yedek, yöneticinin belirlediği 12–128 karakterlik yedek parolasıyla şifrelenir (AES-256-GCM) ve ürün fotoğrafları yanına kopyalanır. Giriş ekranındaki **Restore backup…** oturum açmadan yedeği yeni bir çalışma dosyasına fotoğraflarıyla geri yükler; parola olmadan açılamaz, değiştirilmiş dosya reddedilir. Eski şifresiz yedekler de geri yüklenir. |
| **Shop Floor** › **Bundles** | Tamamlanmış kesim partisini seçip **Create bundles** ile demetlere (bundle) bölün (varsayılan 20 adet, 2–100; son demet küçük olabilir). Her demet BND-0001 biçiminde numara, parti kumaşının tek tonu varsa tonu alır. **Print labels** her demet için QR kodlu etiket (sipariş, model, beden, renk, ton, adet, parti) içeren A4 PDF kaydeder. |
| **Shop Floor** › **Scan** | Okuma istasyonu: operatör kartını okutun (Enter), demet etiketini okutun (Enter); demet kartı yapılan ve kalan operasyonları gösterir. Büyük düğmeye tıklayın veya aynı demette tekrar Enter'a basın: vurgulu ilk kalan operasyon kaydedilir. İsteğe bağlı **Rejected pieces** ve neden girilir. Sağda operatörün bugünkü adedi, standart dakikası ve kazancı görünür; tarayıcı olmadan kodlar elle yazılabilir. **Undo scan** bugünkü, demeti bitirmemiş okutmayı siler. |
| **Shop Floor** › **Operators** | Operatör ekleyin/düzenleyin: kart kodu (badge), ad, hat ve aktiflik. Pasif operatör okutma yapamaz. |
| **Shop Floor** › **Piece-rate pay** | Dönem seçip **Show** ile operatör başına adet, standart dakika ve parça başı ücreti, altında operatör × operasyon detayını görün; PDF/Excel dışa aktarın. **Minute rate** standart dakika başına ücreti (₺) değiştirir. |
| **Shop Floor** › **Line balance** | Hat ve model seçin: operasyonlar, hattaki her aktif operatöre bir istasyon düşecek şekilde sırayla gruplanır (darboğaz süresi en küçük olacak biçimde); operatör sayısı operasyondan fazlaysa ek operatörler en yavaş istasyona verilir. Operatörler son 30 günde o makine türünde en çok okutma yapmış olanlardan seçilir. Darboğaz, saatlik/günlük beklenen adet ve denge oranı gösterilir; PDF/Excel olarak dışa aktarılır. |
| **Sewing** › **TV screen** | Hat yanındaki ekran için tam ekran, salt okunur görünüm: günün çıktısı / hedef, verim (yeşil/sarı/kırmızı), saatlik çıktı grafiği, ret ve bekleyen iş. 30 saniyede bir yenilenir; "All lines" seçilirse hatlar 15 saniyede bir döner. Esc ile kapanır. |

## Miktar ve işlem kuralları

- İade, ilk sevkiyatın toplamını geriye dönük değiştirmez. Kalite onaylı iade stoğu ayrı tutulur ve değişim sevkiyatı yalnız bu stoktan düşer. Normal üretimden gelen mamul sayısı ve asıl siparişin karşılanan miktarı artırılmaz.
- İadede kalite kararı bir kez verilir. Ret miktarı değişim sevkiyatına çıkamaz. Fazla miktar, yinelenen kayıt ve yinelenen teslim reddedilir.
- Fason için ayrılan dikim miktarı iç üretimde tekrar tamamlanamaz. Fason teslimi, bağlı dikim ilerlemesini aynı işlemde günceller. Kalite onayı ayrıca verilir; fason teslimi doğrudan mamul stok oluşturmaz.
- Önceki sürümden kalan kısmi fason teslimleri yeniden üretim çıktısı sayılmaz. Dikim bağlantısından sonraki teslimler entegre edilir. Bağlama sırasında kalan miktarın kullanılabilir olması gerekir.
- Fason maliyeti ayrı bir not olarak kalmaz; Costing kayıtlarına bir kez işlenir. Maliyet bağlantısı başarısız olursa gider kaydı da geri alınır.
- İşlem geçmişi başarılı yazmayla aynı transaction içinde kaydedilir. Geçmişi hiç tutulmamış eski düzenlemeler sonradan oluşturulmaz. Security history, Administration ekranında kalır.

**Transfer iptali kuralları (V019).** İptal kaydı (`transfer_cancellations`) değiştirilemez ve silinemez; transferin durum sütunu yeniden yazılmaz, iptal edilmiş olduğu bu kayıttan okunur. Yalnızca teslim alınmamış transfer iptal edilir; yinelenen iptal reddedilir. Yoldaki miktar kaynak lota tek bir giriş hareketiyle döner, böylece lotun fiziksel miktarı gönderimden önceki değerine tam olarak döner.

**Kumaş tonu kuralları (V020).** Ton isteğe bağlıdır ve büyük harfle saklanır; mevcut mal kabul ve kesim akışları tonsuz çalışmaya devam eder. Tonlu lota farklı tonla veya tonsuz lota tonlu giriş reddedilir; tonlu lota tonsuz giriş kabul edilir ve ton korunur. Transfer tonu hedef lota taşır; hedefte aynı lot/rulo başka tonla varsa transfer en baştan reddedilir. Kural kumaş kategorisindeki ve kategorisi girilmemiş malzemelere uygulanır (aksesuar, iplik, etiket, ambalaj ve diğerleri muaf). Bir müşteri siparişinde aynı kumaş için yalnızca açıkça girilmiş tonlar karşılaştırılır: tonsuz lotlar hiçbir zaman çakışmaz. Farklı tondan lot ayırmak yalnızca nedeni yazılmış bir onayla mümkündür; kural veritabanı tetikleyicisiyle de korunur ve iptal edilen kesim partileri sayılmaz.

**Fatura ve cari hesap kuralları (V021).** Defter TRY'dir. Satış faturası onaylanmış (veya üretimdeki/sevk edilen) siparişin tüm satırlarını bir kez kapsar; her satır fiyatlı olmalıdır (fiyat, sipariş onaylanırken ürün fiyat listesinden gelir) ve kur sipariş onayında kilitlenmiştir. Satın alma faturası verilmiş siparişin tüm satırlarını sipariş verilirken kilitlenen kurla kapsar. KDV fatura başına oranla net tutar üzerinden hesaplanır (HALF_UP, kuruş). Siparişin kendi para birimindeki net tutar bilgi amaçlı saklanır (satırlar farklı para birimindeyse boş). Fatura, cari hesap hareketleri, tahsilat ve ödemeler değiştirilemez ve silinemez; düzeltme yeni bir hareketle yapılır. Müşteri bakiyesi = faturalanan − tahsil edilen; tedarikçi bakiyesi = faturalanan − ödenen; negatif bakiye avanstır. Fatura kesme ve tahsilat/ödeme kaydı maliyet yönetimi (MANAGE_COSTING) izni ister; bakiyeleri okuma izni olan herkes görür.

**Atölye (shop floor) kuralları (V022).** Demetleme yalnızca tamamlanmış, aktif iş emrine ait kesim partisinde ve parti başına bir kez yapılır; demetlerin toplamı partinin kesilen adedine her zaman eşittir; elle dikim çıktısı girilmiş parti demetlenemez. Demet, okutma ve tamamlama kayıtları değiştirilemez (veritabanı tetikleyicileri). Okutmada operatör aktif olmalı, modelin dikim rotası bulunmalı ve operasyon sırası rotada yer almalıdır; her operasyon bir demette bir kez okutulur ve her zaman demetin tamamını kapsar; bir demetteki toplam ret demet adedini aşamaz. Ücret okutma anında sabitlenir: adet × standart dakika (SAM) × dakika ücreti ÷ 1000, kuruşa HALF_UP yuvarlanır; dakika ücreti ilk kurulumda maliyet ayarlarındaki dakika maliyetinden alınır ve sonradan değişmesi eski okutmaları etkilemez. Demetin son eksik operasyonu okutulduğunda sağlam adet (demet adedi − demetteki tüm retler) ve retler aynı işlemde, `SewingService`'in kendi ilerleme mantığıyla, partinin yeterli bekleyen adedi olan en eski açık dikim kaydına, okutma tarihi ve o kaydın hattıyla işlenir; parti dikime alınmamışsa son okutma "Receive this batch into sewing first" ile reddedilir. Demetlenmiş partinin dikim kaydına elle çıktı (tekli veya günlük toplu giriş) girilemez: tek doğru kaynak okutmalardır. Yetkili kullanıcı (MANAGE_PRODUCTION) bugünkü, demetini bitirmemiş bir okutmayı geri alabilir; bitmiş demetin okutmaları kalır. Demetleme, demet tamamlama ve geri alma Activity History'ye "Shop Floor" modülüyle yazılır (tek tek okutmalar yazılmaz). Okuma READ_OPERATIONS, değişiklik ve okutma MANAGE_PRODUCTION izni ister.

**Hat dengeleme kuralları.** Plan kaydedilmez, her açılışta hesaplanır. Girdiler: hattın aktif operatörleri, modelin operasyon sırası ve standart dakikaları, hat verimi (üretim planlama ayarı), son 30 günün okutmalarından makine türü başına deneyim ve son 7 okutma gününden ölçülen operatör verimi (kazanılan standart dakika ÷ hat dakikası). Yarım okutulmuş demeti olan modelin operasyonları değiştirilemez; demet bitirilir ya da okutmalar geri alınır.

V019–V022 öncesinde alınmış yedekler yükseltmeden sonra geri yüklenemez; yükseltmeden sonra yeni bir yedek alın.

## Raporların kapsamı

Reports ekranı, servislerden okunan kayıtların bir görüntüsüdür; farklı okumalar tek bir veritabanı anlık görüntüsü değildir. Gerçekleşen maliyetin eksik olabileceği kayıt kapsamı sütunlarıyla gösterilir. Para birimi TRY, saatler İstanbul/UTC+3'tür.

Excel dosyası gerçek XLSX biçimindedir; başlık, sütun genişliği, filtre ve sabit başlık satırı içerir. Kimlikleri ve kullanıcı metinlerini korumak için hücreler metin olarak yazılır; metinler formül olarak çalıştırılmaz. PDF çok sayfalıdır; Unicode isimleri korumak için sayfalar görsel olarak yerleştirilir, metin seçme/arama katmanı içermez. Her iki biçim geçici dosyaya yazılıp başarıyla tamamlanınca hedefe taşınır.

Activity History dışa aktarımı ekrandaki en fazla 50 satırı içerir; kapsam ekranda yazılıdır. Sipariş zaman çizelgesi ve teslimat listesinde de PDF/Excel dışa aktarımı vardır.

## Doğrulama

Önceki isteğe uygun olarak otomatik test kaynakları dağıtıma geri eklenmedi. Yeni kontroller yalnızca Git dışında kalan `tmp` klasöründeki doğrulama araçları ve yeni geçici veritabanlarıyla yapıldı (PostgreSQL'e geçişten önce):

- Fason rezervasyonu, kısmi teslim, tekrar işlem, rollback, üretim aşaması, kalite, maliyet, yetki ve yazma çekişmesi.
- İade kalite kararı, rollback, tekrar karar, fazla sevk, yetki, eşzamanlı stok tüketimi ve değişim teslimi; asıl stok/sipariş miktarlarının korunması.
- İşlem geçmişinde kullanıcı, filtre, sayfalama, yetki, audit hatasında asıl kaydın rollback olması ve eşzamanlı güncellemeler.
- V007 → V008 yükseltmesi, mevcut kaydın korunması ve tekrar açılış.
- Gerçek JavaFX penceresinde 21 menü ekranı, rapor/iade sekmeleri ve sipariş zaman çizelgesi.
- XLSX paketindeki XML dosyalarının ayrıştırılması, Unicode ve formül benzeri metinlerin korunması. Çok sayfalı PDF, Windows PDF okuyucusuyla açılıp görüntüye çevrilerek kontrol edildi.

Derleme doğrulaması, kaldırılmış eski regresyon paketinin çalıştırıldığı anlamına gelmez. Kullanıcı veritabanları ve eski ERP yedeği bu kontrollerde açılmadı.