# REGULON ERP — Satış Fiyatlandırması, Faturalama ve Cari Hesap (Muhasebe) Modülü Planı (Madde 5.4)

**Tarih:** 20 Kasım 2026  
**İlgili Rapor:** [IYILESTIRME_RAPORU.md](IYILESTIRME_RAPORU.md) — 5. Öncelik  
**Kapsam:** Veritabanı (`V011__sales_pricing_invoicing_ledger.sql`), Backend (`com.regulon.accounting`), Sistem Ayarları (`DocumentType`), Masaüstü Arayüzü (`desktop/src`) ve Test Paketi (`src/test`)

Bu plan; müşteri sipariş satırlarının fiyatlandırılmasını (birim fiyat, iskonto, KDV), tedarikçi satın alma sipariş satırlarının fiyatlandırılmasını, sipariş bazlı karlılık analizini (KDV hariç net satış geliri − tahmini/gerçekleşen üretim maliyeti), satış/alış faturalarının kesilmesini ve müşteri/tedarikçi cari hesap (borç/alacak/tahsilat/ödeme) takibini kapsar.

---

## 1. Mimari Tasarım ve Dikkat Edilmesi Gereken Kritik Noktalar

1. **Geriye Dönük Şema ve Servis Uyumluluğu (`V001`–`V010` Değişmezliği):**
   - `MigrationRunner` (SHA-256 checksum) ve `SchemaIntegrity` (`sqlite_schema` doğrulaması) nedeniyle mevcut `V001`–`V010` dosyalarına dokunulmaz; tüm yeni tablolar ve trigger'lar **`V011__sales_pricing_invoicing_ledger.sql`** içinde tanımlanır.
   - Mevcut `OrderService.addLine` ve `PurchaseService.addLine` imzaları korunur; satır fiyatlandırmaları `order_line_pricing` (`PRIMARY KEY REFERENCES order_lines(id) ON DELETE CASCADE`) ve `purchase_line_pricing` (`PRIMARY KEY REFERENCES purchase_order_lines(id) ON DELETE CASCADE`) tablolarında tutularak hem mevcut iş akışlarıyla %100 uyumluluk sağlanır hem de satır silindiğinde yetim kayıt kalması önlenir.

2. **Kuruş (`MinorMoney`) ve Baz Puan (`Basis Points`) Matematiği (`float`/`double` Yasağı):**
   - Tüm parasal değerler `MinorMoney` standardına uygun olarak **kuruş (`long`, `100 = ₺1.00`)** cinsinden saklanır.
   - İskonto (`discount_bp`) ve KDV (`vat_bp`) oranları kayan noktalı sayı yerine **baz puan (`int`, `0..10000`, ör. `%10 = 1000 bp`, `%20 = 2000 bp`)** olarak tutulur.
   - **Satış Satırı Hesaplama Formülü (`quantity` tam adet):**
     - $\text{Brüt Tutar} = \text{quantity} \times \text{unitPriceMinor}$
     - $\text{İskonto Tutarı} = \text{round\_half\_up}\left(\frac{\text{Brüt Tutar} \times \text{discountBp}}{10000}\right)$
     - $\text{Net Tutar (KDV Hariç)} = \text{Brüt Tutar} - \text{İskonto Tutarı}$
     - $\text{KDV Tutarı} = \text{round\_half\_up}\left(\frac{\text{Net Tutar} \times \text{vatBp}}{10000}\right)$
     - $\text{Genel Toplam (KDV Dahil)} = \text{Net Tutar} + \text{KDV Tutarı}$
   - **Satın Alma Satırı Hesaplama Formülü (`quantity` binde birlik ölçekte, ör. `1_500 = 1.500 m`):**
     - Brüt tutar `MinorMoney.materialCost(quantityThousandths, unitPriceMinor)` ile $\text{round\_half\_up}\left(\frac{\text{quantityThousandths} \times \text{unitPriceMinor}}{1000}\right)$ olarak hesaplanır; iskonto ve KDV aynı baz puan formülüyle uygulanır.

