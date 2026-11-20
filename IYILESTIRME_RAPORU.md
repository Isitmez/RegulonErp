# REGULON ERP — Eksikler, Taslak Noktalar ve İyileştirme Yol Haritası

**Tarih:** 20 Kasım 2026  
**Kapsam:** Backend (`src/main/java/com/regulon`), Veritabanı Şeması (`V001`–`V012`), JavaFX Masaüstü Arayüzü (`desktop/src`) ve Proje Dokümantasyonu (`docs/`, `README.md`)

Bu rapor, yeni özellik ve modül geliştirmelerine başlamadan önce projede **yarım kalmış**, **backend'de yazılıp arayüze bağlanmamış**, **taslak/eksik bırakılmış** veya **henüz tasarlanmamış** noktaları öncelik sırasına göre listeler.

---

## Öncelik Özeti

| Öncelik | Kategori | Durum / Etki |
| :--- | :--- | :--- |
| **1. Öncelik** | Arayüz, Biçimlendirme ve Gösterim Kusurları | Doğrudan kullanıcıya yansıyan görsel/format hataları (Hızlı kazanım) |
| **2. Öncelik** | Backend'de Hazır Olup Arayüze (UI) Bağlanmamış İşlemler | Servis katmanında hazır olan CRUD ve detay metotlarının ekrana taşınması |
| **3. Öncelik** | Yarım Kalan İş Akışları, Demo Verisi ve Denetim (Audit) | Modüller arası bütünlük, güvenlik/parola akışı ve demo kapsamı |
| **4. Öncelik** | Yedekleme, Görsel Saklama, Test ve Dağıtım Altyapısı | Veri güvenliği, regresyon testleri ve kurulum/paketleme |
| **5. Öncelik** | Henüz Tasarlanmamış Büyük ERP Yetenekleri | Orta-uzun vadeli mimari geliştirmeler |

---

## 1. Öncelik: Mevcut Kod ve Arayüzdeki Doğrudan Kusurlar (Hızlı Düzeltmeler)

Mevcut işleyişte kullanıcı ekranına doğrudan hatalı veya eksik yansıyan, kısa sürede düzeltilebilecek noktalar:

### 1.1. [Tamamlandı] Para Birimi Gösterim Hatası (`TRY / ₺` Yerine `$` Görünmesi)
- **Konum:** `desktop/src/main/java/com/regulon/desktop/Display.java` (`Display.money(long minor)` — satır 13–22)
- **Sorun:** `NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-US"))` kullanıldığı ve `Currency.getInstance("TRY")` atanmadığı için tüm TRY tutarları ekranda **`$` (ABD Doları)** sembolüyle gösteriliyordu.
- **Durum:** Para birimi biçimlendiricisine `Currency.getInstance("TRY")` ve `₺` sembolü tanımlanarak düzeltildi.

### 1.2. [Tamamlandı] Arayüz Metinlerinde Karakter Kodlama (`?`) Bozuklukları
- **Konumlar:**
  - `desktop/src/main/java/com/regulon/desktop/RegulonDesktop.java` (satır 132–133: `12–128 characters`, satır 167: `Jump to module…`, satır 223: `Search orders or customers…`, satır 276: `Search order number…`, satır 312: `← Back to orders`)
  - `desktop/src/main/java/com/regulon/desktop/ModuleScreens.java` (satır 90: `Select…`, satır 248: `← Back to warehouse balances`, satır 432: `Password (12–128 characters)`)
- **Sorun:** Tire (`–`), üç nokta (`…`) ve sol ok (`←`) karakterleri kaynak kodda `?` olarak bozulmuş durumdaydı.
- **Durum:** Tüm bozuk `?` karakterleri orijinal Unicode karşılıklarıyla (`–`, `…`, `←`) güncellendi.

