# REGULON ERP — Otomatik Üretim Çizelgeleme ve Kapasite Planlama Planı (Madde 5.4)

**Tarih:** 20 Kasım 2026  
**İlgili Rapor:** [IYILESTIRME_RAPORU.md](IYILESTIRME_RAPORU.md) — 5. Öncelik  
**Kapsam:** Veritabanı (`V012__capacity_and_scheduling.sql`), Backend (`com.regulon.scheduling`), Masaüstü Arayüzü (`RegulonDesktop.java`, `ModuleScreens.java`), Demo (`ErpDemo.java`) ve Test Paketi (`src/test`)

Bu plan; kesimhane (`CUTTING`), dikimhane (`SEWING`), kalite kontrol (`QUALITY_CONTROL`) ve fason atölyelerin (`suppliers`) günlük üretim kapasitelerinin tanımlanmasını, aktif yarı mamul (`ProductionWip`) ve fason iş yüklerine göre darboğazların (`Bottleneck`) otomatik tespit edilmesini ve sonlu kapasite ileriye doğru çizelgeleme (Finite-Capacity Forward Scheduling) algoritmasıyla üretim emirlerinin başlangıç/bitiş tarihlerinin ve sipariş termin gecikmelerinin otomatik hesaplanmasını kapsar.

---

## 1. Mimari Tasarım ve Hesaplama Modeli

1. **İstasyon ve Fason Atölye Günlük Kapasite Modeli (`V012__capacity_and_scheduling.sql`):**
   - **`work_center_capacities` (`STRICT`):**
     - Fabrika içi 3 temel üretim aşaması (`CUTTING`, `SEWING`, `QUALITY_CONTROL`) için günlük kapasite (`daily_capacity_units`, adet/gün) ve Cumartesi çalışma durumu (`work_saturdays IN (0, 1)`) tutulur.
     - Varsayılan değerler: Kesimhane `400 adet/gün`, Dikimhane `250 adet/gün`, Kalite Kontrol `500 adet/gün` (Cumartesi dahil 6 iş günü/hafta; Pazar tatil).
   - **`supplier_capacities` (`STRICT`):**
     - Fason atölyeler (`suppliers`) için günlük dikim kapasitesi (`daily_capacity_units`, adet/gün) ve lojistik gidiş-dönüş tampon süresi (`lead_buffer_days`, `0..30` iş günü) tutulur.

2. **Bekleyen İş Yükü (Backlog) ve Darboğaz (Bottleneck) Tespiti:**
   - İptal edilmemiş ve kalite kontrolü tamamen bitmemiş aktif üretim emirleri için `ProductionWip` ve aktif `SubcontractJob` (`DRAFT`, `SENT`) verileri birleştirilir:
     - **Kalan Kesim Yükü:** $\text{remainingCut} = \text{plannedQuantity} - \text{cutCompleted}$
     - **Kalan Fason Dikim Yükü:** $\text{remainingSubcontract} = \sum \text{SubcontractJob.remainingQuantity}$
     - **Kalan İç Dikim Yükü:** $\text{remainingInHouseSewing} = \max\left(0, (\text{plannedQuantity} - \text{sewingCompleted} - \text{sewingRejected}) - \text{remainingSubcontract}\right)$
     - **Kalan Kalite Kontrol Yükü:** $\text{remainingQuality} = \max\left(0, (\text{plannedQuantity} - \text{sewingRejected}) - \text{qualityDecided}\right)$
   - Her istasyon ve fason atölye için kuyruk süresi (iş günü):
     $$\text{Backlog Work Days} = \left\lceil \frac{\text{Toplam Bekleyen Adet}}{\text{Günlük Kapasite (Adet/Gün)}} \right\rceil$$
   - En yüksek `Backlog Work Days` değerine sahip istasyon veya fason atölye **`BOTTLENECK` (Darboğaz)** olarak işaretlenir ve darboğazı aşmak için aksiyon önerisi (ör. fason atölyeye iş kaydırma veya vardiya/kapasite artışı) üretilir.