3. **Karlılık Analizinde KDV Ayrımı ve Kapsam (Coverage) Doğrulaması:**
   - **KDV Hariç Net Gelir Bazı:** KDV devlete ödenen bir vergi olduğundan ve `CostingService` içindeki üretim maliyetleri KDV hariç tutulduğundan, sipariş karlılığı **KDV Hariç Net Satış Tutarı (`netTotalMinor`)** üzerinden hesaplanır:
     - $\text{Tahmini Brüt Kâr} = \text{Net Satış Tutarı} - \text{Tahmini Üretim Maliyeti (`estimatedTotalMinor`)}$
     - $\text{Gerçekleşen Brüt Kâr} = \text{Net Satış Tutarı} - \text{Gerçekleşen Üretim Maliyeti (`actualTotalMinor`)}$
     - $\text{Gerçekleşen Kâr Marjı (bp)} = \text{round\_half\_up}\left(\frac{\text{Gerçekleşen Brüt Kâr} \times 10000}{\text{Net Satış Tutarı}}\right)$
   - **Eksik Veri Uyarıları:** Siparişin tüm satırlarına fiyat girilip girilmediği (`pricedLineCount / totalLineCount`) ve tüm üretim emirlerinin maliyetlendirilip maliyetlendirilmediği (`costedProductionCount / productionCount`) kontrol edilir; eksik kayıt varsa sıfır maliyet/fiyat varsayımıyla yanıltıcı kâr gösterilmez, kapsam durumu açıkça belirtilir.

4. **Cari Hesap Defteri (`Ledger`) Değişmezliği ve İdempotensi (`operation_key`):**
   - `account_ledger_entries` tablosundaki cari hareketler `BEFORE UPDATE` ve `BEFORE DELETE` trigger'ları ile değişmez (immutable) yapılır.
   - Her fatura tahakkuku (`INVOICE`) ve tahsilat/ödeme (`COLLECTION` / `PAYMENT`) işlemi benzersiz bir `operation_key` ile kaydedilir; aynı işlemin mükerrer işlenmesi veritabanı seviyesinde engellenir.
   - **Cari Bakiye İşaret Kuralı:**
     - **Müşteri (`CUSTOMER`) Cari Hesabı:** Satış faturası (`SALES_INVOICE`) müşteriyi **borçlandırır (`+debit`)**, müşteriden alınan tahsilat (`COLLECTION`) müşteriyi **alacaklandırır (`-credit`)**. $\text{Müşteri Net Bakiyesi} = \sum \text{Borç} - \sum \text{Alacak}$ (Pozitif bakiye = müşteriden alacaklıyız).
     - **Tedarikçi (`SUPPLIER`) Cari Hesabı:** Alış faturası (`PURCHASE_INVOICE`) tedarikçiyi **alacaklandırır (`+credit`)**, tedarikçiye yapılan ödeme (`PAYMENT`) tedarikçiyi **borçlandırır (`-debit`)**. $\text{Tedarikçi Net Bakiyesi} = \sum \text{Alacak} - \sum \text{Borç}$ (Pozitif bakiye = tedarikçiye borçluyuz).

5. **Satın Alma Fiyatlarının Maliyet (`Costing`) Modülüne Otomatik Aktarımı:**
   - Tedarikçi satın alma siparişlerinde malzemeler için kaydedilen son birim alış fiyatları, **Costing** ekranındaki `Create estimate` ve `Record material costs` pencerelerinde ilgili malzemeler için otomatik varsayılan birim maliyet olarak önerilir.

---

## 2. Veritabanı Şema Planı (`V011__sales_pricing_invoicing_ledger.sql`)

| Tablo Adı | Amaç ve Kısıtlar (`STRICT`) |
| :--- | :--- |
| **`order_line_pricing`** | `order_line_id INTEGER PRIMARY KEY REFERENCES order_lines(id) ON DELETE CASCADE`, `unit_price_minor INTEGER NOT NULL`, `discount_bp INTEGER NOT NULL DEFAULT 0 CHECK(discount_bp BETWEEN 0 AND 10000)`, `vat_bp INTEGER NOT NULL DEFAULT 2000 CHECK(vat_bp BETWEEN 0 AND 10000)`, `gross_minor`, `discount_minor`, `net_minor`, `vat_minor`, `total_minor`, `currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY')`, `updated_by`, `updated_at` |
| **`purchase_line_pricing`** | `purchase_order_line_id INTEGER PRIMARY KEY REFERENCES purchase_order_lines(id) ON DELETE CASCADE`, `unit_price_minor INTEGER NOT NULL`, `discount_bp INTEGER NOT NULL DEFAULT 0 CHECK(discount_bp BETWEEN 0 AND 10000)`, `vat_bp INTEGER NOT NULL DEFAULT 2000 CHECK(vat_bp BETWEEN 0 AND 10000)`, `gross_minor`, `discount_minor`, `net_minor`, `vat_minor`, `total_minor`, `currency TEXT NOT NULL DEFAULT 'TRY' CHECK(currency='TRY')`, `updated_by`, `updated_at` |
| **`commercial_invoices`** | `id INTEGER PRIMARY KEY`, `invoice_number TEXT NOT NULL COLLATE NOCASE UNIQUE`, `kind TEXT NOT NULL CHECK(kind IN ('SALES','PURCHASE'))`, `party_type TEXT NOT NULL CHECK(party_type IN ('CUSTOMER','SUPPLIER'))`, `party_id INTEGER NOT NULL`, `customer_order_id INTEGER REFERENCES customer_orders(id)`, `purchase_order_id INTEGER REFERENCES purchase_orders(id)`, `gross_minor`, `discount_minor`, `net_minor`, `vat_minor`, `total_minor`, `currency TEXT NOT NULL DEFAULT 'TRY'`, `notes TEXT NOT NULL DEFAULT ''`, `operation_key TEXT NOT NULL UNIQUE`, `issued_by INTEGER NOT NULL REFERENCES users(id)`, `issued_at TEXT NOT NULL` (`BEFORE UPDATE` ve `BEFORE DELETE` immutable trigger korumalı) |
| **`account_ledger_entries`** | `id INTEGER PRIMARY KEY`, `operation_key TEXT NOT NULL UNIQUE`, `party_type TEXT NOT NULL CHECK(party_type IN ('CUSTOMER','SUPPLIER'))`, `party_id INTEGER NOT NULL`, `entry_type TEXT NOT NULL CHECK(entry_type IN ('SALES_INVOICE','PURCHASE_INVOICE','COLLECTION','PAYMENT'))`, `invoice_id INTEGER REFERENCES commercial_invoices(id)`, `reference_number TEXT NOT NULL`, `debit_minor INTEGER NOT NULL CHECK(debit_minor >= 0)`, `credit_minor INTEGER NOT NULL CHECK(credit_minor >= 0)`, `description TEXT NOT NULL`, `actor_user_id INTEGER NOT NULL REFERENCES users(id)`, `occurred_at TEXT NOT NULL`, `CHECK((debit_minor > 0 AND credit_minor = 0) OR (credit_minor > 0 AND debit_minor = 0))` (`BEFORE UPDATE` ve `BEFORE DELETE` immutable trigger korumalı) |