### 1.3. [Tamamlandı] Tablolarda Kayıt/Kullanıcı Adı Yerine Ham `ID` Gösterilen Alanlar (`#ID · Kod/Ad` Hibrit Formatı)
- **Warehouse Transfers (`TransferSubcontractScreens.java`):** `Transfer`, `Source lot` ve `Destination` sütunları `#ID · Depo / Malzeme / Lot / Rulo` hibrit formatına geçirildi; ayrıca **Subcontracting** tablosundaki `Job`, `Production`, `Supplier` ve `Sewing link` sütunları `#ID · Kod/Ad` olarak düzenlendi.
- **Returns & Rework (`CollectionReturnScreens.java`):** `Return no.`, `Shipment item`, `Warehouse`, `Variant`, `Dispatch` ve `Release` sütunları `#ID · Kod/SKU` hibrit formatıyla eşleştirildi.
- **Cutting (`ModuleScreens.java`):** Kesim partileri ve malzeme tahsisleri tablosunda `Allocation` (`#ID`) ve `Lot` (`#ID · Malzeme / Lot / Rulo`) hibrit formatına geçirildi.
- **Shipments (`ModuleScreens.java`):** Sevkiyat listesi, sevkiyat kalemleri (`Finished stock`: `#ID · Üretim No / Varyant SKU`) ve mamul seçim kutusu `#ID · Kod` formatına geçirildi.
- **Order Details → Timeline & Activity History (`Fulfillment.java`, `FulfillmentRepository.java`, `FulfillmentScreens.java`, `ActivityRepository.java`):** Zaman çizelgesi, geciken siparişler ve işlem geçmişinde kullanıcı ve sipariş referansları `#ID · username` / `#ID · orderNumber` hibrit formatına dönüştürüldü.

---

## 2. Öncelik: Backend'de Hazır Olup Arayüze (UI) Bağlanmamış İşlemler

Backend servislerinde ve veritabanı katmanında eksiksiz yazılmış, ancak JavaFX masaüstü arayüzünde karşılığı/butonu bulunmayan metotlar:

### 2.1. [Tamamlandı] Tanımlar (Master Data) Düzenleme (Update) Ekranları
- **Konum:** `ModuleScreens.java` (`definitions()`) ve `EntryForm.java`
- **Bağlanan Backend Metotları:**
  - `CustomerService.update(session, id, code, name, email, phone)`
  - `SupplierService.update(session, id, code, name, email, phone)`
  - `MaterialService.update(session, id, code, name, unit)`
  - `WarehouseService.update(session, id, code, name)`
- **Durum:** Müşteri, Malzeme, Depo ve Tedarikçi sekmelerine seçili kaydı düzenleme (`Edit customer`, `Edit material`, `Edit warehouse`, `Edit supplier`) butonları ve mevcut değerleri doldurulmuş formlar eklendi; `Suppliers` tablosuna eksik olan `Email` ve `Phone` sütunları eklendi ve tüm tablolarda `Code` sütunu `#ID · Kod` hibrit formatına geçirildi.

### 2.2. [Tamamlandı] Taslak Sipariş, Satın Alma ve Sevkiyat Kalemi Silme / Güncelleme
- **Müşteri Siparişi (`OrderService.java` / `RegulonDesktop.java` / `DesktopQueries.java` / `ModuleScreens.java`):**
  - `OrderService.removeLine(session, lineId)` için taslak sipariş detayına `Remove line` butonu eklendi.
  - `OrderService.search` metodunun `customerId` parametresi `DesktopQueries.orders` üzerinden Siparişler ekranındaki yeni müşteri filtreleme kutusuna (`All customers` / `#ID · Müşteri Adı`) bağlandı.
- **Satın Alma Siparişi (`PurchaseService.java` / `ModuleScreens.java`):**
  - Taslak satın alma siparişlerinin malzeme kalemleri paneline `Edit line quantity` (`PurchaseService.updateLine`) ve `Remove line` (`PurchaseService.removeLine`) butonları eklendi; ayrıca ana işlem butonlarına durum koşulları (`DRAFT` / `ORDERED` / `PARTIALLY_RECEIVED`) bağlandı.
- **Sevkiyat (`ShipmentService.java` / `ModuleScreens.java`):**
  - Taslak sevkiyatların kalemler paneline `Edit item quantity` (`ShipmentService.updateItem`) ve `Remove item` (`ShipmentService.removeItem`) butonları eklendi.