3. **Sonlu Kapasite Günlük Kova (Daily Bucket) İleri Çizelgeleme Algoritması:**
   - Aktif üretim emirleri **En Erken Teslim Tarihi (EDD — Earliest Due Date, `order_schedule.due_date`)** ve üretim emri sırasına göre önceliklendirilir.
   - Her istasyon (`CUTTING`, `SEWING`, `QUALITY_CONTROL`) ve fason atölye için bir **Takvim İmleci (`cursorDate`, `remainingDailyCapacity`)** tutulur.
   - Bir üretim emrinin her aşaması:
     1. Önceki aşamanın bitiş tarihinden (`earliestStart`) ve ilgili istasyonun boş olduğu ilk iş gününden başlayarak günlük kapasite kovalarını doldurur.
     2. Pazar günleri (ve `work_saturdays = 0` ise Cumartesi günleri) otomatik atlanır.
     3. Aynı gün içinde kalan boş kapasite bir sonraki üretim emri tarafından kullanılabilir; kapasite dolduğunda imleç bir sonraki iş gününe geçer.
   - Üretim emrinin:
     - `plannedStart` tarihi = Kesim başlangıç tarihi (`cuttingStart`)
     - `plannedEnd` tarihi = Kalite kontrol bitiş tarihi (`qualityEnd`)
     olarak belirlenir.
   - Müşteri siparişinin `order_schedule.due_date` tarihi tanımlıysa ve `plannedEnd > dueDate` ise gecikme gün sayısı (`delayDays = ChronoUnit.DAYS.between(dueDate, plannedEnd)`) hesaplanır.

---

## 2. Backend Paket Yapısı (`com.regulon.scheduling`)

- **`com.regulon.scheduling.domain`:**
  - `WorkCenterStage` (`CUTTING`, `SEWING`, `QUALITY_CONTROL`)
  - `WorkCenterCapacity`
  - `SupplierCapacity`
  - `CapacityBottleneckRow`
  - `ProductionSchedulePlan`
  - `CapacityOverview`
- **`com.regulon.scheduling.persistence.SchedulingRepository`:**
  - İstasyon ve fason atölye kapasitelerini okuma/güncelleme, aktif üretim emirlerini WIP + fason + sipariş terminleriyle birlikte sorgulama ve `production_orders(planned_start, planned_end)` güncelleme metotları.
- **`com.regulon.scheduling.application.SchedulingService`:**
  - `workCenters(Session)` & `updateWorkCenter(Session, WorkCenterStage, long, boolean)`
  - `supplierCapacities(Session)` & `setSupplierCapacity(Session, long, long, int)`
  - `analyze(Session, LocalDate)` -> `CapacityOverview`
  - `suggestNewProductionDates(Session, long quantity, LocalDate anchorDate)` -> `LocalDate[]`
  - `autoScheduleActiveOrders(Session, LocalDate anchorDate)` -> `List<ProductionSchedulePlan>`

---

## 3. Masaüstü Arayüzü (JavaFX) Entegrasyonu

1. **`Production Planning` Ekranı (`RegulonDesktop.java` & `ModuleScreens.java`):**
   - Üst araç çubuğuna:
     - **`Auto-schedule active orders`** (`Permission.MANAGE_PRODUCTION`): Tüm aktif üretim emirlerini kapasite ve sipariş termin önceliğine göre otomatik çizelgeler ve `plannedStart` / `plannedEnd` tarihlerini günceller.
     - **`Configure work center capacities`** (`Permission.MANAGE_PRODUCTION`): Kesim, Dikim ve Kalite Kontrol günlük kapasitelerini ve Cumartesi çalışma durumunu günceller.
     - **`Configure workshop capacity`** (`Permission.MANAGE_PRODUCTION`): Fason tedarikçilerin günlük kapasite ve lojistik tampon günlerini tanımlar.
   - **`Capacity & Bottleneck Analysis` Paneli:**
     - İstasyonların ve fason atölyelerin günlük kapasitesini, bekleyen iş yükünü (adet), kuyruk süresini (iş günü), doluluk oranını (`%`) ve darboğaz durumunu (`BOTTLENECK` / `ACTIVE` / `IDLE`) gösteren tablo.
     - Aktif üretim emirlerinin aşama bazlı (**Cutting window**, **Sewing / Workshop window**, **Quality window**, **Order due date**, **Delay / Status**) otomatik çizelge simülasyon tablosu.
   - **`+ Plan production` Formunda Otomatik Tarih Hesaplama:**
     - Yeni üretim emri açılırken sipariş kaleminin kalan miktarına ve fabrikanın mevcut kuyruk/kapasite durumuna göre önerilen `Start` ve `End` tarihleri otomatik dolu gelir.

---

## 4. Test ve Doğrulama Planı

- **`ErpEndToEndWorkflowTest.automaticProductionSchedulingCapacityAndBottleneckAnalysisWork`:**
  - İstasyon (`CUTTING`, `SEWING`, `QUALITY_CONTROL`) ve fason atölye kapasitelerinin güncellenmesi.
  - Farklı termin tarihlerine (`due_date`) sahip birden fazla üretim emri üzerinde `analyze` çalıştırılarak EDD sıralamasının, darboğaz tespitinin (`SEWING`), fason iş ataması sonrası iç dikim yükünün azalmasının ve `autoScheduleActiveOrders` ile `plannedStart` / `plannedEnd` tarihlerinin güncellenmesinin doğrulanması.
