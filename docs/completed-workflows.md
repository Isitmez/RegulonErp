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

## Miktar ve işlem kuralları

- İade, ilk sevkiyatın toplamını geriye dönük değiştirmez. Kalite onaylı iade stoğu ayrı tutulur ve değişim sevkiyatı yalnız bu stoktan düşer. Normal üretimden gelen mamul sayısı ve asıl siparişin karşılanan miktarı artırılmaz.
- İadede kalite kararı bir kez verilir. Ret miktarı değişim sevkiyatına çıkamaz. Fazla miktar, yinelenen kayıt ve yinelenen teslim reddedilir.
- Fason için ayrılan dikim miktarı iç üretimde tekrar tamamlanamaz. Fason teslimi, bağlı dikim ilerlemesini aynı işlemde günceller. Kalite onayı ayrıca verilir; fason teslimi doğrudan mamul stok oluşturmaz.
- Önceki sürümden kalan kısmi fason teslimleri yeniden üretim çıktısı sayılmaz. Dikim bağlantısından sonraki teslimler entegre edilir. Bağlama sırasında kalan miktarın kullanılabilir olması gerekir.
- Fason maliyeti ayrı bir not olarak kalmaz; Costing kayıtlarına bir kez işlenir. Maliyet bağlantısı başarısız olursa gider kaydı da geri alınır.
- İşlem geçmişi başarılı yazmayla aynı transaction içinde kaydedilir. Geçmişi hiç tutulmamış eski düzenlemeler sonradan oluşturulmaz. Security history, Administration ekranında kalır.

## Raporların kapsamı

Reports ekranı, servislerden okunan kayıtların bir görüntüsüdür; farklı okumalar tek bir veritabanı anlık görüntüsü değildir. Gerçekleşen maliyetin eksik olabileceği kayıt kapsamı sütunlarıyla gösterilir. Para birimi TRY, saatler İstanbul/UTC+3'tür.

Excel dosyası gerçek XLSX biçimindedir; başlık, sütun genişliği, filtre ve sabit başlık satırı içerir. Kimlikleri ve kullanıcı metinlerini korumak için hücreler metin olarak yazılır; metinler formül olarak çalıştırılmaz. PDF çok sayfalıdır; Unicode isimleri korumak için sayfalar görsel olarak yerleştirilir, metin seçme/arama katmanı içermez. Her iki biçim geçici dosyaya yazılıp başarıyla tamamlanınca hedefe taşınır.

Activity History dışa aktarımı ekrandaki en fazla 50 satırı içerir; kapsam ekranda yazılıdır. Sipariş zaman çizelgesi ve teslimat listesinde de PDF/Excel dışa aktarımı vardır.

## Doğrulama

Önceki isteğe uygun olarak otomatik test kaynakları dağıtıma geri eklenmedi. Yeni kontroller yalnızca Git dışında kalan `tmp` klasöründeki doğrulama araçları ve yeni geçici SQLite veritabanlarıyla yapıldı:

- Fason rezervasyonu, kısmi teslim, tekrar işlem, rollback, üretim aşaması, kalite, maliyet, yetki ve yazma çekişmesi.
- İade kalite kararı, rollback, tekrar karar, fazla sevk, yetki, eşzamanlı stok tüketimi ve değişim teslimi; asıl stok/sipariş miktarlarının korunması.
- İşlem geçmişinde kullanıcı, filtre, sayfalama, yetki, audit hatasında asıl kaydın rollback olması ve eşzamanlı güncellemeler.
- V007 → V008 yükseltmesi, mevcut kaydın korunması ve tekrar açılış.
- Gerçek JavaFX penceresinde 21 menü ekranı, rapor/iade sekmeleri ve sipariş zaman çizelgesi.
- XLSX paketindeki XML dosyalarının ayrıştırılması, Unicode ve formül benzeri metinlerin korunması. Çok sayfalı PDF, Windows PDF okuyucusuyla açılıp görüntüye çevrilerek kontrol edildi.

Derleme doğrulaması, kaldırılmış eski regresyon paketinin çalıştırıldığı anlamına gelmez. Kullanıcı veritabanları ve eski ERP yedeği bu kontrollerde açılmadı.