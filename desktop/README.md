# REGULON masaüstü arayüzü

Arayüz dili İngilizcedir. Sayılar İngilizce biçiminde gösterilir; ana para birimi TRY'dir (USD, EUR, GBP ve eklenen diğer dövizler kur ile TRY'ye çevrilir), saat dilimi İstanbul (UTC+3) olarak korunur. Kullanıcının kaydettiği ürün ve müşteri adları çevrilmez.

JavaFX istemcisi Regulon web sitesiyle aynı marka kimliğini kullanır: mavi `#1E5EFF` → yeşil `#12C48B` gradyanı, lacivert navigasyon, beyaz kart yüzeyleri ve sitedeki üç düğümlü logo. Yazı tipi olarak uygulamaya gömülü Plus Jakarta Sans kullanılır (`resources/com/regulon/desktop/fonts`, SIL Open Font License).

Uygulama açılışında giriş ekranından önce yaklaşık 2 saniyelik bir logo intro'su oynar (`IntroAnimation.java`). Tıklama veya herhangi bir tuş intro'yu geçer; oturumu kapatınca tekrar oynamaz. Otomatik ekran görüntüsü gibi durumlarda `-Dregulon.skipIntro=true` ya da `REGULON_SKIP_INTRO=1` ile kapatılabilir.

Giriş ekranındaki mod sekmeleri (Sign in / Initial setup / Demo workspace) kayan bir seçim göstergesi kullanır (`SegmentedSlider.java`); başlık, buton ve ipucu metinleri ile "Confirm password" alanı mod değişince yumuşak geçişle güncellenir (`LoginTransitions.java`). Aynı kapatma ayarı bu form geçişlerini de anında yapar.

Giriş gönderilince kart geri çekilir ve çalışma alanı açılırken bir yükleme ekranı gösterilir (`LoadingScreen.java`: logo, dönen gradyan halka ve moda göre durum metni; en az ~0,9 sn görünür). Başarılı girişte uygulama kabuğu sıralı bir girişle gelir (`ShellEntrance.java`: kenar menü soldan, üst çubuk yukarıdan, sayfa kartları sırayla aşağıdan yukarı); hata olursa kart hata mesajıyla geri döner. Kapatma ayarı açıkken yükleme ekranı ve giriş animasyonu atlanır. Operasyon merkezinde kayıt sayımları, müşteri/sipariş araması, açık sipariş filtresi, seçili kayıt paneli ve modül kısayolları; doğrudan Ürünler menüsünde fotoğraflı ürün oluşturma, düzenleme ve varyant yönetimi bulunur. Sipariş durumları renkli etiketlerle gösterilir. Rapordaki on ana modül ve destek ekranları korunur. Veriler mevcut backend servislerinden okunur; işlem formları aynı servislerle kayıt yapar.


**Operasyon merkezi (Ana Sayfa):** KPI kartları (açık sipariş, üretimdeki adet, kalite geçiş oranı halkası, sevke hazır adet), Planlanan → Kesim → Dikim → Onay → Sevk adımlarını gösteren animasyonlu üretim hattı, sipariş durumu halka grafiği, son siparişler, son aktivite akışı ve hızlı işlemler (`Dashboard.java`, grafikler `Charts.java`). Kenar menü katlanabilir gruplara ayrılmıştır (Overview, Supply chain, Production, Delivery, Workspace); açık/kapalı durumu hatırlanır.

**Performans notları:** Arka plan işi sırasında giriş, kökü devre dışı bırakmak yerine bir olay filtresiyle engellenir (tüm sahnenin yeniden stillenmesini ve soluklaşmayı önler). Gölgeler `three-pass-box` kullanır; animasyonlu içerikli kartların gölgesi önbelleğe alınmış ayrı bir katmanda çizilir (`Motion.elevate`), böylece sayaç/grafik animasyonları gölgeyi her karede yeniden hesaplatmaz.