### 2.3. [Tamamlandı] Üretim, Dikim, Kalite ve Maliyet Detay Görünümleri
- **Dikim İlerleme Geçmişi ve Ret Nedenleri (`SewingService.history` / `ModuleScreens.java`):** Dikim ekranında bir kayıt seçildiğinde kısmi ilerlemeleri ve `rejectionReason` (ret gerekçesi) alanını gösteren **Sewing progress & rejection reasons** alt tablosu eklendi.
- **Kalite Karar Geçmişi ve Ret Nedenleri (`QualityService.history` / `ModuleScreens.java`):** Kalite kontrol ekranında bir denetim seçildiğinde verilen kararları ve ret gerekçelerini gösteren **Quality decisions & rejection reasons** alt tablosu eklendi.
- **Malzeme Bazlı Maliyet Kırılımı (`CostingService.getEstimate` & `getMaterialPosting` / `ModuleScreens.java`):** Costing ekranına tahmini (**Cost estimate breakdown**) ve gerçekleşen (**Actual material cost lines**) malzeme bazlı birim/toplam maliyet satırları tabloları eklendi.
- **Üretim Yarı Mamul (WIP) ve Durum Geçmişi (`ProductionService.wip` & `history` / `RegulonDesktop.java`):** Üretim Planlama ekranında seçili üretim emri için **Work-in-progress (WIP)** özeti ve **Production stage history** aşama geçiş geçmişi tablosu eklendi.

### 2.4. [Tamamlandı] Kritik Stok Uyarısı (Low Stock) ve Stok Rezervasyon/Tüketim Araçları
- **Konum:** `StockService.java`, `RegulonDesktop.java`, `ModuleScreens.java` ve `Display.java`
- **Bağlanan Backend Metotları:** `lowStock`, `consume`, `reserve`, `release`, `consumeReserved`, `getReservation`
- **Durum:** Depo bakiyeleri ekranına eşik değere göre kritik stok sorgulayan **Low-stock check** aracı eklendi; **Lots & Rolls** ekranına malzeme sütunu, seçili lot üzerinde manuel stok tüketimi (`Consume stock`), stok rezervasyonu (`Reserve stock`), lot rezervasyon listesi (`Lot reservations`) ve aktif rezervasyonu serbest bırakma (`Release reservation`) / tüketme (`Consume reserved`) aksiyonları eklendi.

---

## 3. Öncelik: Yarım Kalan İş Akışları, Demo Verisi ve Denetim (Audit)

### 3.1. [Tamamlandı] Örnek Sistemin (`ErpDemo`) V006–V008 Modüllerini Kapsamaması
- **Konum:** `src/main/java/com/regulon/demo/ErpDemo.java` (`populate` & `populateExtendedModules`)
- **Durum:** Mevcut 500 adetlik tişört demo senaryosunun çıktıları (`DemoResult`) korunarak `V006`–`V008` modüllerinin tamamı için birbirine bağlı örnek iş akışı eklendi:
  - **Model & Collections** (`DEMO-SS26` koleksiyonu ve `DEMO-MDL-TEE` model kartı)
  - **Warehouse Transfers** (`DEMO-ATELIER` ikincil deposu, `DEMO-TRF-01` tamamlanmış ve `DEMO-TRF-02` yolda transfer)
  - **Returns & Rework** (`DEMO-RET-01` iade, tamir, kalite serbest bırakma ve `DEMO-REP-01` değişim sevkiyatı)
  - **Subcontracting** (`DEMO-SO-SUB` ek siparişi, `DEMO-PROD-SUB` 20 adetlik ek üretim, `DEMO-SUB-01` fason iş emri, dikim bağlantısı, teslim alma ve maliyet kaydı)
  - **Delivery Tracking & Order Schedule** (Sipariş teslim tarihi ve `DEMO-SHIP-480` teslimat onayı)

