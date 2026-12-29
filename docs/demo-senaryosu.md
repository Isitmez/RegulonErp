# Demo senaryosu (bitirme sunumu)

Süre: yaklaşık 15 dakika. Arayüz İngilizcedir; aşağıda buton adları ekranda göründüğü gibi yazılmıştır. Akış,
tek bir tekstil siparişinin siparişten sevkiyata nasıl ilerlediğini anlatır; her adımda "tek tıkla / tek tabloda"
yapılan işi vurgulayın.

## Hazırlık (sunumdan önce)

1. `.\start-desktop.ps1` ile uygulamayı açın, **Demo workspace** sekmesinden bir parola belirleyip demo
   çalışma alanını oluşturun (kullanıcı `demo-admin`). Demo çalışma alanı her seferinde yeni oluşturulur.
2. Sunumda yeni demo oluşturmak yerine hazırladığınız dosyayı açmak isterseniz:
   `.\start-desktop.ps1 -Database 'demo_…'` (çalışma alanının adını giriş ekranındaki çalışma alanı etiketinden
   kopyalayın).
3. Yedek plan: aynı akışın ekran kaydı videosu ve sabit bir demo çalışma alanının yedeği hazır olsun. İnternet
   gerekmez; her şey bilgisayardaki Docker PostgreSQL sunucusunda çalışır (Docker Desktop açık olmalı).
4. Koyu tema isteniyorsa üst çubuktaki tema düğmesiyle açın; seçim hatırlanır.

## Akış

| # | Ekran | Gösterilecek | Söylenecek ana nokta |
| --- | --- | --- | --- |
| 1 | **Home** | KPI kartları, üretim hattı (Planned → Cut → Sewn → Approved → Shipped), bu ayın cirosu ve marjı | Tüm fabrika tek bakışta; rakamlar canlı veriden. |
| 2 | **Products** | DEMO-TEE kartı: teknik föy, beden × renk varyantları, **Sewing** sekmesinde operasyonlar ve SAM, **Pricing** sekmesinde kademeli fiyat ve marj | Ürün kartı tekstile özgü: gramaj, en, elyaf, standart dakika. |
| 3 | **Orders** | Sipariş defteri (termin, değer, sevk çubuğu) → **Drafts** görünümünde DEMO-SO-POLO-02 → **+ Size × colour grid**: Excel'den blok yapıştırma, canlı toplam ve fiyat kademesi | Tüm siparişler değer ve ilerlemesiyle tek tabloda; yüzlerce adet tek tabloda girilir, fiyat kademeye göre değişir. |
| 4 | **Production Planning** | Board / Timeline, **Plan an order…** | Onaylı sipariş tek tıkla planlanır; süre SAM ve hat kapasitesinden. |
| 5 | **Material Requirements** | Sipariş tablosunda karşılama çubukları; DEMO-SO-SWEAT-03 detayında fleece eksiği; **Buy shortages** ile tedarikçi başına taslak sipariş; **+ New recipe** ile Excel'den reçete | Her siparişin ihtiyacı termin sırasıyla stoktan ve açık siparişlerden karşılanır; eksik ve değeri önceden görülür. |
| 5b | **Purchasing** | Oluşan taslak siparişler, **Place order**, mal kabul | Taslaklar fiyat ve dövizle gelir; kabul rulo rulo yapılır. |
| 6 | **Cutting** | **Ready to lay** listesinde DEMO-SO-SWEAT-03 (Heather grey) → **Plan lay** → **Suggest ratio**: oran, kat, pastal boyu ve kumaş ihtiyacı canlı; fleece stoğu yetmiyor (kırmızı) | Pastal planı birkaç bedeni tek seferde keser; kumaş ihtiyacı ve fire önceden görülür. |
| 7 | **Cutting** | LAY-0002 (XL tişört) → **Complete lay**: top sonu "2" m depoya döner, fire canlı → **Cutting ticket PDF** | Kesim tek işlemde kaydedilir; kesimhaneye demet numaralı föy verilir. |
| 8 | **Sewing** | Bant kartları (çıktı / hedef, verim), 7 günlük grafik → kesimden bekleyenler için **Receive all on line** → **Enter daily output**: **Fill what is left**, ret nedeni | Bir günün tüm üretimi tek tabloda girilir; verim standart dakikadan hesaplanır. |
| 9 | **Quality Control** | **Inspect selected**: AQL örneklemi, hata sayaçları, GEÇTİ/KALDI | ISO 2859-1 örneklem planı ve hata Pareto'su. |
| 10 | **Inventory & Warehouses** | "Needs attention" görünümü, bir malzemenin rulo ve hareketleri, **Start count** → **Counted = expected** → bir satırı değiştir → **Save & post** | Stok sayımı farkları tek tıkla düzeltmeye dönüşür; her hareketin kaynağı izlenir. |
| 11 | **Costing** | Plan–gerçekleşen tablosu, sapma renkleri, iş emri kırılımı → **Post actual costs** | Her iş emrinin maliyeti planla karşılaştırılır; marj öngörülür. |
| 12 | **Shipments** | **Prepare shipment** → koli sayısı → çeki listesi PDF'i | Sevkiyat, paketleme ve belge tek diyalogda. |
| 12b | **Delivery Tracking** | Yoldaki SHP-0002 kartı (taşıyıcı, takip no, termin) → **Mark delivered**; zamanında teslim oranı ve sipariş izi | Teslimat siparişin terminiyle karşılaştırılır; gecikenler ayrı listelenir. |
| 12c | **Returns & Rework** | RET-0003 → **Next step** ile Start rework → Rework done → Quality check → Send replacement | İade, tamir, kalite ve değişim tek ekranda; her adım tek tık. |
| 12d | **Subcontracting** / **Warehouse Transfers** | SUB-0001'e **Record receipt**; **+ Give to workshop** ile dikim partisinden atölyeye iş; transferde **+ Send stock** → **Send now** | Fason ve depo hareketi tek diyalogda; atölyeye verilen adet dikim hattından düşülür. |
| 13 | **Reports** | Dönem seçici; Sales (ciro grafiği, en iyi müşteriler), Production & delivery (ilk geçiş verimi, fire), Inventory (kategori halka grafiği), **Traceability** sekmesinde `NW-JERSEY` araması; bir tabloyu Excel'e aktar | Yönetim raporları tek ekranda; bir kumaş topunun hangi siparişe gittiği saniyeler içinde bulunur. |
| 14 | **Activity History** | Yapılan işlemlerin kullanıcıyla kaydı | Her işlem kim tarafından ne zaman yapıldığıyla izlenir. |