**Modern arayüz katmanı:** Kenar menüde aktif öğeye kayan, parlayan bir gösterge vardır (`NavIndicator.java`). Her sayfa geçişinde içerik kartları sırayla aşağıdan belirir (`ShellEntrance.page`). Sayaçlar sıfırdan sayarak gelir, kartlar üzerine gelince hafifçe yükselir, butonlar basınca küçülüp yaylanır (`Motion.java`). Üst çubukta selamlama ile tarih, **Ctrl+K** komut paleti (`CommandPalette.java`: bulanık arka plan, modül/işlem araması, ok tuşları + Enter) ve açık/koyu tema düğmesi bulunur. Tema seçimi hatırlanır (`Theme.java`, `regulon-dark.css`), geçiş yumuşak bir çapraz solmayla yapılır ve tema iletişim kutularına da uygulanır; giriş ekranı her zaman açık temadadır. Arka planda iş sürerken üst çubuğun altında ince bir yükleme çizgisi kayar, bilgilendirme mesajları sağ altta otomatik kapanan bildirimler olarak görünür (`Toast.java`). Yukarıdaki kapatma ayarı bu animasyonları da kapatır.

## Başlatma ve giriş

Güncel iş akışları: [İade, fason, geçmiş ve raporlar](../docs/completed-workflows.md).
Ürün eklemek için doğrudan **Ürünler → + Yeni ürün → Fotoğraf seç** yolunu kullanın.

Proje kökünde PowerShell ile:

```powershell
.\start-desktop.ps1
```

JDK 21 ve Maven gerekir. Betik varsa projedeki taşınabilir JDK 21'i kullanır, yoksa `JAVA_HOME` gerekir. Backend paketini yerel Maven deposuna kurup OpenJFX eklentisiyle arayüzü başlatır. İlk bağımlılık indirmeleri internet gerektirir. Betik her açılışta testleri tekrar çalıştırmaz.

Kod güncellendiğinde açık eski pencere kendiliğinden yenilenmez; kapatıp bu komutla yeniden başlatın.

- **Giriş yap:** Daha önce oluşturduğunuz kullanıcı adı ve parola.
- **İlk kurulum:** Henüz kullanıcısı olmayan çalışma alanında ilk yönetici hesabını oluşturur. Kullanıcı adını ve 12–128 karakterlik parolayı siz belirlersiniz.
- **Örnek sistem:** Ayrı bir yeni dosyada örnek ERP akışını oluşturur. Kullanıcı adı `demo-admin`; parola ekranda sizin belirlediğiniz paroladır. Hazır/gizli ortak parola yoktur. Bu seçenek her kullanıldığında yeni demo oluşturur.

Varsayılan veritabanı `%LOCALAPPDATA%\Regulon\regulon.db` konumundadır. Örnek dosyalar seçili veritabanının üst klasöründeki `demos/demo-<UUID>.db` altında tutulur. Dosyanın tam yolu çalışma alanı etiketinin ipucunda görülür. Önceden oluşturulmuş demo veya farklı bir çalışma alanı için:

```powershell
.\start-desktop.ps1 -Database 'C:\calisma alani\regulon.db'
```

Betik yolu alt sürece `REGULON_DATABASE` ortam değişkeniyle iletir; kapanınca eski ortam değerini geri yükler. Giriş yapılana kadar veritabanı açılmaz. Mevcut çalışma verileri demo oluştururken değiştirilmez. Başarısız bir demo dosyası tanı için kalabilir; tekrar deneme yeni dosya kullanır.

## Ekranlar ve işlemler