### 3.2. [Tamamlandı] Ürün Varyantı Düzenleme ve Reçete (BOM) İçeriği Görüntüleme
- **Varyant Güncelleme (`ProductService.java`, `ProductVariantRepository.java`, `ProductCatalog.java`):** `ProductVariantRepository.update` ve `ProductService.updateVariant` (`VARIANT_UPDATED` işlem geçmişi kaydıyla) eklendi; **Products** ekranındaki varyantlar tablosunun altına seçili varyantı düzenleyen **`Edit variant`** butonu bağlandı.
- **BOM Bileşenlerini Görüntüleme (`ModuleScreens.java`):** `Material Requirements` ekranında sipariş kalemleri için seçilen BOM sürümlerinin içerdiği malzemeleri, birimleri ve birim başına tüketim miktarlarını (`BomVersion.components()`) gösteren **Selected BOM components (per unit)** tablosu eklendi.

### 3.3. [Tamamlandı] Kullanıcı Parolası Değiştirme ve Sıfırlama Akışı
- **Konum:** `AuthService.java`, `SecurityRepository.java`, `RegulonDesktop.java`, `ModuleScreens.java` ve `Display.java`
- **Durum:**
  1. Giriş yapmış herhangi bir kullanıcının sol menüdeki **`Change password`** butonu üzerinden mevcut parolasını doğrulayarak kendi parolasını değiştirmesi (`AuthService.changePassword`, `PASSWORD_CHANGED` güvenlik denetimi kaydıyla) sağlandı.
  2. Yöneticinin **Administration** ekranındaki **`Reset password / unlock`** butonu üzerinden seçili kullanıcının parolasını sıfırlaması, kilitlenmeyi (`failed_attempts` / `locked_until`) kaldırması ve aktif oturumlarını düşürmesi (`AuthService.resetPassword`, `PASSWORD_RESET` güvenlik denetimi kaydıyla) sağlandı.

### 3.4. [Tamamlandı] İşlem Geçmişi (Activity History) ve Güvenlik Denetimi Eksikleri
- **Fason İş Açılışının Kaydedilmesi (`SubcontractService.java`):** `SubcontractService.create` içine `ActivityRepository.record(..., "Subcontracting", "CREATED", ...)` çağrısı eklenerek yeni fason iş emirlerinin işlem geçmişine düşmesi sağlandı.
- **Güvenlik Geçmişi Detayları (`ModuleScreens.java`):** **Administration → Security history** tablosuna denetim kaydı numarası (`#ID`), işlemi yapan kullanıcı (`Actor`: `#ID · username`) ve etkilenen hedef kullanıcı (`Target user`: `#ID · username`) sütunları eklendi.

---

## 4. Öncelik: Yedekleme, Görsel Saklama, Test ve Dağıtım Altyapısı

### 4.1. [Tamamlandı] Yedekten Geri Yükleme (Restore) Arayüzünün Bulunmaması
- **Konum:** `SqliteSnapshots.java`, `RegulonDesktop.java` ve `ModuleScreens.java`
- **Durum:** Hem ilk giriş (Login) ekranındaki çalışma alanı çubuğuna (**`Restore backup…`**) hem de **Administration** ekranına (**`Restore backup to new file`**) `SqliteSnapshots.restore` tabanlı geri yükleme akışı eklendi. Giriş ekranından yedek geri yüklendiğinde aktif çalışma alanı otomatik olarak geri yüklenen yeni veritabanına geçiş yapıyor.

### 4.2. [Tamamlandı] Ürün Fotoğraflarının Yedekleme Dışında Kalması
- **Konum:** `desktop/src/main/java/com/regulon/desktop/ProductImages.java` ve `ModuleScreens.java`
- **Durum:** `ProductImages.exportTo` ve `ProductImages.copyAssets` metotları eklendi. Yedek oluşturulduğunda (`Create backup`) aktif çalışma alanındaki ürün fotoğrafları (`desktop-assets/<db>.images/*.photo`) yedek dosyasının yanındaki `desktop-assets` klasörüne otomatik olarak kopyalanıyor; yedekten geri yükleme (`Restore backup`) yapıldığında ise fotoğraflar yeni çalışma alanına eksiksiz taşınıyor.