## Demo verisinde neler hazır

- **Siparişler:** DEMO-SO-500 (sevk edilmiş temel akış), DEMO-SO-NORD-01 (müşteri kumaşıyla fason tişört),
  DEMO-SO-SWEAT-03 (beden × renk tablosuyla girilmiş sweatshirt), DEMO-SO-POLO-02 (taslak).
- **Kesim:** LAY-0001 (Nordwear M + L, kesildi, top sonu iade edildi), LAY-0002 (XL, planlı, kumaş rezerve),
  LAY-0003 (siyah sweatshirt S–XL, kesildi; pastal reçeteden verimli). Heather grey sweatshirt pastala hazır ama
  fleece yetmiyor.
- **Dikim:** iki bant (LINE-1 tişört, LINE-2 örme üst giyim), dört günlük çıktı, kesimden bekleyen iki parti.
- **Stok:** minimum seviyeler (boyun etiketi ve poşet minimumun altında; fleece ve ribana açık iş emirlerine
  yetmiyor, satın alma önerisi var), kaydedilmiş bir ay sonu sayımı (CNT-0001: 12 etiket eksik, ribana 1,8 m fazla).
- **Kalite ve sevkiyat:** denetim bekleyen iki dikim partisi, sevke hazır bir sipariş, taslak bir sevkiyat, yolda bir
  sevkiyat (SHP-0002, Ekol) ve zamanında teslim edilmiş DEMO-SHIP-480.
- **Yan süreçler:** üç depo transferi (teslim alınmış, yolda, çıkış bekleyen), Yıldız Konfeksiyon'da iki fason iş
  (SUB-0001 kısmen döndü, SUB-0002 hazırlanıyor), dört iade (değişimi yolda, tamirde, yeni alınmış, hurdaya ayrılmış)
  ve iki koleksiyon (SS27 Summer Essentials, AW26 Autumn Loungewear) ile dört model.
- **Maliyet:** tüm iş emirlerinin planı; kesimi ve dikimi biten işlerin malzeme ve işçilik maliyeti kayıtlı.

## Olası sorular

- **Veriler nerede?** PostgreSQL 16'da; her çalışma alanı ayrı bir şemadır. Sunucu bu
  bilgisayarda (Docker) veya ağdaki başka bir laptopta olabilir; diğer bilgisayarlar giriş ekranındaki **Server…** ile
  aynı verilere bağlanır.
- **Yanlış giriş olursa?** Her işlem tek transaction'dır; kural ihlalinde hiçbir şey kaydedilmez ve kullanıcıya
  neden gösterilir (ör. sayım sırasında hareket gören rulo, rezervin altına düşen sayım).
- **Fire nasıl hesaplanıyor?** Kesimde net tüketim reçeteye eşit tutulur; fazlası fire olarak kaydedilir, top
  sonları depoya döner.
- **Verim nasıl hesaplanıyor?** Çıktı × standart dakika (SAM) ÷ (operatör × çalışma dakikası).