| Ekran | Çalışan işlemler |
| --- | --- |
| Ana Sayfa | Genel kayıt sayımları, bu ayın onaylı cirosu, ortalama marj, taslak sipariş değeri, günün kurları ve en çok satan modeller; son siparişler, detay ekranına geçiş, yeni ürün ve sipariş kısayolları |
| Ürünler | Kod/ad araması, fotoğraflı ürün oluşturma ve düzenleme, önizleme, SKU/beden/renk varyantları; **Sewing** sekmesinde dikim operasyonları ve SAM (standart dakika), makine bazında dakikalar, operatör/saat ile günlük kapasite; operasyon düzenleyicide kütüphaneden çoklu seçim, giyim tipine göre standart rota, başka üründen kopyalama ve Excel'den yapıştırma; **Pricing** sekmesinde dövizli fiyat listesi, miktar kademeleri (1+, 500+, 1000+), işçilik/genel gider, beden bazında birim maliyet ve kâr marjı, hedef marjdan fiyat önerisi; **Bulk pricing** ile seçili ürünlere hedef marj ya da yüzde değişim |
| Siparişler | Numara/durum araması, sayfalama, sipariş oluşturma (ardından beden × renk tablosu kendiliğinden açılır), ürün ekleme, taslak miktarı düzenleme, onay ve uygun durumlarda iptal |
| Beden × renk tablosu | Sipariş detayında **+ Size × colour grid**: satırlar renk, sütunlar beden; satır/sütun/genel toplam ve geçerli fiyat kademesi canlı güncellenir, bir sonraki kademeye kaç adet kaldığı gösterilir. Enter/ok tuşlarıyla hücreler arasında gezilir, Excel'den kopyalanan blok Ctrl+V ile yapıştırılır, "Quick fill" bir toplamı beden oranına (1-2-2-1) böler. Kaydetme o ürünün satırlarını tek işlemde günceller; "Save & add another" ile sıradaki ürüne geçilir |
| Sipariş Detayı | Görselli kalemler; **Pricing & margin** (kademeye göre otomatik birim fiyat, TRY gelir/maliyet/marj; onayda kur ve maliyet dondurulur; **Quotation PDF** ile renk ve beden dağılımlı A4 teklif), malzeme, üretim, kalite, maliyet, sevkiyat ve geçmiş sekmeleri |
| Malzeme İhtiyacı | Kalem başına reçete sürümü seçimi, depoya göre ihtiyaç/stok/açık hesaplama, çok malzemeli yeni reçete sürümü |
| Satın Alma | KPI'lar (açık sipariş, açık tutar TL, bu hafta beklenen, geciken, alınması gereken malzeme). **Önerilen satın almalar:** açık iş emirlerinin kalan reçete ihtiyacı (müşteri kumaşı hariç) stok ve açık siparişlerle (taslaklar dahil) karşılaştırılır, eksik tam birime yuvarlanır; son tedarikçi, para birimi ve fiyatla incelenip tedarikçi başına taslak sipariş tek tıkla oluşturulur. **Yeni sipariş diyaloğu:** tedarikçi seçilince son para birimi ve son fiyatlar gelir, satırlar Excel'den yapıştırılabilir, toplam döviz ve TL olarak canlı görünür, beklenen teslim tarihi ve isteğe bağlı hemen sipariş verme. **Mal kabul diyaloğu:** açık miktarlar ve lot kodu dolu gelir, kumaş top sayısı ("3") ya da ölçülen boylarla ("52.3; 48.1") rulolara bölünür, her rulo ayrı stok lotu olur, hepsi tek işlemde kaydedilir. Liste Active / Received / All, durum etiketi, beklenen tarih ve gecikme, döviz/TL tutar ve kabul yüzdesi; fiyat/döviz düzenleme, beklenen tarih, iptal |
| Stok ve Depolar | KPI'lar (stok değeri TL, minimumun altındakiler, üretime yetmeyenler, lot/rulo sayısı). Tüm depolarda malzeme bazında eldeki, kullanılabilir, minimum, yoldaki (açık satın alma), açık iş emirlerinin ihtiyacı, değer ve durum etiketi (Out of stock / Short / Below min / OK); Needs attention / Fabrics / Trims / All görünümleri ve arama. Seçili malzemede **Lots & rolls** (depo, sahibi, rezerve, yaş gün) ve **Movements** (kaynak: satın alma kabulü, kesim, sayım, transfer…; stok ve rezerv değişimi, kullanıcı). **Minimums:** tüm malzemelerin minimum stoku tek tabloda, Excel'den yapıştırma. **Stok sayımı:** depo seçilir, stoklu tüm lot/rulolar beklenen miktarla listelenir; sayılan miktar tabloya girilir ("Counted = expected", arama, Excel), fark ve TL değeri canlı görünür; **Save & post** farkları tek işlemde stok düzeltmesine çevirir. Sayım sırasında hareket gören lotlar işaretlenir ve kaydı engeller |
| Üretim Planlama | **Board / Timeline / List** görünümleri: aşama sütunlarında (Planned → Material prep → Cutting → Sewing → Quality → Ready to ship) ürün görselli kartlar, kesim/dikim/onay ilerleme çubukları, "Late / Due risk / Due soon" etiketleri; zaman çizelgesinde tarih çubukları, termin işaretleri, bugün çizgisi ve çalışılmayan günler. **Plan an order…** onaylı siparişin tüm satırlarını tek tıkla planlar (son reçete, kalan adet, otomatik `PR-0001` numaraları; süre SAM ve hat kapasitesinden). **Line capacity** ile operatör, günlük saat ve haftalık çalışma günü |
| İş emri kartı | Karta tıklayınca açılır: Plan → Kesim → Dikim → Kalite → Sevk adım göstergesi, **Next step** butonu (üretimi başlat, kesim partisi, malzemeleri otomatik ayır, kesimi tamamla, dikime al, dikim ilerlemesi, kalite denetimi, kalite kararı). Formlar numara ve kalan adetle dolu gelir; otomatik ayırma müşteri kumaşını önce, sonra en eski lotu kullanır ve kumaşa fire payı ekler; kesim tamamlama reçeteye tam eşit net tüketimle dolu gelir. Malzeme, kesim, dikim, kalite ve geçmiş sekmeleri |
| Kesim | KPI'lar (kesilecek adet, açık pastal, bu hafta kesilen, 30 günlük kumaş firesi). **Pastala hazır işler:** aynı sipariş, model ve renkteki iş emirleri açık bedenleriyle; kumaş ihtiyacı / stok (yetmiyorsa kırmızı). **Plan lay** diyaloğu: beden başına kat oranı tablosu (Enter/ok, Excel), kat sayısı, pastal boyu, kat başı uç payı ve diğer kumaşlar için tolerans; beden başına adet, kalan, kumaş ihtiyacı (kg kumaşta en ve gramajla çevrilir), reçeteye göre fark, stok yeterliliği ve parça başı pastal canlı hesaplanır. **Suggest ratio** en çok açık parçayı en kısa pastalla (en fazla 8 beden) kesen oran ve katı bulur; pastal boyu reçeteden önerilir. Oluşturma planlı iş emirlerini başlatır, beden başına kesim partisi açar, kumaşı pastala göre, diğer malzemeleri reçeteye göre rezerve eder; eksik malzeme bildirilir ve **Reserve missing** ile sonra tamamlanır. **Complete lay:** malzeme başına rezerve miktar, depoya dönen top sonu girişi, canlı fire; tüm partiler tek işlemde kesilir. **Cutting ticket PDF:** pastal bilgisi, beden/oran/adet, 20'lik demet numaraları, verilecek top/lotlar ve imza alanları. Pastal listesi Active / Completed / All, beden ve rulo sekmeleri |
| Dikim | KPI'lar (dikimdeki adet, kesimden bekleyen, bugünkü çıktı, bugünkü verim). **Bant kartları:** operatör × dakika, bugünkü çıktı / hedef (hattın işinin SAM'i ve maliyet ayarındaki verimle), verim çubuğu ve bant üzerindeki adet; son 7 günün çıktı grafiği. **Kesimden bekleyenler:** bant seçilip **Receive all on line** ile tek tıkla ya da seçili parti teslim alınır. **Devam eden işler:** bant filtresi, banda taşıma. **Daily output** diyaloğu: tüm açık işler tek tabloda, gün ve bant seçimi, tamamlanan/ret adedi ve ret nedeni, "Fill what is left", Excel yapıştırma, canlı toplam ve kazanılan standart dakika; tek işlemde kaydedilir. **Lines:** bantlar tek tabloda (kod, ad, operatör, günlük dakika, aktif) |
| Kalite Kontrol | KPI'lar (denetlenen adet, ilk geçiş verimi, DHU = 100 parçadaki hata, ret, AQL sonuçları; bu ay / 30 / 90 gün), **denetim bekleyenler** ve **karar bekleyenler** listeleri, en sık hataların Pareto grafiği, kategori dağılımı, ürün bazında hata ve DHU, son denetimler. **Denetim diyaloğu:** lot büyüklüğüne göre AQL örneklem planı (ISO 2859-1, normal, seviye II; majör 2.5 / minör 4.0 varsayılan), katalogdan +/- sayaçlarla hata sayımı ve arama, anlık GEÇTİ/KALDI, önerilen kabul/ret (kritik ve majör hatalı parçalar ret); kalan lot önce yalnızca denetlenip ayıklama sonrası karar verilebilir. Ret gerekçesi hatalardan otomatik oluşur; kabulden mamul stok oluşur |
| Maliyet | Plan–gerçekleşen: KPI'lar (planlanan, şu ana kadar gerçekleşen, yapılan işin planına göre sapma %, kaydedilmeye hazır, planı eksik). İş emri tablosu: kesilen/dikilen/adet, plan (kayıtlı tahmin ya da standart maliyet = reçete × güncel malzeme maliyeti + SAM işçiliği), yapılan işin planı (kesilen parçanın malzemesi + dikilen parçanın işçiliği), gerçekleşen (kaydedilene kadar "live"), renkli sapma, öngörülen parça maliyeti ve marj. Seçili iş emrinde malzeme / işçilik / diğer kırılımı. **Record planned costs** tüm iş emirlerinin planını, **Post actual costs** kesimi biten işlerin malzemesini ve dikimi biten işlerin işçiliğini tek tıkla kaydeder; **+ Other cost** baskı, yıkama gibi giderler için. Sipariş bazında özet |
| Sevkiyat | KPI'lar (sevke hazır adet, taslak, yolda, teslim edilen), **sevke hazır siparişler** listesi ve **Prepare shipment** diyaloğu: onaylı mamul satırları sevk edilebilecek adetle dolu gelir (başka taslakta olmayan ve siparişin hâlâ ihtiyaç duyduğu kadar), koli başına adet ve canlı koli sayısı, brüt/net ağırlık, kargo firması ve takip no, alıcı/adres (müşterinin son adresi önerilir), planlanan sevk tarihi, otomatik `SHP-0001` numarası ve isteğe bağlı **hemen sevk et**. Sevkiyatlar Draft → In transit → Delivered aşamalarıyla listelenir (Active / Delivered / All); seçili sevkiyat için sevk et, teslim edildi, paketleme ve teslimat düzenleme, **çeki listesi PDF'i** (koli aralıkları, stil/renk/beden, toplam koli, adet ve ağırlık) ve taslak iptali; içerik renk ve beden dağılımıyla gösterilir |
| Raporlar | Sipariş, stok, üretim ve maliyet tabloları; PDF/Excel dışa aktarımı, lot/rulo izlenebilirliği |
| Yeni iş modülleri | Depolar arası transfer, model/koleksiyon, kalite onaylı iade ve değişim sevkiyatı, dikime/maliyete bağlı fason işler |
| Activity History / Delivery Tracking | Kullanıcılı işlem geçmişi, teslimat ayrıntıları ve teslim kaydı |
| Tanımlar | Müşteri, malzeme, depo ve tedarikçi oluşturma; malzeme rengi (palet), renk varyantı (colourway) üretimi ve TRY maliyet; **Currencies** sekmesinde döviz ve günlük kur girişi; **Operations** sekmesinde operasyon kütüphanesi ile dakika maliyeti ve hat verimliliği (işçilik = SAM × dakika maliyeti ÷ verim); **Defects** sekmesinde kategori ve kritik/majör/minör önem derecesiyle hata kataloğu (31 hazır hata, ekleme, düzenleme, pasife alma); depoyu müşteriye ait (fason/emanet kumaş) yapma; ürün ve fotoğraf yönetimi ayrı Ürünler ekranındadır |
| Yönetim | Yetkili kullanıcı oluşturma, rol/etkinlik değişiklikleri, güvenlik geçmişi, yeni dosyaya yedek oluşturma |