### 4.3. [Tamamlandı] Otomatik Birim ve Entegrasyon Test Paketi (`src/test`) Eksikliği
- **Konum:** `pom.xml`, `desktop/pom.xml`, `src/test/java/com/regulon/...` ve `desktop/src/test/java/com/regulon/desktop/...`
- **Detaylı Plan:** [TEST_PAKETI_PLANI.md](TEST_PAKETI_PLANI.md)
- **Durum:** JUnit 5 (`5.11.4`) ve `maven-surefire-plugin` (`3.6.1`) yapılandırıldı; `@TempDir` izolasyonu ile çalışan 4 katmanlı 5 test sınıfı (`DomainValidationAndMoneyTest`, `DatabaseAndBackupIntegrationTest`, `AuthAndSecurityIntegrationTest`, `ErpEndToEndWorkflowTest`, `DesktopFormattingAndAssetsTest`) oluşturuldu ve doğrulandı.

### 4.4. [Tamamlandı] Dokümantasyon ve Dağıtım Paketi Eksikleri
- **Detaylı Plan:** [DAGITIM_VE_DOKUMANTASYON_PLANI.md](DAGITIM_VE_DOKUMANTASYON_PLANI.md)
- **Katkı Rehberi (`CONTRIBUTING.md`):** `README.md` içinde referans verilen [CONTRIBUTING.md](CONTRIBUTING.md) dosyası mimari, migration, hibrit gösterim ve test standartlarıyla kök dizinde oluşturuldu.
- **Bağımsız Çalıştırılabilir Paket (`RegulonERP.exe`):** `DesktopLauncher.java` başlatıcı sınıfı, `desktop/pom.xml` manifest yapılandırması ve JDK 21 `jpackage` tabanlı [build-release.ps1](build-release.ps1) betiği oluşturularak son kullanıcı için Java/Maven gerektirmeyen `dist/RegulonERP/RegulonERP.exe` ve `dist/RegulonERP-win-x64.zip` üretimi sağlandı.

---

## 5. Öncelik: Henüz Tasarlanmamış (Kapsam Dışı Bırakılmış) Büyük ERP Modülleri

Dokümantasyonda (`desktop/README.md` satır 76) mevcut sürümün kapsamı dışında bırakıldığı belirtilen, orta ve uzun vadede tasarlanabilecek yeni mimari özellikler:

### 5.1. [Tamamlandı] Malzeme İhtiyacından (MRP) Doğrudan Satın Alma Talebi / Siparişi Üretimi
- **Konum:** `V009__mrp_purchase_links.sql`, `MigrationRunner.java`, `MrpPurchaseLink.java`, `MaterialRequirementsService.java`, `PurchaseService.java`, `PurchaseRepository.java`, `ModuleScreens.java`, `ErpDemo.java` ve `ErpEndToEndWorkflowTest.java`
- **Uygulanan Mimari ve İyileştirme Adımları:**
  1. **Veritabanı İzlenebilirlik Şeması (`V009__mrp_purchase_links.sql`):** Müşteri siparişi (`customer_orders`), hedef depo (`warehouses`) ve üretilen satın alma siparişi (`purchase_orders`) arasında değişmez (immutable trigger korumalı) `mrp_purchase_orders` bağlantı tablosu oluşturuldu. Aynı müşteri siparişinin eksik malzemelerinin birden fazla tedarikçiye ayrı satın alma siparişleri olarak bölünebilmesi desteklendi.
  2. **Mükerrer Sipariş Koruması ve Kalan Net İhtiyaç Hesabı (`openPurchaseQuantities` & `createPurchaseOrder`):** Bir müşteri siparişi için açılmış aktif (`DRAFT`, `ORDERED`, `PARTIALLY_RECEIVED`) MRP satın alma siparişlerindeki henüz teslim alınmamış miktarlar (`quantity - received_qty`) malzeme bazında hesaplanarak toplam eksikten (`shortageQty`) otomatik düşüldü. Böylece hem aynı eksik için yanlışlıkla mükerrer sipariş açılması engellendi hem de eksik malzemeleri farklı tedarikçilere bölerken kalan net ihtiyaçların otomatik önerilmesi sağlandı.
  3. **Sipariş Zaman Çizelgesi (Order Timeline) ve İşlem Geçmişi Entegrasyonu:** MRP'den satın alma siparişi üretildiğinde (`CREATED_FROM_MRP` / `MRP_PO_CREATED`), sipariş tedarikçiye geçildiğinde (`MRP_PO_ORDERED`), mal kabulü yapıldığında (`MRP_PO_PARTIALLY_RECEIVED` / `MRP_PO_RECEIVED`) veya iptal edildiğinde (`MRP_PO_CANCELLED`) müşteri siparişinin zaman çizelgesine (`operational_audit`) otomatik izlenebilirlik kayıtları düşüldü.
  4. **Masaüstü Arayüzü ve Doğrudan `Purchasing` Yönlendirmesi (`ModuleScreens.java`):**
     - **Material Requirements** ekranındaki karşılaştırma tablosuna `Ordered (open PO)` ve `Net to order` sütunları ile **`+ Create purchase order from shortages`** aksiyon butonu eklendi.
     - Formda kalan net eksik miktarların otomatik doldurulması ve sipariş oluşturulduğunda alt tablo kalabalığı yaratmadan **doğrudan `Purchasing` ekranına yönlendirme** yapılması sağlandı.
     - **Purchasing** ekranındaki satın alma siparişleri tablosuna **`Source order (MRP)`** (`#ID · Sipariş No` / `Manual`) ve **`Target warehouse`** (`#ID · Depo Adı`) sütunları eklendi; mal kabul (`Receive goods`) formunda MRP hedef deposunun otomatik seçili gelmesi sağlandı.