---

## 3. Backend Servis ve Domain Katmanı (`com.regulon.accounting`)

### 3.1. Domain Modelleri (`com.regulon.accounting.domain`)
- **`LinePricing`:** `(long lineId, long unitPriceMinor, int discountBp, int vatBp, long grossMinor, long discountMinor, long netMinor, long vatMinor, long totalMinor, String currency)`
- **`OrderFinancialSummary` / `OrderProfitability`:**
  - Siparişin toplam satır sayısı, fiyatlandırılmış satır sayısı, brüt/iskonto/net/KDV/genel toplam tutarları (`minor`),
  - `OrderCostSummary` ile birleştirilmiş tahmini maliyet (`estimatedCostMinor`), gerçekleşen maliyet (`actualCostMinor`), tahmini brüt kâr (`estimatedProfitMinor`), gerçekleşen brüt kâr (`actualProfitMinor`) ve kâr marjı (`actualMarginBp`).
- **`CommercialInvoice`:** Satış (`SALES`) ve Alış (`PURCHASE`) faturası kaydı.
- **`AccountLedgerEntry` & `PartyAccountSummary`:** Müşteri veya tedarikçi bazında toplam borç (`totalDebitMinor`), toplam alacak (`totalCreditMinor`), net bakiye (`balanceMinor`), fatura sayısı ve hareket ekstresi.

### 3.2. Uygulama Servisi (`AccountingService`)
1. **Satış Siparişi Fiyatlandırma:**
   - `setOrderLinePricing(Session, long orderLineId, long unitPriceMinor, int discountBp, int vatBp)`
   - `orderLinePricings(Session, long orderId)` -> `Map<Long, LinePricing>`
   - `orderProfitability(Session, long orderId)` -> `OrderProfitability`
2. **Satın Alma Siparişi Fiyatlandırma:**
   - `setPurchaseLinePricing(Session, long purchaseOrderLineId, long unitPriceMinor, int discountBp, int vatBp)`
   - `purchaseLinePricings(Session, long purchaseOrderId)` -> `Map<Long, LinePricing>`
   - `latestMaterialPurchasePrices(Session)` -> `Map<Long, Long>` (Costing ekranında malzeme birim fiyatlarını otomatik önermek için)
3. **Faturalama (Invoicing):**
   - `issueSalesInvoice(Session, String operationKey, String invoiceNumber, long customerOrderId, String notes)`
     - Onaylanmış/üretimde/sevk edilmiş müşteri siparişinin fiyatlandırılmış satırlarından atomik olarak satış faturası (`SALES`) keser ve müşteri cari hesabına borç (`SALES_INVOICE`, `debit_minor = total_minor`) işler.
   - `issuePurchaseInvoice(Session, String operationKey, String invoiceNumber, long purchaseOrderId, String notes)`
     - Sipariş edilmiş/teslim alınmış satın alma siparişinin fiyatlandırılmış satırlarından atomik olarak alış faturası (`PURCHASE`) keser ve tedarikçi cari hesabına alacak (`PURCHASE_INVOICE`, `credit_minor = total_minor`) işler.