Yeni sipariş, satın alma, üretim, kesim, dikim, kalite ve sevkiyat formlarında belge numarası (`SO-0001`, `PO-0001`, `PR-0001`, `LAY-0001`, `CUT-0001`, `SEW-0001`, `QC-0001`, `SHP-0001`, `CNT-0001`) otomatik önerilir; istenirse değiştirilebilir.

İşlemler mevcut backend kurallarına bağlıdır. İptal, tahmin veya ilerleme gibi her işlem her kayıt durumunda geçerli değildir. Son denetimi backend yapar; başarısız işlem kullanıcıya bildirilir. Backend'deki bütün düzenleme/silme/rezervasyon yardımcı API'leri için ayrı kontrol eklenmiş değildir; tabloda listelenen temel akış uygulanmıştır.

Menü ve işlem kontrolleri oturum izinlerine göre sunulur. Yönetim menüsü yalnızca yetkili kullanıcıya görünür. İzin bilgisi backend'den alınır; gizlenmiş düğme güvenlik sınırı değildir. Backend her işlemde güncel rolü/oturumu yeniden kontrol eder. Oturum geçersizleşirse giriş ekranına dönülür.

## Ürün görselleri

Demo tişörtü için [örnek ürün görseli](src/main/resources/com/regulon/desktop/images/sample-tshirt.png) paketlenmiştir; bu görsel gerçek ürün fotoğrafı iddiası taşımaz. Diğer ürünlerde görsel yoksa bu durum gösterilir.