---

### 5.2. [Tamamlandı] Genel Sistem Ayarları Ekranı (`Settings`)
- **Konum:** `V010__system_settings.sql`, `MigrationRunner.java`, `DocumentType.java`, `SystemSettings.java`, `SystemSettingsInput.java`, `SettingsRepository.java`, `SettingsService.java`, `RegulonDesktop.java`, `ModuleScreens.java`, `Icons.java`, `TransferSubcontractScreens.java`, `CollectionReturnScreens.java`, `ExportActions.java` ve `ReportExport.java`
- **Uygulanan Mimari ve İyileştirme Adımları:**
  1. **Veritabanı Sistem Ayarları Şeması (`V010__system_settings.sql`):** Silinmeye karşı trigger korumalı (`trg_system_settings_no_delete`), tek satırlık (`id = 1`) ve `STRICT` tipli `system_settings` tablosu oluşturuldu. Şirket adı, iletişim bilgisi, rapor antet başlığı, varsayılan para birimi (`TRY`), varsayılan malzeme birimi (`METER`/`PIECE`/`KILOGRAM`), varsayılan kritik stok eşiği, varsayılan üretim termin süresi (gün) ve 10 farklı evrak türünün numara önekleri (`SO-`, `PO-`, `PROD-`, `CUT-`, `SEW-`, `QC-`, `SHP-`, `TRF-`, `RET-`, `SUB-`) veritabanı düzeyinde kalıcı hale getirildi.
  2. **Akıllı Sıradaki Evrak Numarası Üretici (`SettingsService.suggestNextNumber`):** Her evrak türü için ilgili tablodaki en yüksek kayıt sırasını ve tanımlı öneki birleştirip çakışma kontrolü yaparak sıradaki boş evrak numarasını (`SO-001`, `PO-002`, `PROD-003` vb.) otomatik öneren servis katmanı yazıldı.
  3. **Sol Menüde Bağımsız `Settings` Ekranı (`RegulonDesktop.java` & `ModuleScreens.java`):** Sol navigasyon menüsünde **Administration** altına bağımsız **`Settings`** menüsü eklendi. Ekranda şirket/rapor profili, operasyonel varsayılanlar, 10 evrak şablonunun canlı sıradaki numara önizlemesi ve **`Edit company & operational defaults`** ile **`Edit document number prefixes`** düzenleme formları sunuldu.
  4. **Tüm Evrak Formları, Üst Çubuk (Topbar) ve PDF Rapor Anteti Entegrasyonu:**
     - Sipariş, satın alma (manuel ve MRP), üretim planlama, kesim, dikim, kalite kontrol, sevkiyat, depo transferi, müşteri iadesi ve fason iş oluşturma pencerelerinde evrak numaralarının ve varsayılan üretim bitiş tarihlerinin otomatik doldurulması sağlandı.
     - Yeni malzeme kartı açılışında varsayılan birim, kritik stok kontrolünde (`Low-stock check`) varsayılan eşik değer otomatik seçili/dolu hale getirildi.
     - Uygulama üst çubuğunda (`topbar`) ve dışa aktarılan **PDF raporlarının** üst antetinde (`ReportExport.java`) sistem ayarlarındaki şirket unvanı, iletişim bilgisi ve rapor başlığının dinamik olarak yer alması sağlandı.