4. **Cari Hesap ve Tahsilat / Ödeme (Collections & Payments):**
   - `recordCustomerCollection(Session, String operationKey, long customerId, String referenceNumber, long amountMinor, String description)` -> Müşteri carisine alacak (`credit_minor`) yazar.
   - `recordSupplierPayment(Session, String operationKey, long supplierId, String referenceNumber, long amountMinor, String description)` -> Tedarikçi carisine borç (`debit_minor`) yazar.
   - `customerAccounts(Session)` / `supplierAccounts(Session)` -> Tüm müşteri ve tedarikçilerin güncel borç/alacak/bakiye özetlerini listeler.
   - `ledgerEntries(Session, String partyType, long partyId, int limit, int offset)` -> Seçili cari hesabın ekstresini getirir.

---

## 4. Masaüstü Arayüzü (JavaFX) Geliştirme Adımları

1. **Sipariş Detayı (`RegulonDesktop.orderDetail` & `ModuleScreens.orderActions`):**
   - Sipariş satırları tablosuna **`Unit price`**, **`Discount %`**, **`VAT %`**, **`Net (TRY)`** ve **`Total (TRY)`** sütunları ile seçili satır için **`Set line price`** butonu eklenecek.
   - **Order Details → Costing** sekmesi **"Costing & Profitability"** olarak zenginleştirilerek; **Net Sales (excl. VAT)**, **VAT Total**, **Grand Total (incl. VAT)**, **Estimated Profit** ve **Actual Profit / Margin (%)** kartları gösterilecek.
2. **Satın Alma Ekranı (`ModuleScreens.purchasing`):**
   - Seçili satın alma siparişinin malzeme kalemleri tablosuna **`Unit price`**, **`Discount %`**, **`VAT %`**, **`Net (TRY)`** ve **`Total (TRY)`** sütunları ile **`Set line price`** butonu eklenecek.
   - **Costing** ekranında maliyet tahmini veya gerçekleşen malzeme maliyeti girilirken, satın alma siparişindeki son birim fiyatlar otomatik varsayılan değer olarak doldurulacak.
3. **Yeni `Invoicing & Ledger` (Faturalama ve Cari Hesap) Ekranı (`AccountingScreens.java`):**
   - Sol menüye **`Invoicing & Ledger`** modülü eklenecek ve 3 sekmeden oluşacak:
     1. **Invoices (Faturalar):** Satış faturası kesme (`+ Issue sales invoice`), alış faturası kesme (`+ Issue purchase invoice`) ve kesilen faturaların brüt/iskonto/KDV/toplam listesi.
     2. **Customer Accounts (Müşteri Carileri):** Müşteri bazlı Toplam Borç, Toplam Tahsilat, Net Bakiye tablosu, **`+ Record collection`** (Tahsilat Girişi) butonu ve seçili müşterinin cari hesap ekstresi (`Customer ledger movements`).
     3. **Supplier Accounts (Tedarikçi Carileri):** Tedarikçi bazlı Toplam Alacak, Toplam Ödeme, Net Bakiye tablosu, **`+ Record payment`** (Ödeme Girişi) butonu ve seçili tedarikçinin cari hesap ekstresi (`Supplier ledger movements`).
4. **Örnek Sistem (`ErpDemo.java`) ve Raporlar (`ReportCenter.java`):**
   - `ErpDemo` içinde örnek müşteri siparişine (`DEMO-SO-500`) ve satın alma siparişine (`DEMO-PO-FABRIC`) fiyatlandırma, fatura ve kısmi tahsilat/ödeme kayıtları eklenecek.
   - **Reports → Costs** sekmesine siparişlerin satış tutarı ve karlılık sütunları eklenecek.

---

## 5. Test ve Doğrulama Planı

1. **Birim ve Matematik Testleri:**
   - Baz puan (`discountBp`, `vatBp`) ile brüt, iskonto, net, KDV ve genel toplam hesaplamalarının kuruş yuvarlama (`HALF_UP`) ve taşma (`overflow`) testleri.
2. **Uçtan Uca İş Akışı Testleri (`ErpEndToEndWorkflowTest`):**
   - Müşteri sipariş satırı fiyatlandırma → üretim maliyeti → `orderProfitability` (tahmini/gerçekleşen kâr ve marj) doğrulaması.
   - Satın alma sipariş satırı fiyatlandırma → alış faturası → tedarikçi cari bakiyesi → ödeme sonrası bakiye düşümü doğrulaması.
   - Satış faturası → müşteri cari bakiyesi → tahsilat sonrası bakiye düşümü ve `account_ledger_entries` değişmezlik (trigger) doğrulaması.