Kendi fotoğrafınızı eklemek için **Ürünler → ürünü seç → Ürünü / fotoğrafı düzenle** yolunu kullanın. PNG/JPEG, en fazla 10 MB ve 4096 × 4096 piksel kabul edilir. Hatalı dosya geçerli fotoğrafın yerine yazılmaz. Görseller seçili veritabanının yanında `desktop-assets/<veritabanı dosyası>.images/<ürün kimliği>.photo` altında tutulur; farklı çalışma alanlarının fotoğrafları ayrıdır. Ürün kimlikleri uygulama tarafından yönetilir.

Fotoğraflar backend ürün şemasına eklenmemiş yerel yan dosyalardır. Mevcut SQLite yedeği bu dosyaları içermez; çalışma alanını taşırken ilgili `desktop-assets` klasörünü de ayrıca taşıyın. Örnek görselin üretim istemi ve gerçek pencere görüntüleri [güncel iş akışları rehberinde](../docs/completed-workflows.md) bulunur.

## Mimari ve sınırlar

`desktop` ayrı bir Maven projesidir. Kök backend JavaFX'e bağımlı değildir. İstemci SQL/repository/transaction callback kullanmaz. Servisler tek arka plan yürütücüsünde, kontroller FX iş parçacığında çalışır. Yazma sırasında kontroller devre dışıdır; otomatik işlem tekrarı yoktur. SQL nedenleri ve kimlik bilgileri kullanıcıya/loglara eklenmez.