---

### 5.3. [Tamamlandı] Satış Fiyatlandırması, Faturalama ve Cari Hesap (Muhasebe) Modülü
- **Detaylı Plan:** [FIYATLANDIRMA_FATURA_CARI_PLANI.md](FIYATLANDIRMA_FATURA_CARI_PLANI.md)
- **Konum:** `V011__sales_pricing_invoicing_ledger.sql`, `MigrationRunner.java`, `PricingMath.java`, `LinePricing.java`, `OrderProfitability.java`, `CommercialInvoice.java`, `AccountLedgerEntry.java`, `PartyAccountSummary.java`, `AccountingRepository.java`, `AccountingService.java`, `AccountingScreens.java`, `RegulonDesktop.java`, `DesktopQueries.java`, `ModuleScreens.java`, `ReportCenter.java`, `ErpDemo.java` ve `ErpEndToEndWorkflowTest.java`
- **Uygulanan Mimari ve İyileştirme Adımları:**
  1. **Veritabanı Fiyatlandırma, Fatura ve Cari Defter Şeması (`V011__sales_pricing_invoicing_ledger.sql`):** Mevcut sipariş ve satın alma şemasını bozmadan `order_line_pricing`, `purchase_line_pricing`, değişmezlik (immutable trigger) korumalı `commercial_invoices` (`SALES` / `PURCHASE`) ve `account_ledger_entries` (`SALES_INVOICE`, `PURCHASE_INVOICE`, `COLLECTION`, `PAYMENT`) tabloları oluşturuldu.
  2. **Kuruş (`MinorMoney`) ve Baz Puan (`PricingMath`) Finansal Hesaplama Motoru:** `float`/`double` kullanmadan birim fiyat, iskonto baz puanı (`0..10000 bp`) ve KDV baz puanı (`0..10000 bp`) üzerinden tam adetli satış satırları ve binde birlik ölçekli satın alma satırları için `HALF_UP` yuvarlamalı brüt, iskonto, net, KDV ve genel toplam hesaplamaları sağlandı.
  3. **Sipariş Karlılık Analizi (`OrderProfitability`) ve Maliyet (`Costing`) Entegrasyonu:**
     - **Order Details** ekranında sipariş satırlarına birim fiyat, iskonto (%) ve KDV (%) tanımlayan **`Set line price`** aksiyonu ile **Sales pricing, costing & profitability summary** paneli eklendi. KDV hariç net satış tutarı (`netSalesMinor`) üzerinden tahmini/gerçekleşen üretim maliyetleri düşülerek brüt kâr (`actualProfitMinor`) ve kâr marjı (`%`) hesaplandı.
     - **Purchasing** ekranında satın alma satırlarına birim alış fiyatı tanımlama (`Set line price`) eklendi ve kaydedilen son alış fiyatlarının **Costing** ekranındaki maliyet tahmini / gerçekleşen malzeme maliyeti formlarına otomatik varsayılan birim maliyet olarak gelmesi sağlandı.
  4. **Bağımsız `Invoicing & Ledger` (Faturalama ve Cari Hesap) Ekranı (`AccountingScreens.java`):**
     - Sol menüye eklenen **`Invoicing & Ledger`** ekranında **Invoices** (Satış ve Alış Faturası Kesme), **Customer Accounts (Receivables)** (Müşteri Borç/Alacak/Bakiye Özeti, Tahsilat Girişi ve Cari Ekstre) ve **Supplier Accounts (Payables)** (Tedarikçi Alacak/Borç/Bakiye Özeti, Ödeme Girişi ve Cari Ekstre) sekmeleri kullanıma açıldı.
     - **Reports → Costs** raporuna `Net sales TRY`, `Grand total TRY`, `Actual profit TRY` ve `Margin %` sütunları eklendi.