Miktarlar binde birlik tam sayılardan, para kuruştan kayıpsız çevrilir. Formlarda binlik ayırıcı kullanılmaz; miktarlar en fazla üç, para iki ondalık basamak kabul eder. Kumaş kartları yalnızca metre birimli tüketimleri toplar. Maliyet kaydı yokluğu sıfır maliyet sayılmaz. Tarih/saatler TSİ olarak biçimlendirilir.

Rapordaki LAN/sunucu/PostgreSQL önerisi mevcut yerel Java/SQLite mimarisinden farklıdır. Bu çalışma çok bilgisayarlı ortak kullanım, web sunucusu veya tanıtım sitesi eklemez. İade/düzeltme, alıcıya teslim takibi ve fason entegrasyonu güncel iş akışları belgesinde açıklanır. Otomatik çizelgeleme, muhasebe, genel sistem ayarları ve satış siparişine doğrudan bağlı satın alma ilişkisi kapsam dışıdır. Yedekten geri dönüş uygulama kapalıyken yeni dosyaya yapılan mevcut bakım işlemi olarak kalır. Henüz Windows kurulum paketi veya bağımsız yürütülebilir JAR üretilmez.

## Derleme

Kök README içindeki derleme adımlarını kullanın. Bu paylaşımda otomatik test kaynakları bulunmaz.