---

### 5.4. [Tamamlandı] Otomatik Üretim Çizelgeleme ve Kapasite Planlama
- **Detaylı Plan:** [URETIM_CIZELGELEME_KAPASITE_PLANI.md](URETIM_CIZELGELEME_KAPASITE_PLANI.md)
- **Konum:** `V012__capacity_and_scheduling.sql`, `MigrationRunner.java`, `WorkCenterStage.java`, `WorkCenterCapacity.java`, `SupplierCapacity.java`, `CapacityBottleneckRow.java`, `ProductionSchedulePlan.java`, `CapacityOverview.java`, `SchedulingRepository.java`, `SchedulingService.java`, `RegulonDesktop.java`, `ModuleScreens.java`, `ErpDemo.java` ve `ErpEndToEndWorkflowTest.java`
- **Uygulanan Mimari ve İyileştirme Adımları:**
  1. **Veritabanı İstasyon ve Fason Atölye Kapasite Şeması (`V012__capacity_and_scheduling.sql`):** Fabrika içi üretim aşamaları (`CUTTING`, `SEWING`, `QUALITY_CONTROL`) için günlük kapasite (adet/gün) ve Cumartesi çalışma takvimini tutan `work_center_capacities` tablosu ile fason atölyeler (`suppliers`) için günlük dikim kapasitesi ve lojistik tampon günlerini tutan `supplier_capacities` tablosu oluşturuldu.
  2. **Sonlu Kapasite Günlük Kova (Daily Bucket) Çizelgeleme ve Darboğaz Motoru (`SchedulingService`):**
     - Aktif üretim emirlerinin kalan yarı mamul yüklerini (`ProductionWip`: kalan kesim, kalan iç dikim, kalan kalite kontrol) ve aktif fason iş yüklerini (`SubcontractJob`) birleştirerek her istasyon ve fason atölyenin kuyruk süresini (iş günü) ve doluluk oranını (`%`) hesaplayan `analyze` metodu yazıldı.
     - En yüksek iş günü yüküne sahip istasyon/atölye otomatik olarak **`BOTTLENECK` (Darboğaz)** olarak tespit edilip operasyonel aksiyon önerisi (ör. iç dikim darboğazında fason atölyeye iş kaydırma) üretildi.
     - Aktif üretim emirlerini müşteri sipariş termin tarihine (**EDD — Earliest Due Date**, `order_schedule.due_date`) göre önceliklendirip Kesim → Dikim/Fason → Kalite Kontrol aşamalarının başlangıç ve bitiş tarihlerini, yeni üretim emri için önerilen tarihleri (`suggestNewProductionDates`) ve termin gecikme günlerini (`delayDays`) otomatik hesaplayan sonlu kapasite algoritması kuruldu.
  3. **Masaüstü Arayüzü Entegrasyonu (`RegulonDesktop.java` & `ModuleScreens.java`):**
     - **Production Planning** ekranına **`Auto-schedule active orders`** (tüm aktif üretim emirlerinin `plannedStart` / `plannedEnd` tarihlerini kapasite ve EDD önceliğine göre tek tıkla güncelleyen aksiyon), **`Configure work center capacities`** ve **`Configure workshop capacity`** butonları eklendi.
     - Aynı ekrana **Capacity & bottleneck analysis** ve **Finite-capacity production schedule & bottleneck forecast** tabloları eklendi; **`+ Plan production`** formunda başlangıç ve bitiş tarihlerinin kapasite motoru tarafından otomatik önerilmesi sağlandı.

---

### 5.5. Kalan Büyük ERP Yeteneği

5. **Çok Bilgisayarlı Eşzamanlı Çalışma (İstemci-Sunucu / REST API / PostgreSQL):**
   - Mevcut yerel SQLite mimarisinin, yerel ağda (LAN) birden fazla kullanıcının aynı anda bağlanabileceği bir sunucu (HTTP/REST API + merkezi veritabanı) yapısına taşınması.
