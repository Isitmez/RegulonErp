#!/usr/bin/env python3
"""
REGULON ERP - PostgreSQL demo veri ureticisi.

01_schema.sql ile olusturulan semaya 02_seed_data.sql dosyasini uretir.
Veri, uygulamanin servis katmanindaki is kurallarini taklit eden bir simulasyonla
olusturulur (siparis -> MRP satinalma -> uretim -> kesim -> dikim/fason -> kalite
-> sevkiyat -> fatura/cari -> iade). Ayni SEED ile her calistirmada ayni veri olusur.

Kullanim:  python generate_seed.py
"""
import base64
import datetime as dt
import hashlib
import math
import random
import uuid
from collections import defaultdict
from pathlib import Path

SEED = 20261123
R = random.Random(SEED)
HERE = Path(__file__).resolve().parent
OUT = HERE / "02_seed_data.sql"

TZ = dt.timezone(dt.timedelta(hours=3))
START = dt.datetime(2025, 1, 6, 9, 0, tzinfo=TZ)
NOW = dt.datetime(2026, 11, 23, 10, 0, tzinfo=TZ)

N_PRODUCTS = 2000
N_CUSTOMERS = 150
N_ORDERS = 900
DEMO_PASSWORD = "<DEMO_PASSWORD>"   # tum demo kullanicilarin parolasi (>= 12 karakter)
MIN = dt.timedelta(minutes=1)


# ---------------------------------------------------------------------------
# Tablo tutuculari
# ---------------------------------------------------------------------------
class Table:
    """Sira numarali id'ler; satirlar sonradan (durum guncellemesi icin) degistirilebilir."""

    def __init__(self, name, cols, has_id=True):
        self.name, self.cols, self.has_id = name, cols, has_id
        self.rows = []

    def add(self, *vals):
        if self.has_id:
            rid = len(self.rows) + 1
            self.rows.append([rid, *vals])
            return rid
        self.rows.append(list(vals))
        return None

    def row(self, rid):
        return self.rows[rid - 1]

    def set(self, rid, col, val):
        self.rows[rid - 1][self.cols.index(col)] = val

    def get(self, rid, col):
        return self.rows[rid - 1][self.cols.index(col)]


class TimeTable:
    """Id'leri en sonda zamana gore siralanarak verilen (log tipi) tablolar."""

    def __init__(self, name, cols, time_col):
        self.name, self.cols, self.time_col = name, cols, time_col
        self.rows = []

    def add(self, *vals):
        self.rows.append(list(vals))

    def finalize(self):
        ti = self.cols.index(self.time_col) - 1
        self.rows.sort(key=lambda r: r[ti])
        return [[i + 1, *r] for i, r in enumerate(self.rows)]


TABLES = []


def table(name, cols, has_id=True):
    t = Table(name, cols, has_id)
    TABLES.append(t)
    return t


def ttable(name, cols, time_col):
    t = TimeTable(name, cols, time_col)
    TABLES.append(t)
    return t


users = table("users", ["id", "username", "password_hash", "active", "failed_attempts", "locked_until", "security_version"])
user_roles = table("user_roles", ["user_id", "role_name"], False)
security_audit = ttable("security_audit", ["id", "actor_user_id", "event_type", "subject_user_id", "occurred_at"], "occurred_at")
customers = table("customers", ["id", "code", "name", "email", "phone"])
suppliers = table("suppliers", ["id", "code", "name", "email", "phone"])
products = table("products", ["id", "code", "name"])
variants = table("product_variants", ["id", "product_id", "sku", "size", "color"])
materials = table("materials", ["id", "code", "name", "unit"])
warehouses = table("warehouses", ["id", "code", "name"])
collections = table("product_collections", ["id", "code", "name", "season"])
models = table("garment_models", ["id", "code", "name", "collection_id", "product_id", "technical_notes"])
orders = table("customer_orders", ["id", "order_number", "customer_id", "status", "created_by", "created_at"])
order_lines = table("order_lines", ["id", "order_id", "variant_id", "quantity"])
order_history = table("order_history", ["id", "order_id", "from_status", "to_status", "actor_user_id", "occurred_at"])
bom_versions = table("bom_versions", ["id", "variant_id", "version", "created_by", "created_at"])
bom_components = table("bom_components", ["bom_version_id", "material_id", "quantity_per_unit"], False)
stock_lots = table("stock_lots", ["id", "material_id", "warehouse_id", "lot_code", "roll_code", "physical_qty", "reserved_qty"])
reservations = table("stock_reservations", ["id", "reference", "lot_id", "quantity", "remaining_qty", "status", "created_by", "created_at"])
movements = ttable("stock_movements", ["id", "operation_key", "lot_id", "kind", "quantity", "physical_delta", "reserved_delta", "reservation_id", "actor_user_id", "occurred_at"], "occurred_at")
pos = table("purchase_orders", ["id", "order_number", "supplier_id", "status", "created_by", "created_at"])
po_lines = table("purchase_order_lines", ["id", "purchase_order_id", "material_id", "quantity", "received_qty"])
receipts = table("goods_receipts", ["id", "receipt_key", "purchase_order_id", "warehouse_id", "actor_user_id", "received_at"])
receipt_lines = table("goods_receipt_lines", ["id", "receipt_id", "purchase_order_line_id", "lot_id", "quantity"])
prods = table("production_orders", ["id", "production_number", "order_line_id", "bom_version_id", "quantity", "planned_start", "planned_end", "status", "created_by", "created_at"])
prod_materials = table("production_materials", ["production_order_id", "material_id", "quantity_per_unit"], False)
prod_history = table("production_history", ["id", "production_order_id", "from_status", "to_status", "actor_user_id", "occurred_at"])
cuttings = table("cutting_records", ["id", "cutting_number", "production_order_id", "planned_qty", "completed_qty", "status", "operation_key", "created_by", "created_at"])
allocations = table("cutting_allocations", ["id", "cutting_record_id", "lot_id", "reservation_id", "quantity"])
consumptions = table("cutting_consumptions", ["id", "cutting_record_id", "allocation_id", "gross_qty", "waste_qty"])
sewings = table("sewing_records", ["id", "sewing_number", "production_order_id", "cutting_record_id", "received_qty", "completed_qty", "rejected_qty", "status", "created_by", "created_at"])
sewing_progress = table("sewing_progress", ["id", "operation_key", "sewing_record_id", "completed_qty", "rejected_qty", "rejection_reason", "actor_user_id", "occurred_at"])
inspections = table("quality_inspections", ["id", "inspection_number", "sewing_record_id", "production_order_id", "warehouse_id", "inspected_qty", "accepted_qty", "rejected_qty", "status", "created_by", "created_at"])
decisions = table("quality_decisions", ["id", "operation_key", "inspection_id", "accepted_qty", "rejected_qty", "rejection_reason", "actor_user_id", "occurred_at"])
finished = table("finished_stock", ["id", "production_order_id", "variant_id", "warehouse_id", "approved_qty", "shipped_qty"])
fg_moves = ttable("finished_goods_movements", ["id", "operation_key", "finished_stock_id", "kind", "quantity", "quantity_delta", "actor_user_id", "occurred_at"], "occurred_at")
shipments = table("shipments", ["id", "shipment_number", "order_id", "status", "operation_key", "created_by", "created_at", "posted_at"])
ship_items = table("shipment_items", ["id", "shipment_id", "finished_stock_id", "quantity"])
cost_est = table("cost_estimates", ["id", "operation_key", "production_order_id", "material_total_minor", "operation_total_minor", "currency", "created_by", "created_at"])
cost_est_mat = table("cost_estimate_materials", ["estimate_id", "material_id", "quantity", "unit_cost_minor", "total_minor"], False)
mat_cost = table("material_cost_postings", ["id", "operation_key", "production_order_id", "total_minor", "currency", "created_by", "created_at"])
mat_cost_lines = table("material_cost_lines", ["posting_id", "material_id", "gross_qty", "unit_cost_minor", "total_minor"], False)
op_costs = table("operation_costs", ["id", "operation_key", "production_order_id", "description", "amount_minor", "currency", "actor_user_id", "occurred_at"])
transfers = table("warehouse_transfers", ["id", "transfer_number", "source_lot_id", "destination_warehouse_id", "quantity", "status", "destination_lot_id", "created_by", "dispatched_by", "received_by", "dispatched_at", "received_at"])
order_schedule = table("order_schedule", ["order_id", "due_date"], False)
ship_delivery = table("shipment_delivery", ["shipment_id", "receiver", "address", "planned_dispatch", "delivered_at"], False)
op_audit = ttable("operational_audit", ["id", "order_id", "shipment_id", "event", "detail", "actor_id", "occurred_at"], "occurred_at")
returns_ = table("customer_returns", ["id", "return_number", "shipment_item_id", "quantity", "reason", "status", "resolution_notes"])
sub_jobs = table("subcontract_jobs", ["id", "job_number", "production_order_id", "supplier_id", "quantity", "due_date", "agreed_cost_minor", "accepted_quantity", "rejected_quantity", "status", "created_by", "sent_by", "sent_at"])
sub_receipts = table("subcontract_receipts", ["id", "operation_key", "job_id", "accepted_quantity", "rejected_quantity", "actor_id", "occurred_at"])
activity = ttable("activity_events", ["id", "occurred_at", "actor_user_id", "module", "action", "record", "detail"], "occurred_at")
releases = table("return_releases", ["id", "return_id", "warehouse_id", "accepted_quantity", "rejected_quantity", "notes", "actor_id", "occurred_at"])
replacements = table("replacement_dispatches", ["id", "dispatch_number", "release_id", "quantity", "receiver", "address", "dispatched_by", "dispatched_at", "delivered_by", "delivered_at"])
return_events = ttable("return_events", ["id", "return_id", "event", "notes", "actor_id", "occurred_at"], "occurred_at")
sub_links = table("subcontract_sewing_links", ["job_id", "sewing_record_id", "baseline_accepted", "baseline_rejected", "actor_id", "occurred_at"], False)
sub_cost = table("subcontract_cost_postings", ["job_id", "operation_cost_id"], False)
mrp_links = table("mrp_purchase_orders", ["purchase_order_id", "customer_order_id", "warehouse_id", "created_by", "created_at"], False)
ol_pricing = table("order_line_pricing", ["order_line_id", "unit_price_minor", "discount_bp", "vat_bp", "gross_minor", "discount_minor", "net_minor", "vat_minor", "total_minor", "currency", "updated_by", "updated_at"], False)
pl_pricing = table("purchase_line_pricing", ["purchase_order_line_id", "unit_price_minor", "discount_bp", "vat_bp", "gross_minor", "discount_minor", "net_minor", "vat_minor", "total_minor", "currency", "updated_by", "updated_at"], False)
invoices = table("commercial_invoices", ["id", "invoice_number", "kind", "party_type", "party_id", "customer_order_id", "purchase_order_id", "gross_minor", "discount_minor", "net_minor", "vat_minor", "total_minor", "currency", "notes", "operation_key", "issued_by", "issued_at"])
ledger = ttable("account_ledger_entries", ["id", "operation_key", "party_type", "party_id", "entry_type", "invoice_id", "reference_number", "debit_minor", "credit_minor", "currency", "description", "actor_user_id", "occurred_at"], "occurred_at")
supplier_caps = table("supplier_capacities", ["supplier_id", "daily_capacity_units", "lead_buffer_days", "updated_by", "updated_at"], False)


# ---------------------------------------------------------------------------
# Yardimcilar
# ---------------------------------------------------------------------------
def half_up_div(a, b):
    return (a + b // 2) // b if a >= 0 else -((-a + b // 2) // b)


def material_cost(qty_thousandths, unit_cost_minor):
    """MinorMoney.materialCost: qty/1000 * birim, HALF_UP."""
    return half_up_div(qty_thousandths * unit_cost_minor, 1000)


def bp(base, rate):
    return 0 if base == 0 or rate == 0 else half_up_div(base * rate, 10000)


def pricing(gross, discount_bp, vat_bp):
    disc = bp(gross, discount_bp)
    net = gross - disc
    vat = bp(net, vat_bp)
    return gross, disc, net, vat, net + vat


def clamp(t):
    return min(t, NOW - MIN * R.randint(5, 600))


def work_time(t):
    """Zamani mesai saatine (08:00-19:00) cek."""
    if t.hour < 8:
        t = t.replace(hour=8, minute=R.randint(0, 59))
    elif t.hour >= 19:
        t = t.replace(hour=R.randint(15, 18), minute=R.randint(0, 59))
    return t


def rand_between(a, b):
    if b <= a:
        return a + MIN
    return a + (b - a) * R.random()


def uuid3_bytes(text):
    h = bytearray(hashlib.md5(text.encode("utf-8")).digest())
    h[6] = (h[6] & 0x0F) | 0x30
    h[8] = (h[8] & 0x3F) | 0x80
    return str(uuid.UUID(bytes=bytes(h)))


COUNTERS = defaultdict(int)


def number(prefix, t):
    key = (prefix, t.year)
    COUNTERS[key] += 1
    return f"{prefix}{t.year}-{COUNTERS[key]:05d}"


def act(t, actor, module, action, record, detail=""):
    activity.add(t, actor, module, action, record[:200], detail[:2000])


def pick(seq):
    return seq[R.randrange(len(seq))]


def weighted(pairs):
    total = sum(w for _, w in pairs)
    x = R.random() * total
    for v, w in pairs:
        x -= w
        if x <= 0:
            return v
    return pairs[-1][0]


# ---------------------------------------------------------------------------
# Kullanicilar ve guvenlik
# ---------------------------------------------------------------------------
def pbkdf2(password):
    salt = R.randbytes(16)
    key = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, 600_000, 32)
    return f"pbkdf2-sha256$600000${base64.b64encode(salt).decode()}${base64.b64encode(key).decode()}"


USER_DEFS = [
    ("admin", ["ADMIN"], True),
    ("uretim.mudur", ["PRODUCTION_MANAGER"], True),
    ("uretim.planlama", ["PRODUCTION_MANAGER", "VIEWER"], True),
    ("finans", ["PRODUCTION_MANAGER"], True),
    ("depo.sorumlu", ["INVENTORY_MANAGER"], True),
    ("satinalma", ["PURCHASING_STAFF"], True),
    ("satinalma.2", ["PURCHASING_STAFF", "VIEWER"], True),
    ("kalite", ["QUALITY_INSPECTOR"], True),
    ("kalite.2", ["QUALITY_INSPECTOR"], True),
    ("sevkiyat", ["INVENTORY_MANAGER"], True),
    ("yonetim", ["VIEWER"], True),
    ("eski.personel", ["VIEWER"], False),
]
ADMIN = 1
PM = [2, 3]
FIN = [4, 2]
INV = [5, 10]
PUR = [6, 7]
QC = [8, 9]
SHIP = [10, 5, 2]


def build_users():
    for name, roles, active in USER_DEFS:
        uid = users.add(name, pbkdf2(DEMO_PASSWORD), active, 0, None, 0 if active else 1)
        for role in roles:
            user_roles.add(uid, role)
    ms = lambda t: int(t.timestamp() * 1000)
    t = START - dt.timedelta(days=3)
    security_audit.add(1, "INITIAL_ADMIN_CREATED", 1, ms(t))
    for uid in range(2, len(USER_DEFS) + 1):
        t += dt.timedelta(minutes=R.randint(3, 20))
        security_audit.add(1, "USER_CREATED", uid, ms(t))
        security_audit.add(1, "ROLES_CHANGED", uid, ms(t + MIN))
    # Gunluk oturumlar
    day = START
    while day < NOW:
        if day.weekday() < 6:
            for uid in range(1, len(USER_DEFS) + 1):
                if uid == 12 and day > START + dt.timedelta(days=200):
                    continue
                if R.random() < (0.85 if uid not in (1, 11) else 0.35):
                    t = day.replace(hour=R.randint(7, 9), minute=R.randint(0, 59))
                    if R.random() < 0.03:
                        security_audit.add(None, "LOGIN_FAILED", uid, ms(t - MIN * 2))
                    security_audit.add(uid, "LOGIN_SUCCEEDED", uid, ms(t))
                    if R.random() < 0.4:
                        security_audit.add(uid, "LOGOUT", uid, ms(t.replace(hour=R.randint(17, 19))))
        day += dt.timedelta(days=1)
    for _ in range(25):
        security_audit.add(None, "LOGIN_FAILED", None, ms(rand_between(START, NOW)))
    t = START + dt.timedelta(days=95)
    for k in range(5):
        security_audit.add(None, "LOGIN_FAILED" if k < 4 else "ACCOUNT_LOCKED", 7, ms(t + MIN * k))
    security_audit.add(1, "PASSWORD_RESET", 7, ms(t + dt.timedelta(hours=1)))
    security_audit.add(7, "PASSWORD_CHANGED", 7, ms(t + dt.timedelta(hours=2)))
    security_audit.add(1, "USER_DEACTIVATED", 12, ms(START + dt.timedelta(days=200, hours=3)))


# ---------------------------------------------------------------------------
# Depolar, renkler, malzemeler
# ---------------------------------------------------------------------------
WAREHOUSES = [
    ("HAM-KMS", "Kumaş Hammadde Deposu"),
    ("HAM-AKS", "Aksesuar ve Yardımcı Malzeme Deposu"),
    ("KSM-HAT", "Kesimhane Ara Stok Alanı"),
    ("MAM-ANA", "Mamul Ürün Deposu"),
    ("SVK-HAZ", "Sevkiyat Hazırlık Alanı"),
    ("IAD-KRN", "İade ve Karantina Deposu"),
    ("FSN-EMN", "Fason Atölye Emanet Deposu"),
]
WH_FABRIC, WH_ACC, WH_CUT, WH_FG, WH_SHIP, WH_RET, WH_SUB = range(1, 8)

COLORS = {
    "SYH": "Siyah", "BYZ": "Beyaz", "LAC": "Lacivert", "GRI": "Gri Melanj", "ANT": "Antrasit",
    "BEJ": "Bej", "KHV": "Kahverengi", "HAK": "Haki", "ZMR": "Zümrüt Yeşili", "BRD": "Bordo",
    "KRM": "Kırmızı", "PMB": "Pembe", "PDR": "Pudra", "LIL": "Lila", "MOR": "Mor", "SAX": "Saks Mavi",
    "BBM": "Bebe Mavisi", "TSH": "Taş", "EKR": "Ekru", "HRD": "Hardal", "TRC": "Turuncu", "MNT": "Mint",
    "PTR": "Petrol", "VZN": "Vizon", "IND": "İndigo Denim", "KMV": "Koyu Mavi Denim", "AMV": "Açık Mavi Denim",
}
PALETTES = {
    "GEN": ["SYH", "BYZ", "LAC", "GRI", "ANT", "BEJ", "KHV", "HAK", "ZMR", "BRD", "KRM", "PMB", "PDR", "LIL",
            "SAX", "TSH", "EKR", "HRD", "MNT", "PTR", "VZN"],
    "DENIM": ["IND", "KMV", "AMV", "SYH", "ANT"],
    "KIDS": ["BYZ", "PMB", "BBM", "SAX", "MNT", "LIL", "HRD", "KRM", "LAC", "GRI", "EKR", "TRC"],
    "BABY": ["BYZ", "EKR", "PMB", "BBM", "MNT", "PDR", "GRI", "BEJ"],
    "OUTER": ["SYH", "LAC", "HAK", "ANT", "BEJ", "KHV", "BRD", "GRI", "PTR", "VZN"],
    "FORMAL": ["SYH", "LAC", "ANT", "GRI", "BEJ", "KHV", "BRD", "VZN", "TSH", "EKR"],
    "WOMEN": ["SYH", "BYZ", "EKR", "PDR", "PMB", "LIL", "MOR", "BRD", "ZMR", "SAX", "BEJ", "KRM", "VZN", "HRD"],
}

# kod: (ad, birim, TL fiyat araligi / birim)
FABRICS = {
    "SUP": ("Süprem %100 Pamuk 30/1 Penye", "METER", (85, 120)),
    "RIB": ("Ribana 2x1 Pamuk Likra", "METER", (95, 130)),
    "PIK": ("Pike Örme Kumaş %100 Pamuk", "METER", (110, 150)),
    "INT": ("İnterlok Penye Kumaş", "METER", (100, 135)),
    "IKI": ("2 İplik Pamuk Kumaş", "METER", (115, 155)),
    "UCS": ("3 İplik Şardonlu Kumaş", "METER", (140, 190)),
    "POL": ("Polar Kumaş Anti-Pilling", "METER", (120, 160)),
    "POP": ("Poplin Dokuma %100 Pamuk", "METER", (130, 180)),
    "OXF": ("Oxford Gömleklik Dokuma", "METER", (150, 210)),
    "DN12": ("Denim 12 oz %100 Pamuk", "METER", (210, 280)),
    "DN10": ("Streç Denim 10.5 oz", "METER", (220, 300)),
    "GAB": ("Gabardin Pamuk Likra", "METER", (170, 240)),
    "KTN": ("Keten Viskon Karışım Dokuma", "METER", (190, 260)),
    "VSK": ("Viskon Dokuma Kumaş", "METER", (120, 170)),
    "SFN": ("Şifon Kumaş", "METER", (110, 160)),
    "KRP": ("Krep Kumaş", "METER", (130, 185)),
    "SAT": ("Saten Kumaş", "METER", (150, 210)),
    "SCB": ("Scuba Kumaş", "METER", (160, 220)),
    "KSE": ("Kaşe Kumaş Yün Karışım", "METER", (380, 520)),
    "TVT": ("Tüvit Kumaş", "METER", (340, 480)),
    "SSH": ("Softshell Kumaş", "METER", (260, 340)),
    "NYL": ("Su İtici Naylon Taffeta", "METER", (150, 210)),
    "AST": ("Astar Taffeta Kumaş", "METER", (55, 80)),
    "LYC": ("Tayt Kumaşı Polyamid Likra", "METER", (170, 230)),
    "KDF": ("Kadife Kumaş", "METER", (190, 260)),
    "MUS": ("Müslin %100 Pamuk", "METER", (95, 130)),
    "TRK": ("Triko İpliği Akrilik Yün Karışım", "KILOGRAM", (380, 520)),
}

# kod: (ad, birim, kurus fiyat, tur)
ACCESSORIES = {
    "ETK-ANA": ("Dokuma Ana Etiket REGULON", "PIECE", 120, "PKG"),
    "ETK-BDN": ("Beden Etiketi", "PIECE", 35, "PKG"),
    "ETK-YKM": ("Yıkama Talimatı Etiketi Saten", "PIECE", 45, "PKG"),
    "ETK-KRT": ("Karton Askılı Ürün Etiketi", "PIECE", 180, "PKG"),
    "ETK-DRI": ("Jakron Deri Bel Etiketi", "PIECE", 750, "PKG"),
    "PKT-PE": ("Şeffaf PE Ürün Poşeti Yapışkanlı", "PIECE", 90, "PKG"),
    "PKT-ASK": ("Plastik Elbise Askısı", "PIECE", 650, "PKG"),
    "DGM-POL-11": ("Polyester Düğme 11 mm", "PIECE", 60, "ACC"),
    "DGM-POL-15": ("Polyester Düğme 15 mm", "PIECE", 90, "ACC"),
    "DGM-JEAN-17": ("Metal Jean Düğmesi 17 mm", "PIECE", 450, "ACC"),
    "DGM-KRK-20": ("Kemik Görünümlü Ceket Düğmesi 20 mm", "PIECE", 350, "ACC"),
    "DGM-CTC-12": ("Metal Çıtçıt 12 mm", "PIECE", 120, "ACC"),
    "FRM-MTL-18": ("Metal Fermuar 18 cm", "PIECE", 1400, "ACC"),
    "FRM-GZL-50": ("Gizli Fermuar 50 cm", "PIECE", 900, "ACC"),
    "FRM-GZL-20": ("Gizli Fermuar 20 cm", "PIECE", 600, "ACC"),
    "FRM-VSL-60": ("Vislon Ayrılır Fermuar 60 cm", "PIECE", 3800, "ACC"),
    "FRM-NYL-15": ("Naylon Fermuar 15 cm", "PIECE", 550, "ACC"),
    "PRC-JEAN": ("Jean Perçini Antik Bakır", "PIECE", 80, "ACC"),
    "OMZ-VTK": ("Omuz Vatkası", "PIECE", 900, "ACC"),
    "LST-30": ("Bel Lastiği 3 cm", "METER", 1200, "ACC"),
    "LST-10": ("Lastik 1 cm", "METER", 450, "ACC"),
    "KPI-IPI": ("Kapüşon / Bel İpi", "METER", 600, "ACC"),
    "TELA-YP": ("Yapışkanlı Tela", "METER", 3500, "ACC"),
    "CEP-AST": ("Cep Astarı Pamuk Polyester - Beyaz", "METER", 4500, "ACC"),
    "ELYF": ("Elyaf Vatka Dolgu", "KILOGRAM", 18000, "ACC"),
    "BSK-SBL": ("Serigrafi Baskı Boyası Su Bazlı", "KILOGRAM", 42000, "ACC"),
    "NKS-IPL": ("Nakış İpliği Viskon - Karışık Renk", "METER", 3, "THR"),
}

MAT = {}          # kod -> id
MINFO = {}        # id -> dict


def material(code, name, unit, price, kind):
    if code in MAT:
        return MAT[code]
    mid = materials.add(code, name, unit)
    MAT[code] = mid
    MINFO[mid] = dict(code=code, unit=unit, price=price, kind=kind,
                      wh=WH_FABRIC if kind in ("FAB", "YARN") else WH_ACC)
    return mid


def fabric_material(fab, color):
    name, unit, (lo, hi) = FABRICS[fab]
    code = f"IPL-TRK-{color}" if fab == "TRK" else f"KMS-{fab}-{color}"
    price = int(round(R.uniform(lo, hi), 1) * 100)
    return material(code, f"{name} - {COLORS[color]}", unit, price, "YARN" if fab == "TRK" else "FAB")


def thread_material(color):
    return material(f"DIP-120-{color}", f"Dikiş İpliği Polyester 120 No - {COLORS[color]}", "METER", 2, "THR")


def acc_material(code):
    name, unit, price, kind = ACCESSORIES[code]
    return material(code, name, unit, price, kind)


# ---------------------------------------------------------------------------
# Kategoriler ve urunler
# ---------------------------------------------------------------------------
SIZES = {
    "ADULT": ["XS", "S", "M", "L", "XL", "XXL", "3XL"],
    "WAIST": ["28", "29", "30", "31", "32", "33", "34", "36", "38"],
    "WNUM": ["34", "36", "38", "40", "42", "44", "46"],
    "KIDS": ["2-3Y", "3-4Y", "4-5Y", "5-6Y", "7-8Y", "9-10Y", "11-12Y", "13-14Y"],
    "BABY": ["0-3M", "3-6M", "6-9M", "9-12M", "12-18M", "18-24M"],
}
SIZE_FACTOR = {
    "ADULT": lambda i: 0.86 + 0.06 * i,
    "WAIST": lambda i: 0.90 + 0.028 * i,
    "WNUM": lambda i: 0.88 + 0.04 * i,
    "KIDS": lambda i: 0.70 + 0.09 * i,
    "BABY": lambda i: 0.70 + 0.10 * i,
}
STYLE_FX = {"Oversize": 1.12, "Uzun Kollu": 1.18, "Crop": 0.85, "Maxi": 1.35, "Mini": 0.8, "Midi": 1.1,
            "Kruvaze": 1.1, "Wide Leg": 1.15, "Skinny": 0.92, "Relaxed Fit": 1.06, "Slim Fit": 0.96}

LABELS = [("ETK-ANA", 1), ("ETK-BDN", 1), ("ETK-YKM", 1), ("ETK-KRT", 1), ("PKT-PE", 1)]

CATEGORIES = [
    dict(key="TS", name="T-Shirt", w=230, genders=["Erkek", "Kadın", "Unisex"], sizes="ADULT", pal="GEN",
         fabrics=["SUP", "INT"], cons=1.15, sec=[("RIB", 0.08)], acc=[], thread=140, hanger=False,
         price=(240, 620), labor=(22, 40), coll=["SS25", "SS26", "BASIC", "RESORT26"],
         styles=["Basic", "Oversize", "Bisiklet Yaka", "V Yaka", "Baskılı", "Nakışlı", "Slim Fit", "Organik Pamuk",
                 "Çizgili", "Relaxed Fit", "Crop", "Yıkamalı", "Garnili", "Cepli"]),
    dict(key="PL", name="Polo Yaka T-Shirt", w=100, genders=["Erkek", "Kadın"], sizes="ADULT", pal="GEN",
         fabrics=["PIK"], cons=1.25, sec=[("RIB", 0.12)], acc=[("DGM-POL-11", 3)], thread=170, hanger=False,
         price=(420, 900), labor=(35, 55), coll=["SS25", "SS26", "BASIC", "OFFICE"],
         styles=["Basic", "Slim Fit", "Nakışlı", "Çizgili", "Regular Fit", "Uzun Kollu", "Premium", "Garnili"]),
    dict(key="GM", name="Gömlek", w=150, genders=["Erkek", "Kadın"], sizes="ADULT", pal="FORMAL",
         fabrics=["POP", "OXF", "KTN"], cons=1.7, sec=[], acc=[("DGM-POL-11", 9), ("TELA-YP", 0.25)],
         thread=220, hanger=True, price=(550, 1350), labor=(55, 90), coll=["OFFICE", "SS26", "AW25", "BASIC"],
         styles=["Slim Fit", "Regular Fit", "Oversize", "Uzun Kollu", "Kısa Kollu", "Hakim Yaka", "Düğmeli Yaka",
                 "Çizgili", "Ekose", "Cepli", "Keten Görünümlü"]),
    dict(key="BL", name="Bluz", w=90, genders=["Kadın"], sizes="ADULT", pal="WOMEN",
         fabrics=["VSK", "SFN", "KRP", "SAT"], cons=1.3, sec=[], acc=[("DGM-POL-11", 5)], thread=160,
         hanger=True, price=(420, 1050), labor=(40, 70), coll=["SS25", "SS26", "RESORT26", "OFFICE"],
         styles=["Fırfırlı", "Balon Kollu", "V Yaka", "Kruvaze", "Desenli", "Basic", "Crop", "Bağlamalı", "Volanlı"]),
    dict(key="PN", name="Kumaş Pantolon", w=110, genders=["Erkek", "Kadın"], sizes="WAIST", pal="FORMAL",
         fabrics=["GAB", "KTN"], cons=1.35, sec=[],
         acc=[("CEP-AST", 0.25), ("FRM-NYL-15", 1), ("DGM-POL-15", 1), ("TELA-YP", 0.1)], thread=230,
         hanger=True, price=(650, 1450), labor=(55, 85), coll=["OFFICE", "AW25", "AW26", "BASIC"],
         styles=["Slim Fit", "Regular Fit", "Wide Leg", "Pileli", "Chino", "Kargo", "Yüksek Bel", "Paça Lastikli"]),
    dict(key="JN", name="Jean Pantolon", w=140, genders=["Erkek", "Kadın"], sizes="WAIST", pal="DENIM",
         fabrics=["DN12", "DN10"], cons=1.45, sec=[],
         acc=[("CEP-AST", 0.25), ("FRM-MTL-18", 1), ("DGM-JEAN-17", 1), ("PRC-JEAN", 6), ("ETK-DRI", 1)],
         thread=260, hanger=False, price=(750, 1750), labor=(60, 95), coll=["DENIM", "AW25", "AW26", "SS26"],
         styles=["Skinny", "Slim Fit", "Regular Fit", "Mom Fit", "Wide Leg", "Straight", "Yırtık Detaylı",
                 "Taşlanmış", "Yüksek Bel", "Bootcut"]),
    dict(key="SR", name="Şort", w=80, genders=["Erkek", "Kadın"], sizes="ADULT", pal="GEN",
         fabrics=["GAB", "DN10", "KTN", "IKI"], cons=0.75, sec=[], acc=[("LST-30", 0.9), ("KPI-IPI", 1.1)],
         thread=120, hanger=False, price=(320, 780), labor=(25, 45), coll=["SS25", "SS26", "RESORT26"],
         styles=["Bermuda", "Kargo", "Basic", "Paçası Kıvrık", "Relaxed Fit", "Denim Görünümlü", "Yüksek Bel"]),
    dict(key="ET", name="Etek", w=70, genders=["Kadın"], sizes="WNUM", pal="WOMEN",
         fabrics=["KRP", "DN10", "VSK", "KSE"], cons=0.9, sec=[], acc=[("FRM-GZL-20", 1)], thread=110,
         hanger=True, price=(420, 1050), labor=(35, 60), coll=["SS26", "AW25", "AW26", "OFFICE"],
         styles=["Mini", "Midi", "Maxi", "Pileli", "Kalem", "Kloş", "Yırtmaçlı", "Asimetrik"]),
    dict(key="EL", name="Elbise", w=120, genders=["Kadın"], sizes="ADULT", pal="WOMEN",
         fabrics=["VSK", "SFN", "KRP", "SAT", "KTN"], cons=2.3, sec=[("AST", 1.0)], acc=[("FRM-GZL-50", 1)],
         thread=260, hanger=True, price=(850, 2200), labor=(70, 120), coll=["SS25", "SS26", "RESORT26", "AW26"],
         styles=["Mini", "Midi", "Maxi", "Kruvaze", "Askılı", "Gömlek", "Fırfırlı", "Desenli", "Kloş", "Saten Görünümlü"]),
    dict(key="SW", name="Sweatshirt", w=110, genders=["Erkek", "Kadın", "Unisex"], sizes="ADULT", pal="GEN",
         fabrics=["UCS", "IKI"], cons=1.6, sec=[("RIB", 0.25)], acc=[], thread=200, hanger=False,
         price=(520, 1150), labor=(40, 65), coll=["AW25", "AW26", "ACTIVE", "BASIC"],
         styles=["Basic", "Oversize", "Bisiklet Yaka", "Baskılı", "Nakışlı", "Yarım Fermuarlı", "Crop", "Relaxed Fit"]),
    dict(key="HD", name="Kapüşonlu Sweatshirt", w=100, genders=["Unisex", "Erkek", "Kadın"], sizes="ADULT", pal="GEN",
         fabrics=["UCS"], cons=1.9, sec=[("RIB", 0.25)], acc=[("KPI-IPI", 1.4)], thread=230, hanger=False,
         price=(650, 1450), labor=(45, 75), coll=["AW25", "AW26", "ACTIVE"],
         styles=["Basic", "Oversize", "Baskılı", "Nakışlı", "Kanguru Cepli", "Fermuarlı", "Relaxed Fit"]),
    dict(key="EA", name="Eşofman Altı", w=100, genders=["Erkek", "Kadın", "Unisex"], sizes="ADULT", pal="GEN",
         fabrics=["UCS", "IKI"], cons=1.3, sec=[("RIB", 0.15)], acc=[("LST-30", 0.9), ("KPI-IPI", 1.2)],
         thread=190, hanger=False, price=(420, 980), labor=(32, 55), coll=["ACTIVE", "AW25", "AW26", "BASIC"],
         styles=["Jogger", "Basic", "Wide Leg", "Kargo Cepli", "Paçası Lastikli", "Relaxed Fit", "Şeritli"]),
    dict(key="TY", name="Tayt", w=60, genders=["Kadın"], sizes="ADULT", pal="WOMEN",
         fabrics=["LYC"], cons=0.9, sec=[], acc=[("LST-30", 0.75)], thread=110, hanger=False,
         price=(290, 680), labor=(20, 35), coll=["ACTIVE", "BASIC"],
         styles=["Yüksek Bel", "Toparlayıcı", "Dikişsiz Görünüm", "Cepli", "Basic", "Fitilli"]),
    dict(key="CK", name="Blazer Ceket", w=70, genders=["Erkek", "Kadın"], sizes="ADULT", pal="FORMAL",
         fabrics=["KSE", "TVT", "GAB", "KTN"], cons=2.0, sec=[("AST", 1.6)],
         acc=[("TELA-YP", 0.8), ("DGM-KRK-20", 6), ("OMZ-VTK", 2)], thread=320, hanger=True,
         price=(1750, 4400), labor=(140, 220), coll=["OFFICE", "AW25", "AW26"],
         styles=["Slim Fit", "Kruvaze", "Oversize", "Tek Düğmeli", "Ekose", "Regular Fit", "Kapaklı Cepli"]),
    dict(key="MT", name="Mont", w=80, genders=["Erkek", "Kadın", "Unisex"], sizes="ADULT", pal="OUTER",
         fabrics=["NYL", "SSH"], cons=2.2, sec=[("AST", 1.8)],
         acc=[("ELYF", 0.35), ("FRM-VSL-60", 1), ("KPI-IPI", 1.0)], thread=380, hanger=True,
         price=(1950, 4900), labor=(150, 240), coll=["AW25", "AW26"],
         styles=["Şişme", "Kapüşonlu", "Parka", "Su İtici", "Kısa", "Uzun", "Bomber", "Oversize"]),
    dict(key="YL", name="Yelek", w=50, genders=["Erkek", "Kadın"], sizes="ADULT", pal="OUTER",
         fabrics=["NYL", "POL"], cons=1.2, sec=[("AST", 1.0)], acc=[("ELYF", 0.2), ("FRM-VSL-60", 1)],
         thread=210, hanger=True, price=(850, 2100), labor=(70, 110), coll=["AW25", "AW26", "ACTIVE"],
         styles=["Şişme", "Polar", "Kapitone", "Dik Yaka", "Hafif", "Cepli"]),
    dict(key="HR", name="Hırka", w=60, genders=["Kadın", "Erkek"], sizes="ADULT", pal="GEN",
         fabrics=["TRK"], cons=0.45, sec=[], acc=[("DGM-POL-15", 6)], thread=90, hanger=True,
         price=(650, 1550), labor=(55, 85), coll=["AW25", "AW26", "BASIC"],
         styles=["Basic", "Oversize", "Örgü Desenli", "V Yaka", "Uzun", "Crop", "Cepli"]),
    dict(key="KZ", name="Triko Kazak", w=80, genders=["Erkek", "Kadın"], sizes="ADULT", pal="GEN",
         fabrics=["TRK"], cons=0.55, sec=[], acc=[], thread=80, hanger=False,
         price=(650, 1750), labor=(50, 80), coll=["AW25", "AW26", "BASIC"],
         styles=["Balıkçı Yaka", "Bisiklet Yaka", "V Yaka", "Saç Örgü", "Oversize", "Yarım Balıkçı", "Fitilli"]),
    dict(key="PJ", name="Pijama Takımı", w=70, genders=["Kadın", "Erkek"], sizes="ADULT", pal="GEN",
         fabrics=["SUP", "INT", "POP"], cons=2.6, sec=[("RIB", 0.1)], acc=[("LST-30", 0.9)], thread=300,
         hanger=False, price=(480, 1150), labor=(45, 70), coll=["BASIC", "AW25", "SS26"],
         styles=["Desenli", "Düz", "Biyeli", "Kısa Kollu", "Uzun Kollu", "Gömlek Yaka", "Çizgili"]),
    dict(key="CT", name="Çocuk T-Shirt", w=110, genders=["Kız Çocuk", "Erkek Çocuk"], sizes="KIDS", pal="KIDS",
         fabrics=["SUP"], cons=0.65, sec=[("RIB", 0.05)], acc=[], thread=90, hanger=False,
         price=(140, 390), labor=(12, 22), coll=["KIDS", "SS25", "SS26"],
         styles=["Baskılı", "Basic", "Çizgili", "Nakışlı", "Oversize", "Desenli"]),
    dict(key="BT", name="Bebek Tulum", w=70, genders=["Bebek"], sizes="BABY", pal="BABY",
         fabrics=["MUS", "INT", "SUP"], cons=0.8, sec=[], acc=[("DGM-CTC-12", 5)], thread=110, hanger=False,
         price=(240, 590), labor=(18, 32), coll=["KIDS"],
         styles=["Organik Pamuk", "Desenli", "Basic", "Kapüşonlu", "Patikli", "Fırfırlı", "Nakışlı"]),
]
MODEL_NAMES = ["Ege", "Bodrum", "Alaçatı", "Kaş", "Datça", "Assos", "Lara", "Derin", "Mira", "Ada", "Defne",
               "Pera", "Galata", "Moda", "Cihangir", "Kapadokya", "Efes", "Likya", "Truva", "Olimpos", "Selin",
               "Mavi", "Nehir", "Poyraz", "Lodos", "Rüzgar", "Ilgaz", "Uludağ", "Erciyes", "Palandöken",
               "Fethiye", "Göcek", "Ayvalık", "Cunda", "Bozcaada", "Gökçeada", "Amasra", "Safranbolu", "Mardin",
               "Hatay", "Sinop", "Kaz Dağı", "Zeytin", "Lavanta", "Mercan", "Inci", "Safir", "Yakut", "Zümrüt",
               "Atlas", "Orion", "Vega", "Nova", "Luna", "Sol", "Aria", "Elif", "Ece", "Asya", "Deniz"]
COLLECTIONS = [
    ("SS25", "İlkbahar-Yaz 2025", "2025 İlkbahar-Yaz"), ("AW25", "Sonbahar-Kış 2025", "2025 Sonbahar-Kış"),
    ("SS26", "İlkbahar-Yaz 2026", "2026 İlkbahar-Yaz"), ("AW26", "Sonbahar-Kış 2026", "2026 Sonbahar-Kış"),
    ("RESORT26", "Resort 2026 Kapsül", "2026 Yaz"), ("BASIC", "Sezonsuz Basic Koleksiyon", "Sürekli"),
    ("DENIM", "Denim Atelier", "Sürekli"), ("KIDS", "Mini Regulon Çocuk & Bebek", "Sürekli"),
    ("ACTIVE", "Active & Lounge", "Sürekli"), ("OFFICE", "Ofis Şıklığı", "Sürekli"),
]
COLL_ID = {}
PRODUCTS = []      # dict: id, cat, fabric, style, price, labor, variants=[(vid,color,size,bom_id)]
VARIANT = {}       # vid -> dict(product, color, size, bom)
BOM = {}           # bom_id -> {mid: qpu}


def build_catalog():
    for code, name, season in COLLECTIONS:
        COLL_ID[code] = collections.add(code, name, season)
    for code in ACCESSORIES:
        acc_material(code)
    acc_material("NKS-IPL")

    total_w = sum(c["w"] for c in CATEGORIES)
    plan = []
    for c in CATEGORIES:
        plan += [c] * round(N_PRODUCTS * c["w"] / total_w)
    while len(plan) < N_PRODUCTS:
        plan.append(CATEGORIES[0])
    plan = plan[:N_PRODUCTS]
    R.shuffle(plan)
    seq = defaultdict(int)
    names = set()
    t_cat = START - dt.timedelta(days=2)
    for cat in plan:
        seq[cat["key"]] += 1
        pcode = f"{cat['key']}-{seq[cat['key']]:05d}"
        for _ in range(200):
            style = pick(cat["styles"])
            gender = pick(cat["genders"])
            pname = f"{pick(MODEL_NAMES)} {style} {cat['name']} - {gender}"
            if pname not in names:
                break
        else:
            pname = f"{pname} {pcode}"
        names.add(pname)
        pid = products.add(pcode, pname)
        fab = pick(cat["fabrics"])
        coll = pick(cat["coll"])
        lo, hi = cat["price"]
        price = int((round(R.uniform(lo, hi) / 10) * 10 - 0.10) * 100)
        labor = int(R.uniform(*cat["labor"]) * 100)
        fab_name = FABRICS[fab][0]
        notes = (f"Ana kumaş: {fab_name}. Kategori: {cat['name']}. Model: {style}. "
                 f"Dikiş: {'4 iplik overlok, reçme etek' if fab in ('SUP', 'INT', 'IKI', 'UCS', 'PIK', 'RIB', 'LYC') else 'düz dikiş + overlok, ütülü dikiş payı'}. "
                 f"Yıkama: {'30°C' if fab not in ('KSE', 'TVT') else 'kuru temizleme'}. "
                 f"Kesim fire hedefi: %{R.randint(3, 6)}. Ölçü tablosu ve pastal planı model föyünde.")
        models.add(f"MDL-{pcode}", pname, COLL_ID[coll], pid, notes)
        p = dict(id=pid, code=pcode, cat=cat, fabric=fab, style=style, price=price, labor=labor, variants=[])
        PRODUCTS.append(p)

        palette = PALETTES[cat["pal"]]
        ncol = min(len(palette), weighted([(2, 25), (3, 35), (4, 25), (5, 15)]))
        colors = R.sample(palette, ncol)
        scale = SIZES[cat["sizes"]]
        nsz = min(len(scale), R.randint(4, 7))
        st = R.randint(0, len(scale) - nsz)
        sizes = list(range(st, st + nsz))
        t_cat += dt.timedelta(minutes=R.randint(1, 8))
        act(t_cat, PM[0], "Products", "CREATED", pcode, pname)
        style_fx = STYLE_FX.get(style, 1.0)
        v2 = R.random() < 0.04
        for color in colors:
            for si in sizes:
                size = scale[si]
                vid = variants.add(pid, f"{pcode}-{color}-{size}", size, COLORS[color])
                sf = SIZE_FACTOR[cat["sizes"]](si)
                comps = {}
                comps[fabric_material(fab, color)] = max(1, round(cat["cons"] * style_fx * sf * 1000))
                for sfab, q in cat["sec"]:
                    m = fabric_material(sfab, color)
                    comps[m] = comps.get(m, 0) + max(1, round(q * sf * 1000))
                comps[thread_material(color)] = round(cat["thread"] * sf) * 1000
                for code, q in LABELS:
                    comps[MAT[code]] = q * 1000
                if cat["hanger"]:
                    comps[MAT["PKT-ASK"]] = 1000
                for code, q in cat["acc"]:
                    m = MAT[code]
                    if MINFO[m]["unit"] == "PIECE":
                        comps[m] = int(q) * 1000
                    else:
                        comps[m] = max(1, round(q * sf * 1000))
                if style == "Baskılı":
                    comps[MAT["BSK-SBL"]] = round(18 * sf)
                if style == "Nakışlı":
                    comps[MAT["NKS-IPL"]] = 35_000
                bom_t = t_cat + MIN
                bid = bom_versions.add(vid, "V1", PM[0], bom_t)
                for m, q in comps.items():
                    bom_components.add(bid, m, q)
                BOM[bid] = comps
                if v2:
                    comps2 = dict(comps)
                    main = MAT[f"IPL-TRK-{color}" if fab == "TRK" else f"KMS-{fab}-{color}"]
                    comps2[main] = max(1, round(comps[main] * 0.96))
                    bid = bom_versions.add(vid, "V2", PM[1], START + dt.timedelta(days=R.randint(120, 400)))
                    for m, q in comps2.items():
                        bom_components.add(bid, m, q)
                    BOM[bid] = comps2
                p["variants"].append(vid)
                VARIANT[vid] = dict(product=p, color=color, size=size, bom=bid)
    for code in list(MAT):
        act(START - dt.timedelta(days=4), INV[0], "Materials", "CREATED", code, "")


# ---------------------------------------------------------------------------
# Musteriler ve tedarikciler
# ---------------------------------------------------------------------------
CITIES = [("İstanbul", "212"), ("İstanbul", "216"), ("Ankara", "312"), ("İzmir", "232"), ("Bursa", "224"),
          ("Antalya", "242"), ("Adana", "322"), ("Gaziantep", "342"), ("Konya", "332"), ("Kayseri", "352"),
          ("Eskişehir", "222"), ("Samsun", "362"), ("Trabzon", "462"), ("Denizli", "258"), ("Mersin", "324")]
DISTRICTS = ["Merkez", "Organize Sanayi Bölgesi", "Çarşı", "Cumhuriyet Mah.", "Atatürk Cad.", "İstiklal Mah.",
             "Fatih Mah.", "Yeni Mah.", "Sanayi Sitesi", "Gazi Bulvarı"]
CUSTOMER = {}      # id -> dict(type, address, receiver, discount, vat)


def slug(s):
    tr = str.maketrans("çğıöşüÇĞİÖŞÜ", "cgiosuCGIOSU")
    return "".join(ch for ch in s.translate(tr).lower() if ch.isalnum())


def phone(area):
    return f"+90 {area} {R.randint(200, 999)} {R.randint(10, 99)} {R.randint(10, 99)}"


def build_parties():
    chain_a = ["Moda", "Trend", "Stil", "Vitrin", "Kumsal", "Anadolu", "Yıldız", "Marmara", "Akdeniz", "Kuzey",
               "Gökkuşağı", "Lale", "Pırlanta", "Zirve", "Park", "Kent", "Liman", "Çınar", "Atlas", "Sedef"]
    chain_b = ["Giyim Mağazaları A.Ş.", "Mağazacılık Ltd. Şti.", "Tekstil Perakende A.Ş.", "Moda Evi Ltd. Şti.",
               "Konfeksiyon Pazarlama A.Ş.", "Hazır Giyim Tic. Ltd. Şti."]
    boutique = ["Butik", "Concept Store", "Atelier", "Showroom", "Moda Evi"]
    ecom = ["Online", "Shop", "Market", "Store", "Moda"]
    export = [("Nordmode GmbH", "Almanya", "49"), ("Stadtmode Handels GmbH", "Almanya", "49"),
              ("Van Dijk Fashion B.V.", "Hollanda", "31"), ("Brightline Apparel Ltd.", "Birleşik Krallık", "44"),
              ("Maison Lumière SARL", "Fransa", "33"), ("Moda Milano S.r.l.", "İtalya", "39"),
              ("Polska Odzież Sp. z o.o.", "Polonya", "48"), ("Balkan Textile DOO", "Sırbistan", "381"),
              ("Al Noor Garments LLC", "BAE", "971"), ("Scandi Wear AB", "İsveç", "46"),
              ("Alpen Kleidung GmbH", "Avusturya", "43"), ("Iberia Moda S.L.", "İspanya", "34")]
    used = set()
    n = 0
    t = START - dt.timedelta(days=1)
    while n < N_CUSTOMERS:
        typ = weighted([("CHAIN", 30), ("BOUTIQUE", 45), ("ECOM", 15), ("EXPORT", 10)])
        city, area = pick(CITIES)
        if typ == "CHAIN":
            name = f"{pick(chain_a)} {pick(chain_a)} {pick(chain_b)}"
        elif typ == "BOUTIQUE":
            name = f"{pick(MODEL_NAMES)} {pick(boutique)} - {city}"
        elif typ == "ECOM":
            name = f"{pick(chain_a)}{pick(ecom)} E-Ticaret A.Ş."
        else:
            ename, country, cc = pick(export)
            if ename in used:
                continue
            name = ename
            city = country
        if name in used:
            continue
        used.add(name)
        n += 1
        code = f"MST-{n:04d}"
        email = f"siparis@{slug(name.split(' ')[0] + name.split(' ')[1])[:20]}.com.tr" if typ != "EXPORT" \
            else f"purchasing@{slug(name)[:18]}.com"
        tel = phone(area) if typ != "EXPORT" else f"+{cc} {R.randint(20, 99)} {R.randint(1000000, 9999999)}"
        cid = customers.add(code, name, email if R.random() < 0.92 else None, tel if R.random() < 0.95 else None)
        addr = (f"{pick(DISTRICTS)}, No:{R.randint(1, 180)}, {city}" if typ != "EXPORT"
                else f"{R.randint(1, 200)} Logistics Park, Gate {R.randint(1, 12)}, {city}")
        CUSTOMER[cid] = dict(type=typ, address=addr, receiver=f"Mal Kabul - {name[:40]}",
                             discount=weighted([(0, 40), (500, 30), (1000, 20), (1500, 10)]),
                             vat=0 if typ == "EXPORT" else 1000,
                             weight={"CHAIN": 6, "BOUTIQUE": 1.2, "ECOM": 3, "EXPORT": 4}[typ])
        t += dt.timedelta(minutes=R.randint(2, 15))
        act(t, PM[0], "Customers", "CREATED", code, name)

    sup_types = [("FAB", 24, ["Örme Kumaş", "Dokuma Kumaş", "Tekstil", "Denim", "Kumaş Boya Apre"],
                  [("Bursa", "224"), ("Denizli", "258"), ("İstanbul", "212"), ("Uşak", "276"), ("Kahramanmaraş", "344"),
                   ("Gaziantep", "342"), ("Tekirdağ", "282")]),
                 ("YARN", 4, ["İplik", "Triko İplik"], [("Kahramanmaraş", "344"), ("Gaziantep", "342"), ("Bursa", "224")]),
                 ("THR", 4, ["Dikiş İplikleri", "Nakış İplikleri"], [("İstanbul", "212"), ("Bursa", "224")]),
                 ("ACC", 9, ["Aksesuar", "Düğme Fermuar", "Tekstil Aksesuarları", "Metal Aksesuar"],
                  [("İstanbul", "212"), ("İzmir", "232"), ("Bursa", "224")]),
                 ("PKG", 5, ["Etiket Ambalaj", "Matbaa ve Etiket", "Ambalaj"], [("İstanbul", "216"), ("Ankara", "312")]),
                 ("SUB", 16, ["Konfeksiyon Atölyesi", "Fason Dikim", "Tekstil Atölyesi", "Hazır Giyim Fason"],
                  [("İstanbul", "212"), ("İstanbul", "216"), ("Tekirdağ", "282"), ("Bursa", "224"), ("Denizli", "258"),
                   ("Malatya", "422"), ("Adıyaman", "416")])]
    words = ["Akın", "Bereket", "Doruk", "Ekin", "Ergin", "Gülsen", "Hilal", "Işık", "Kardelen", "Kuzey", "Marmara",
             "Nur", "Öz", "Pamuk", "Saray", "Serin", "Tan", "Toros", "Umut", "Yaprak", "Yeşil", "Yılmazlar", "Zafer",
             "Aydın", "Başak", "Çağ", "Demir", "Ferah", "Güven", "Karadeniz", "Meltem", "Orkide", "Sevgi", "Tuna"]
    used = set()
    n = 0
    t = START - dt.timedelta(days=1)
    for typ, count, sectors, places in sup_types:
        k = 0
        while k < count:
            name = f"{pick(words)} {pick(sectors)} {pick(['San. ve Tic. A.Ş.', 'San. Tic. Ltd. Şti.', 'Tekstil Ltd. Şti.'])}"
            if typ == "SUB":
                name = f"{pick(words)} {pick(sectors)} - {pick(places)[0]}"
            if name in used:
                continue
            used.add(name)
            k += 1
            n += 1
            city, area = pick(places)
            sid = suppliers.add(f"TED-{n:04d}", name, f"satis@{slug(name.split(' ')[0] + name.split(' ')[1])[:22]}.com.tr",
                                phone(area))
            SUPPLIERS[typ].append(sid)
            t += dt.timedelta(minutes=R.randint(2, 15))
            act(t, PUR[0], "Suppliers", "CREATED", f"TED-{n:04d}", name)
            if typ == "SUB":
                supplier_caps.add(sid, R.choice([80, 120, 150, 200, 250, 300, 400]), R.randint(1, 4), PM[0],
                                  START + dt.timedelta(days=R.randint(5, 60)))


SUPPLIERS = defaultdict(list)


def supplier_for(mid):
    kind = MINFO[mid]["kind"]
    pool = SUPPLIERS[{"FAB": "FAB", "YARN": "YARN", "THR": "THR", "ACC": "ACC", "PKG": "PKG"}[kind]]
    # her malzemenin sabit bir ana tedarikcisi + ara sira alternatif tedarikci
    main = pool[mid % len(pool)]
    return main if R.random() < 0.85 else pick(pool)


# ---------------------------------------------------------------------------
# Stok motoru (StockPosting karsiligi)
# ---------------------------------------------------------------------------
LOTS_BY_MAT = defaultdict(list)    # mid -> [lot_id] (hammadde depolari)
LOT_KEY = {}                        # (mid, wh, lot, roll) -> lot_id
LOT_READY = {}
LOT_SEQ = defaultdict(int)


def find_or_create_lot(mid, wh, lot_code, roll_code, ready):
    key = (mid, wh, lot_code, roll_code)
    if key in LOT_KEY:
        return LOT_KEY[key]
    lid = stock_lots.add(mid, wh, lot_code, roll_code, 0, 0)
    LOT_KEY[key] = lid
    LOT_READY[lid] = ready
    if wh in (WH_FABRIC, WH_ACC):
        LOTS_BY_MAT[mid].append(lid)
    return lid


def lot_avail(lid):
    r = stock_lots.row(lid)
    return r[5] - r[6]


def mv(key, lid, kind, q, dphys, dres, res, actor, t):
    r = stock_lots.row(lid)
    r[5] += dphys
    r[6] += dres
    assert 0 <= r[6] <= r[5], (key, r)
    movements.add(key, lid, kind, q, dphys, dres, res, actor, t)


def reserve(reference, lid, q, actor, t, key):
    rid = reservations.add(reference, lid, q, q, "ACTIVE", actor, t)
    mv(key, lid, "RESERVE", q, 0, q, rid, actor, t)
    return rid


def settle(key, rid, q, consume, actor, t):
    r = reservations.row(rid)
    assert r[4] >= q > 0
    r[4] -= q
    if r[4] == 0:
        r[5] = "CONSUMED" if consume else "RELEASED"
    mv(key, r[2], "RESERVATION_CONSUMPTION" if consume else "RELEASE", q, -q if consume else 0, -q, rid, actor, t)


def available(mid, t):
    return sum(lot_avail(l) for l in LOTS_BY_MAT[mid] if LOT_READY[l] <= t)


def round_purchase(mid, q):
    unit = MINFO[mid]["unit"]
    mult = R.uniform(1.3, 2.2)
    if MINFO[mid]["kind"] == "FAB":
        step = 50_000              # 50 metrelik top
    elif MINFO[mid]["kind"] == "YARN" or unit == "KILOGRAM":
        step = 25_000              # 25 kg
    elif MINFO[mid]["kind"] == "THR" or unit == "METER":
        step = 5_000_000 if MINFO[mid]["kind"] == "THR" else 100_000
    else:
        step = 500_000             # 500 adetlik paket
    return max(step, math.ceil(q * mult / step) * step)


# ---------------------------------------------------------------------------
# Satinalma (PurchaseService karsiligi)
# ---------------------------------------------------------------------------
def create_po(supplier, lines, t_created, status, receive_plan=None, mrp=None, actor=None):
    """lines: [(mid, qty)]; receive_plan: [(t, {mid: qty})]; status: hedef durum."""
    actor = actor or pick(PUR)
    number_ = number("PO-", t_created)
    po = pos.add(number_, supplier, "DRAFT", actor, t_created)
    lmap = {}
    t = t_created
    if mrp:
        act(t, actor, "Purchasing", "CREATED_FROM_MRP", number_, f"Customer order #{mrp[0]}; warehouse #{mrp[1]}")
        mrp_links.add(po, mrp[0], mrp[1], actor, t)
        op_audit.add(mrp[0], None, "MRP_PO_CREATED", f"{number_} (#{po})", actor, t)
    for mid, q in lines:
        lid = po_lines.add(po, mid, q, 0)
        lmap[mid] = lid
        if not mrp:
            act(t, actor, "Purchasing", "LINE_ADDED", number_, f"Line #{lid}; material #{mid}; quantity (thousandths) {q}")
        price = max(1, int(MINFO[mid]["price"] * R.uniform(0.95, 1.06)))
        disc = weighted([(0, 60), (300, 20), (500, 15), (1000, 5)])
        vat = 1000 if MINFO[mid]["kind"] in ("FAB", "YARN") else 2000
        g, dsc, net, vt, tot = pricing(material_cost(q, price), disc, vat)
        tp = t + MIN * R.randint(5, 90)
        pl_pricing.add(lid, price, disc, vat, g, dsc, net, vt, tot, "TRY", FIN[0], tp)
        act(tp, FIN[0], "Accounting", "PURCHASE_LINE_PRICED", number_, f"Line #{lid}; unit minor {price}; total minor {tot}")
    if status == "DRAFT":
        return po, []
    t_ord = clamp(t + dt.timedelta(hours=R.uniform(1, 30)))
    if receive_plan:
        first_r = min(p[0] for p in receive_plan)
        if t_ord >= first_r - MIN * 10:
            t_ord = t + (first_r - t) / 3
    if status == "CANCELLED":
        pos.set(po, "status", "CANCELLED")
        act(t_ord, actor, "Purchasing", "CANCELLED", number_, f"Purchase #{po}")
        if mrp:
            op_audit.add(mrp[0], None, "MRP_PO_CANCELLED", f"{number_} (#{po})", actor, t_ord)
        return po, []
    pos.set(po, "status", "ORDERED")
    act(t_ord, actor, "Purchasing", "ORDERED", number_, f"Purchase #{po}")
    if mrp:
        op_audit.add(mrp[0], None, "MRP_PO_ORDERED", f"{number_} (#{po})", actor, t_ord)
    lots = []
    for t_r, qty in receive_plan or []:
        wh = MINFO[next(iter(qty))]["wh"]
        rid = receipts.add(None, po, wh, actor, t_r)
        receipts.set(rid, "receipt_key", f"GRN-{rid:06d}")
        for mid, q in qty.items():
            lid = lmap[mid]
            LOT_SEQ[t_r.year] += 1
            lot_code = f"LOT{t_r.strftime('%y')}-{LOT_SEQ[t_r.year]:05d}"
            roll = f"TOP-{R.randint(1, 40):02d}" if MINFO[mid]["kind"] == "FAB" else ""
            lot = find_or_create_lot(mid, MINFO[mid]["wh"], lot_code, roll, t_r)
            mv(f"PO_RECEIPT:{rid}:{lid}", lot, "RECEIPT", q, q, 0, None, actor, t_r)
            receipt_lines.add(rid, lid, lot, q)
            po_lines.set(lid, "received_qty", po_lines.get(lid, "received_qty") + q)
            lots.append(lot)
        complete = all(po_lines.get(l, "received_qty") == po_lines.get(l, "quantity") for l in lmap.values())
        pos.set(po, "status", "RECEIVED" if complete else "PARTIALLY_RECEIVED")
        if mrp:
            op_audit.add(mrp[0], None, "MRP_PO_RECEIVED" if complete else "MRP_PO_PARTIALLY_RECEIVED",
                         f"{number_} (#{po}) receipt #{rid}", actor, t_r)
    return po, lots


def ensure_stock(req, t_from, t_need, order_id):
    """MRP: eksik malzemeler icin tedarikci bazinda satinalma siparisi acar ve t_need'den once teslim alir."""
    short = defaultdict(list)
    for mid, q in req.items():
        avail = available(mid, t_need)
        if avail < q:
            short[supplier_for(mid)].append((mid, round_purchase(mid, q - avail)))
    for sup, lines in short.items():
        t_po = rand_between(t_from, t_from + (t_need - t_from) * 0.35)
        t_r1 = rand_between(t_from + (t_need - t_from) * 0.45, t_need - MIN * 30)
        if R.random() < 0.15 and len(lines) >= 1:
            t_r0 = rand_between(t_po + MIN * 60, t_r1 - MIN * 10)
            first = {m: (q * R.randint(5, 8) // 10) // 1000 * 1000 or q for m, q in lines}
            plan = [(t_r0, {m: v for m, v in first.items() if v > 0}),
                    (t_r1, {m: q - first[m] for m, q in lines if q - first[m] > 0})]
            plan = [p for p in plan if p[1]]
        else:
            plan = [(t_r1, dict(lines))]
        mrp = (order_id, MINFO[lines[0][0]]["wh"]) if R.random() < 0.65 else None
        create_po(sup, lines, t_po, "RECEIVED", plan, mrp)


def replenishment_purchases():
    """Acilis stoklari ve periyodik (MRP disi) aksesuar/iplik alimlari, cesitli durumlarda."""
    acc_ids = [MAT[c] for c in ACCESSORIES] + [MAT["NKS-IPL"]]
    threads = [m for m, i in MINFO.items() if i["kind"] == "THR" and i["code"].startswith("DIP")]
    # acilis
    t0 = START - dt.timedelta(days=2)
    by_sup = defaultdict(list)
    for mid in acc_ids + R.sample(threads, min(len(threads), 15)):
        unit = MINFO[mid]["unit"]
        q = {"PIECE": R.choice([20_000, 30_000, 50_000]) * 1000, "METER": R.choice([2_000, 5_000]) * 1000,
             "KILOGRAM": 100_000}[unit]
        if MINFO[mid]["kind"] == "THR":
            q = 200_000_000
        by_sup[supplier_for(mid)].append((mid, q))
    for sup, lines in by_sup.items():
        create_po(sup, lines, t0, "RECEIVED", [(t0 + dt.timedelta(hours=R.randint(4, 40)), dict(lines))])
    # her ay birkac rutin alim
    month = START
    while month < NOW:
        for _ in range(R.randint(3, 6)):
            t = work_time(month + dt.timedelta(days=R.randint(0, 27), hours=R.randint(0, 9)))
            if t >= NOW - dt.timedelta(hours=6):
                continue
            sup_type = weighted([("ACC", 4), ("PKG", 4), ("THR", 3), ("FAB", 2)])
            pool = [m for m, i in MINFO.items() if i["kind"] == sup_type]
            if not pool:
                continue
            mids = R.sample(pool, min(len(pool), R.randint(1, 5)))
            lines = [(m, round_purchase(m, {"PIECE": 5_000_000, "METER": 400_000, "KILOGRAM": 50_000}[MINFO[m]["unit"]]
                                       if MINFO[m]["kind"] != "THR" else 30_000_000)) for m in mids]
            sup = supplier_for(mids[0])
            age = (NOW - t).days
            if age < 10:
                status = weighted([("DRAFT", 3), ("ORDERED", 5), ("PARTIALLY_RECEIVED", 2)])
            else:
                status = weighted([("RECEIVED", 80), ("CANCELLED", 6), ("PARTIALLY_RECEIVED", 6), ("ORDERED", 3)])
            if status in ("RECEIVED", "PARTIALLY_RECEIVED"):
                t_r = clamp(t + dt.timedelta(days=R.uniform(2, 9)))
                if status == "RECEIVED":
                    plan = [(t_r, dict(lines))]
                else:
                    plan = [(t_r, {m: max(1000, (q * R.randint(3, 7) // 10) // 1000 * 1000) for m, q in lines[:max(1, len(lines) - 1)]})]
                create_po(sup, lines, t, "ORDERED", plan)
            else:
                create_po(sup, lines, t, status)
        month += dt.timedelta(days=30)


# ---------------------------------------------------------------------------
# Uretim akisi
# ---------------------------------------------------------------------------
SEW_REASONS = ["Dikiş kayması", "Overlok atlaması", "Leke", "Ölçü dışı", "Kumaş hatası (delik)",
               "Ütü parlaması", "Yanlış beden etiketi", "Renk tonu farkı", "Simetri bozukluğu"]
QC_REASONS = ["Leke tespit edildi", "Ölçü toleransı dışında", "Dikiş hatası", "Kumaş hatası", "Etiket hatası",
              "Baskı hatası", "Renk farkı", "Fermuar arızası", "Düğme eksik / gevşek"]
OP_DESCS = [("Kesim işçiliği", 0.18), ("Dikim işçiliği", 0.55), ("Ütü ve paketleme", 0.15), ("Kalite kontrol", 0.07)]
STAGES = ["PLANNED", "MATERIAL_PREPARATION", "CUTTING_PARTIAL", "SEWING_PARTIAL", "QC_PARTIAL", "DONE"]


class Clock:
    """Siparis bazli zaman cizelgesi: faz oranlarina gore monoton zaman uretir."""

    def __init__(self, start, span):
        self.start, self.span, self.last = start, span, start

    def at(self, lo, hi):
        t = self.start + self.span * (lo + (hi - lo) * R.random())
        t = max(t, self.last + MIN * R.randint(1, 20))
        t = min(t, NOW - MIN * 2)
        self.last = t
        return t

    def frac(self, f):
        return min(self.start + self.span * f, NOW - MIN * 3)


def split_qty(n, parts):
    if parts <= 1 or n < parts:
        return [n]
    cuts = sorted(R.sample(range(1, n), parts - 1))
    out, prev = [], 0
    for c in cuts + [n]:
        out.append(c - prev)
        prev = c
    return [x for x in out if x > 0]


def plan_allocations(snapshot, n):
    """Kesim partisi icin malzeme basina U (net), W (fire), G (brut), A (rezerve)."""
    plan = {}
    for mid, qpu in snapshot.items():
        U = qpu * n
        unit, kind = MINFO[mid]["unit"], MINFO[mid]["kind"]
        if unit == "PIECE":
            W = 1000 * (R.randint(1, 3) if R.random() < 0.1 else 0)
            A = U + W + 1000 * (R.randint(1, 4) if R.random() < 0.3 else 0)
        else:
            rate = R.uniform(0.02, 0.06) if kind in ("FAB", "YARN") else R.uniform(0.0, 0.03)
            W = int(U * rate)
            A = U + W + int(U * (R.uniform(0, 0.03) if R.random() < 0.6 else 0))
        plan[mid] = (U, W, U + W, A)
    return plan


def allocate(cut_id, cut_no, mid, A, t, actor):
    out = []
    need = A
    for lid in sorted(LOTS_BY_MAT[mid], key=lambda l: LOT_READY[l]):
        if need == 0:
            break
        if LOT_READY[lid] > t:
            continue
        av = lot_avail(lid)
        if av <= 0:
            continue
        q = min(av, need)
        rid = reserve(f"CUTTING:{cut_id}", lid, q, actor, t, f"CUT_ALLOC:{cut_id}:{lid}")
        aid = allocations.add(cut_id, lid, rid, q)
        act(t, actor, "Cutting", "MATERIAL_ALLOCATED", cut_no, f"Allocation #{aid}; lot #{lid}; quantity (thousandths) {q}")
        out.append((aid, lid, rid, q))
        need -= q
    assert need == 0, f"stok yetersiz: material {mid}, eksik {need}"
    return out


def prod_status(pid, new, actor, t):
    old = prods.get(pid, "status")
    prods.set(pid, "status", new)
    prod_history.add(pid, old, new, actor, t)


class OrderState:
    def __init__(self, oid, number_):
        self.id, self.number, self.status = oid, number_, "DRAFT"

    def to(self, new, actor, t):
        if new != self.status:
            order_history.add(self.id, self.status, new, actor, t)
            self.status = new
            orders.set(self.id, "status", new)


def run_production(o, clock, line_id, vid, qty, target, allow_rejects, cut_plans):
    """Bir uretim emrini hedef asamaya kadar isletir. Donus: finished_stock id (veya None)."""
    actor = pick(PM)
    bom_id = VARIANT[vid]["bom"]
    p = VARIANT[vid]["product"]
    snapshot = BOM[bom_id]
    t = clock.at(0.0, 0.04)
    start_date = (t + dt.timedelta(days=R.randint(1, 4))).date()
    end_date = start_date + dt.timedelta(days=max(3, qty // 40 + R.randint(4, 12)))
    pid = prods.add(number("PROD-", t), line_id, bom_id, qty, start_date, end_date, "PLANNED", actor, t)
    prod_history.add(pid, None, "PLANNED", actor, t)
    for mid, q in snapshot.items():
        prod_materials.add(pid, mid, q)
    pnum = prods.get(pid, "production_number")

    # maliyet tahmini
    if R.random() < 0.7:
        te = t + MIN * R.randint(10, 300)
        lines = []
        for mid, q in snapshot.items():
            qty_t = q * qty
            unit_cost = MINFO[mid]["price"]
            lines.append((mid, qty_t, unit_cost, material_cost(qty_t, unit_cost)))
        mtot = sum(l[3] for l in lines)
        optot = p["labor"] * qty
        eid = cost_est.add(f"COST-EST-{pid}", pid, mtot, optot, "TRY", pick(FIN), te)
        for l in lines:
            cost_est_mat.add(eid, *l)
    if target == "PLANNED":
        return pid, None, "PLANNED"
    t = clock.at(0.04, 0.08)
    if o.status == "CONFIRMED":
        o.to("IN_PRODUCTION", actor, t)
    prod_status(pid, "MATERIAL_PREPARATION", actor, t)
    if target == "MATERIAL_PREPARATION":
        return pid, None, "MATERIAL_PREPARATION"

    # ---- kesim ----
    batches = cut_plans["batches"]
    n_done = len(batches) if STAGES.index(target) >= 3 else cut_plans["done"]
    completed_cuts = []
    gross_acc = defaultdict(int)
    first = True
    if cut_plans.get("cancel_first"):
        n0, plan0 = cut_plans["cancel_first"]
        tc = clock.at(0.2, 0.25)
        cid = cuttings.add(number("CUT-", tc), pid, n0, 0, "PLANNED", None, actor, tc)
        cno = cuttings.get(cid, "cutting_number")
        prod_status(pid, "CUTTING", actor, tc)
        first = False
        allocs = []
        for mid, (U, W, G, A) in plan0.items():
            allocs += allocate(cid, cno, mid, A, tc + MIN, actor)
        tx = tc + MIN * R.randint(30, 600)
        for aid, lid, rid, q in allocs:
            settle(f"CUT_CANCEL:{cid}:{aid}", rid, q, False, actor, tx)
        cuttings.set(cid, "status", "CANCELLED")
        act(tx, actor, "Cutting", "CANCELLED", cno, f"Cutting batch #{cid}")
        clock.last = max(clock.last, tx)
    for bi, (n, plan) in enumerate(batches):
        if bi > n_done:
            break
        tc = clock.at(0.2, 0.42)
        cid = cuttings.add(number("CUT-", tc), pid, n, 0, "PLANNED", None, actor, tc)
        cno = cuttings.get(cid, "cutting_number")
        if first:
            prod_status(pid, "CUTTING", actor, tc)
            first = False
        if bi == n_done:            # planli (tamamlanmamis) parti
            if cut_plans["alloc_open"]:
                for mid, (U, W, G, A) in plan.items():
                    allocate(cid, cno, mid, A, tc + MIN, actor)
            break
        allocs = defaultdict(list)
        for mid, (U, W, G, A) in plan.items():
            allocs[mid] = allocate(cid, cno, mid, A, tc + MIN, actor)
        tx = clock.at(0.2, 0.42)
        for mid, (U, W, G, A) in plan.items():
            rem_g, rem_w = G, W
            for aid, lid, rid, q in allocs[mid]:
                gross = min(q, rem_g)
                rem_g -= gross
                waste = min(rem_w, gross)
                rem_w -= waste
                if gross > 0:
                    settle(f"CUT_CONSUME:{cid}:{aid}", rid, gross, True, actor, tx)
                if q - gross > 0:
                    settle(f"CUT_RELEASE:{cid}:{aid}", rid, q - gross, False, actor, tx)
                consumptions.add(cid, aid, gross, waste)
                gross_acc[mid] += gross
            assert rem_g == 0 and rem_w == 0
        cuttings.set(cid, "status", "COMPLETED")
        cuttings.set(cid, "completed_qty", n)
        cuttings.set(cid, "operation_key", f"CUT-DONE-{cid}")
        act(tx, actor, "Cutting", "COMPLETED", cno, f"Completed units: {n}")
        completed_cuts.append((cid, n, tx))
    all_cut = len(completed_cuts) == len(batches)
    if all_cut:
        prod_status(pid, "SEWING", actor, completed_cuts[-1][2] + MIN)
        op_costs.add(f"OPC-{pid}-CUT", pid, OP_DESCS[0][0], int(p["labor"] * qty * OP_DESCS[0][1]), "TRY",
                     pick(FIN), completed_cuts[-1][2] + MIN * 30)
        if R.random() < 0.75:   # gerceklesen malzeme maliyeti
            tm = completed_cuts[-1][2] + MIN * R.randint(60, 900)
            lines = []
            for mid, g in gross_acc.items():
                if g <= 0:
                    continue
                uc = max(1, int(MINFO[mid]["price"] * R.uniform(0.96, 1.05)))
                lines.append((mid, g, uc, material_cost(g, uc)))
            mp = mat_cost.add(f"COST-MAT-{pid}", pid, sum(l[3] for l in lines), "TRY", pick(FIN), tm)
            for l in lines:
                mat_cost_lines.add(mp, *l)

    # ---- dikim ----
    target_i = STAGES.index(target)
    sew_full = target_i >= 4
    records = []
    for cid, n, tx in completed_cuts:
        if target == "CUTTING_PARTIAL" and R.random() < 0.5:
            continue
        ts_ = clock.at(0.35, 0.5)
        sid = sewings.add(number("SEW-", ts_), pid, cid, n, 0, 0, "IN_PROGRESS", actor, ts_)
        records.append(sid)
    # dikim islemleri
    sub_done = R.random() < 0.07 and sew_full
    for idx, sid in enumerate(records):
        n = sewings.get(sid, "received_qty")
        sno = sewings.get(sid, "sewing_number")
        if sew_full:
            to_process = n
        else:
            to_process = R.randint(0, max(0, n - 1))
        job = None
        if sub_done and idx == 0 and n >= 40:
            jq = int(n * R.uniform(0.3, 0.6))
            job = (jq,)
            internal = to_process - jq
        else:
            internal = to_process
        parts = split_qty(internal, R.randint(1, 3)) if internal > 0 else []
        k = 0
        pre = parts[:1] if job else parts
        post = parts[1:] if job else []

        def progress(part):
            nonlocal k
            k += 1
            rej = 0
            if allow_rejects and R.random() < 0.35 and part >= 10:
                rej = max(1, round(part * R.uniform(0.005, 0.03)))
            tp = clock.at(0.45, 0.7)
            sewing_progress.add(f"SEW-PRG-{sid}-{k}", sid, part - rej, rej, pick(SEW_REASONS) if rej else None,
                                pick(PM), tp)
            r = sewings.row(sid)
            r[5] += part - rej
            r[6] += rej

        for part in pre:
            progress(part)
        if job:
            jq = job[0]
            sup = pick(SUPPLIERS["SUB"])
            tj = clock.at(0.45, 0.55)
            jnum = number("SUB-", tj)
            cost = int(p["labor"] * jq * R.uniform(0.5, 0.8))
            jid = sub_jobs.add(jnum, pid, sup, jq, (tj + dt.timedelta(days=R.randint(5, 15))).date(), cost,
                               0, 0, "DRAFT", actor, None, None)
            act(tj, actor, "Subcontracting", "CREATED", jnum, f"Production #{pid}; supplier #{sup}; quantity: {jq}")
            tl = tj + MIN * R.randint(10, 120)
            sub_links.add(jid, sid, sewings.get(sid, "completed_qty"), sewings.get(sid, "rejected_qty"), actor, tl)
            act(tl, actor, "Subcontracting", "SEWING_LINKED", jnum, f"Sewing #{sid}; historical receipt quantities remain unchanged")
            tsent = tl + MIN * R.randint(30, 600)
            sub_jobs.set(jid, "status", "SENT")
            sub_jobs.set(jid, "sent_by", actor)
            sub_jobs.set(jid, "sent_at", tsent)
            trc = clock.at(0.55, 0.68)
            rej = max(1, round(jq * R.uniform(0.005, 0.02))) if allow_rejects and R.random() < 0.4 else 0
            key = f"SUB-RCV-{jid}"
            sub_receipts.add(key, jid, jq - rej, rej, actor, trc)
            sewing_progress.add("sc-" + uuid3_bytes(key), sid, jq - rej, rej,
                                f"Workshop rejection: {jnum}" if rej else None, actor, trc)
            r = sewings.row(sid)
            r[5] += jq - rej
            r[6] += rej
            sub_jobs.set(jid, "accepted_quantity", jq - rej)
            sub_jobs.set(jid, "rejected_quantity", rej)
            sub_jobs.set(jid, "status", "RECEIVED")
            act(trc, actor, "Subcontracting", "RECEIPT_POSTED", jnum, f"Accepted: {jq - rej}; rejected: {rej}; sewing #{sid}")
            tcost = trc + MIN * R.randint(60, 2000)
            ocid = op_costs.add(f"subcontract-cost-{jid}", pid, f"Workshop job {jnum}", cost, "TRY", pick(FIN), tcost)
            sub_cost.add(jid, ocid)
            act(tcost, actor, "Subcontracting", "COST_POSTED", jnum, f"Agreed cost minor units: {cost}")
        for part in post:
            progress(part)
        r = sewings.row(sid)
        if r[5] + r[6] == r[4]:
            r[7] = "COMPLETED"
        elif target == "SEWING_PARTIAL" and R.random() < 0.15 and r[4] - r[5] - r[6] >= 10:
            # fasona gonderilmis ama henuz donmemis is
            pending = r[4] - r[5] - r[6]
            jq = max(1, int(pending * R.uniform(0.4, 1.0)))
            sup = pick(SUPPLIERS["SUB"])
            tj = clock.at(0.5, 0.65)
            jnum = number("SUB-", tj)
            jid = sub_jobs.add(jnum, pid, sup, jq, (tj + dt.timedelta(days=R.randint(5, 15))).date(),
                               int(p["labor"] * jq * R.uniform(0.5, 0.8)), 0, 0, "DRAFT", actor, None, None)
            act(tj, actor, "Subcontracting", "CREATED", jnum, f"Production #{pid}; supplier #{sup}; quantity: {jq}")
            if R.random() < 0.8:
                tl = tj + MIN * R.randint(10, 120)
                sub_links.add(jid, sid, r[5], r[6], actor, tl)
                act(tl, actor, "Subcontracting", "SEWING_LINKED", jnum, f"Sewing #{sid}; historical receipt quantities remain unchanged")
                sub_jobs.set(jid, "status", "SENT")
                sub_jobs.set(jid, "sent_by", actor)
                sub_jobs.set(jid, "sent_at", tl + MIN * R.randint(30, 300))
    processed = sum(sewings.get(s, "completed_qty") + sewings.get(s, "rejected_qty") for s in records)
    if not (all_cut and processed == qty):
        return pid, None, prods.get(pid, "status")
    tq = clock.at(0.68, 0.7)
    prod_status(pid, "QUALITY_CONTROL", actor, tq)
    op_costs.add(f"OPC-{pid}-SEW", pid, OP_DESCS[1][0], int(p["labor"] * qty * OP_DESCS[1][1]), "TRY", pick(FIN),
                 tq + MIN * 20)

    # ---- kalite ----
    wh = WH_FG if R.random() < 0.85 else WH_SHIP
    fs = None
    qc_full = target == "DONE"
    for sid in records:
        good = sewings.get(sid, "completed_qty")
        if good == 0:
            continue
        if not qc_full and R.random() < 0.35:
            continue
        chunks = split_qty(good, 2 if good > 80 and R.random() < 0.4 else 1)
        for ch in chunks:
            ti = clock.at(0.7, 0.8)
            iid = inspections.add(number("QC-", ti), sid, pid, wh, ch, 0, 0, "PENDING", pick(QC), ti)
            remaining = ch if qc_full else R.randint(0, ch - 1)
            dparts = split_qty(remaining, R.randint(1, 2)) if remaining > 0 else []
            for k, dp in enumerate(dparts, 1):
                rej = 0
                if allow_rejects and R.random() < 0.3 and dp >= 10:
                    rej = max(1, round(dp * R.uniform(0.005, 0.025)))
                td = clock.at(0.72, 0.82)
                inspector = pick(QC)
                did = decisions.add(f"QC-DEC-{iid}-{k}", iid, dp - rej, rej, pick(QC_REASONS) if rej else None,
                                    inspector, td)
                r = inspections.row(iid)
                r[6] += dp - rej
                r[7] += rej
                if dp - rej > 0:
                    if fs is None:
                        fs = finished.add(pid, vid, wh, 0, 0)
                    finished.set(fs, "approved_qty", finished.get(fs, "approved_qty") + dp - rej)
                    fg_moves.add(f"QUALITY:{did}", fs, "APPROVAL", dp - rej, dp - rej, inspector, td)
            r = inspections.row(iid)
            if r[6] + r[7] == r[5]:
                r[8] = "COMPLETED"
    if qc_full:
        op_costs.add(f"OPC-{pid}-QC", pid, OP_DESCS[3][0], int(p["labor"] * qty * OP_DESCS[3][1]), "TRY", pick(FIN),
                     clock.frac(0.82))
        op_costs.add(f"OPC-{pid}-PKG", pid, OP_DESCS[2][0], int(p["labor"] * qty * OP_DESCS[2][1]), "TRY", pick(FIN),
                     clock.frac(0.82) + MIN * 40)
    return pid, fs, "QUALITY_CONTROL"


# ---------------------------------------------------------------------------
# Siparisler
# ---------------------------------------------------------------------------
INVOICE_SEQ = defaultdict(int)


def inv_number(prefix, t):
    INVOICE_SEQ[(prefix, t.year)] += 1
    return f"{prefix}{t.year}{INVOICE_SEQ[(prefix, t.year)]:06d}"


def target_status(age):
    if age > 120:
        return weighted([("FULFILLED", 82), ("PARTIALLY_FULFILLED", 8), ("CANCELLED", 7), ("IN_PRODUCTION", 3)])
    if age > 45:
        return weighted([("FULFILLED", 45), ("PARTIALLY_FULFILLED", 25), ("IN_PRODUCTION", 22), ("CANCELLED", 5),
                         ("CONFIRMED", 3)])
    if age > 15:
        return weighted([("IN_PRODUCTION", 50), ("PARTIALLY_FULFILLED", 15), ("CONFIRMED", 18), ("FULFILLED", 8),
                         ("CANCELLED", 4), ("DRAFT", 5)])
    return weighted([("DRAFT", 30), ("CONFIRMED", 40), ("IN_PRODUCTION", 25), ("CANCELLED", 5)])


def pick_lines(ctype):
    nprod = {"CHAIN": R.randint(1, 3), "BOUTIQUE": R.randint(1, 2), "ECOM": R.randint(1, 3), "EXPORT": R.randint(1, 2)}[ctype]
    lines = {}
    for _ in range(nprod):
        p = pick(PRODUCTS)
        by_color = defaultdict(list)
        for vid in p["variants"]:
            by_color[VARIANT[vid]["color"]].append(vid)
        for color in R.sample(list(by_color), min(len(by_color), R.randint(1, 2))):
            vs = by_color[color]
            k = min(len(vs), R.randint(2, 5))
            st = R.randint(0, len(vs) - k)
            for vid in vs[st:st + k]:
                lo, hi = {"CHAIN": (40, 300), "BOUTIQUE": (5, 40), "ECOM": (20, 150), "EXPORT": (100, 500)}[ctype]
                q = R.randint(lo, hi)
                q = max(5, q // 5 * 5) if q > 20 else q
                lines[vid] = q
    items = list(lines.items())[:8]
    return items


def build_orders():
    cust_ids = list(CUSTOMER)
    cust_w = [(c, CUSTOMER[c]["weight"]) for c in cust_ids]
    span_days = (NOW - START).days - 1
    times = sorted(START + dt.timedelta(days=span_days * (R.random() ** 0.85), hours=R.uniform(0, 9))
                   for _ in range(N_ORDERS))
    for t0 in times:
        t0 = work_time(t0)
        run_order(weighted(cust_w), t0)


def run_order(cid, t0):
    cinfo = CUSTOMER[cid]
    age = (NOW - t0).days
    target = target_status(age)
    actor = pick(PM)
    onum = number("SO-", t0)
    oid = orders.add(onum, cid, "DRAFT", actor, t0)
    o = OrderState(oid, onum)
    order_history.add(oid, None, "DRAFT", actor, t0)
    lines = []
    t = t0
    for vid, q in pick_lines(cinfo["type"]):
        t += MIN * R.randint(1, 4)
        lid = order_lines.add(oid, vid, q)
        lines.append((lid, vid, q))
        order_history.add(oid, "DRAFT", "DRAFT", actor, t)
        act(t, actor, "Orders", "LINE_ADDED", onum, f"Line #{lid}; variant #{vid}; quantity {q}")
    due = (t0 + dt.timedelta(days=R.randint(30, 75))).date()
    order_schedule.add(oid, due)
    op_audit.add(oid, None, "DUE_DATE_CHANGED", due.isoformat(), actor, t + MIN)

    def price_lines(tp):
        for lid, vid, q in lines:
            p = VARIANT[vid]["product"]
            unit = int(p["price"] * R.choice([1, 1, 1, 0.97, 1.03]))
            g, dsc, net, vat, tot = pricing(q * unit, cinfo["discount"], cinfo["vat"])
            ol_pricing.add(lid, unit, cinfo["discount"], cinfo["vat"], g, dsc, net, vat, tot, "TRY", pick(FIN), tp)
            PRICING_BY_LINE[lid] = ol_pricing.rows[-1]
            act(tp, FIN[0], "Accounting", "ORDER_LINE_PRICED", onum, f"Line #{lid}; unit minor {unit}; total minor {tot}")
            tp += MIN

    if target == "DRAFT":
        if R.random() < 0.4:
            price_lines(clamp(t + dt.timedelta(hours=R.uniform(1, 20))))
        return
    if target == "CANCELLED" and R.random() < 0.35:
        o.to("CANCELLED", actor, clamp(t + dt.timedelta(hours=R.uniform(2, 72))))
        return
    t_conf = clamp(t + dt.timedelta(hours=R.uniform(1, 60)))
    price_lines(t_conf - MIN * 30)
    o.to("CONFIRMED", actor, t_conf)

    if target in ("CONFIRMED", "CANCELLED"):
        clock = Clock(t_conf, max(MIN * 2, min(dt.timedelta(days=4), NOW - t_conf - MIN * 10)))
        if R.random() < 0.5:
            plist = [run_production(o, clock, lid, vid, q, "PLANNED", False, None)[0] for lid, vid, q in lines]
            if target == "CANCELLED":
                tc = clock.at(0.5, 0.9)
                for pid in plist:
                    prod_status(pid, "CANCELLED", actor, tc)
                    tc += MIN
        if target == "CANCELLED":
            o.to("CANCELLED", actor, clock.at(0.9, 1.0))
        return

    window = NOW - t_conf - dt.timedelta(hours=2)
    desired = dt.timedelta(days=R.uniform(18, 45))
    span = min(desired, window) if target != "IN_PRODUCTION" else min(window, desired * 1.6)
    if span < dt.timedelta(hours=6):
        span = max(window, dt.timedelta(hours=1))
    clock = Clock(t_conf, span)

    # uretim planlari (satir basina 1, %10 iki parca)
    jobs = []
    for lid, vid, q in lines:
        parts = [q] if q < 60 or R.random() > 0.1 else split_qty(q, 2)
        for pq in parts:
            jobs.append((lid, vid, pq))
    short_span = span < dt.timedelta(days=5)
    tiny = window < dt.timedelta(days=1)
    targets = []
    for _ in jobs:
        if target == "FULFILLED":
            targets.append(("DONE", False))
        elif target == "PARTIALLY_FULFILLED":
            targets.append((weighted([("DONE", 80), ("QC_PARTIAL", 10), ("SEWING_PARTIAL", 10)]), R.random() < 0.4))
        else:
            st = weighted([("PLANNED", 8), ("MATERIAL_PREPARATION", 10), ("CUTTING_PARTIAL", 25),
                           ("SEWING_PARTIAL", 25), ("QC_PARTIAL", 20), ("DONE", 12)])
            if short_span and STAGES.index(st) > 2:
                st = "CUTTING_PARTIAL"
            if tiny and STAGES.index(st) > 1:
                st = "MATERIAL_PREPARATION"
            targets.append((st, R.random() < 0.4))
    if target == "PARTIALLY_FULFILLED" and all(tg[0] != "DONE" for tg in targets):
        targets[0] = ("DONE", targets[0][1])
    if all(tg[0] == "PLANNED" for tg in targets):
        targets[0] = ("MATERIAL_PREPARATION", targets[0][1])

    # kesim planlari ve MRP satinalma
    cut_plans = []
    req = defaultdict(int)
    for (lid, vid, q), (st, _) in zip(jobs, targets):
        if STAGES.index(st) < 2:
            cut_plans.append(None)
            continue
        snapshot = BOM[VARIANT[vid]["bom"]]
        nb = 1 if q < 120 else weighted([(1, 25), (2, 55), (3, 20)])
        sizes_ = split_qty(q, nb)
        batches = [(n, plan_allocations(snapshot, n)) for n in sizes_]
        done = len(batches) if STAGES.index(st) >= 3 else R.randint(0, len(batches) - 1)
        alloc_open = R.random() < 0.6
        cp = dict(batches=batches, done=done, alloc_open=alloc_open)
        if R.random() < 0.03:
            n0 = batches[0][0]
            cp["cancel_first"] = (n0, plan_allocations(snapshot, n0))
        cut_plans.append(cp)
        for bi, (n, plan) in enumerate(batches):
            if bi < done or (bi == done and alloc_open):
                for mid, (U, W, G, A) in plan.items():
                    req[mid] += A
        if cp.get("cancel_first"):
            for mid, v in cp["cancel_first"][1].items():
                req[mid] += v[3]
    if req:
        ensure_stock(req, clock.frac(0.05), clock.frac(0.19), oid)

    stocks = []    # (fs, line_id, qty)
    statuses = []
    for (lid, vid, q), (st, rej), cp in zip(jobs, targets, cut_plans):
        pid, fs, pst = run_production(o, clock, lid, vid, q, st, rej, cp)
        statuses.append(pst)
        if fs:
            stocks.append((fs, lid))

    # ---- sevkiyat ----
    if target in ("FULFILLED", "PARTIALLY_FULFILLED") and stocks:
        line_qty = {lid: q for lid, vid, q in lines}
        avail = {fs: finished.get(fs, "approved_qty") for fs, _ in stocks}
        nship = R.randint(1, 3)
        plan = [defaultdict(int) for _ in range(nship)]
        for fs, _ in stocks:
            total = avail[fs]
            if target == "PARTIALLY_FULFILLED":
                total = int(total * R.uniform(0.3, 0.9)) if R.random() < 0.7 else total
            for i, part in enumerate(split_qty(total, nship) if total >= nship else [total]):
                if part > 0:
                    plan[i][fs] += part
        plan = [p for p in plan if p]
        shipped_all = sum(sum(p.values()) for p in plan)
        if target == "PARTIALLY_FULFILLED" and shipped_all >= sum(line_qty.values()):
            # mutlaka kismi kalsin
            last = plan[-1]
            k = next(iter(last))
            last[k] -= max(1, last[k] // 3)
            if last[k] <= 0:
                del last[k]
            plan = [p for p in plan if p]
        if not plan:
            plan = [{stocks[0][0]: 1}]
        if R.random() < 0.05:
            tcx = clock.at(0.82, 0.85)
            sx = shipments.add(number("SHP-", tcx), oid, "DRAFT", None, pick(SHIP), tcx, None)
            fs0 = stocks[0][0]
            ship_items.add(sx, fs0, max(1, avail[fs0] // 2))
            act(tcx, pick(SHIP), "Shipments", "ITEM_ADDED", shipments.get(sx, "shipment_number"), f"Item; approved stock #{fs0}")
            shipments.set(sx, "status", "CANCELLED")
            act(tcx + MIN * 30, pick(SHIP), "Shipments", "CANCELLED", shipments.get(sx, "shipment_number"), f"Shipment #{sx}")
        first_post = None
        for p in plan:
            tsd = clock.at(0.82, 0.95)
            sh_actor = pick(SHIP)
            sid = shipments.add(number("SHP-", tsd), oid, "DRAFT", None, sh_actor, tsd, None)
            snum = shipments.get(sid, "shipment_number")
            item_ids = []
            for fs, q in p.items():
                iid = ship_items.add(sid, fs, q)
                item_ids.append(iid)
                act(tsd, sh_actor, "Shipments", "ITEM_ADDED", snum, f"Item #{iid}; approved stock #{fs}; quantity {q}")
            planned = (tsd + dt.timedelta(days=R.randint(0, 2))).date()
            tp = clock.at(0.9, 1.0)
            for fs, q in p.items():
                finished.set(fs, "shipped_qty", finished.get(fs, "shipped_qty") + q)
                fg_moves.add(f"SHIPMENT:{sid}:{fs}", fs, "SHIPMENT", q, -q, sh_actor, tp)
            shipments.set(sid, "status", "POSTED")
            shipments.set(sid, "operation_key", f"SHP-POST-{sid}")
            shipments.set(sid, "posted_at", tp)
            delivered = tp + dt.timedelta(days=R.uniform(1, 4), hours=R.uniform(0, 6))
            delivered = delivered if delivered < NOW else None
            ship_delivery.add(sid, cinfo["receiver"], cinfo["address"], planned, delivered)
            op_audit.add(oid, sid, "DELIVERY_DETAILS_CHANGED", str(sid), sh_actor, tsd + MIN * 5)
            if delivered:
                op_audit.add(oid, sid, "DELIVERED", str(sid), sh_actor, delivered)
            shipped = defaultdict(int)
            for fs, lid in stocks:
                shipped[lid] += finished.get(fs, "shipped_qty")
            full = all(shipped[lid] == q for lid, q in line_qty.items())
            o.to("FULFILLED" if full else "PARTIALLY_FULFILLED", sh_actor, tp)
            first_post = first_post or tp
            SHIPPED_ITEMS.extend((iid_, delivered or tp, cinfo, oid) for iid_ in item_ids)
        # fatura
        if first_post and (target == "FULFILLED" or R.random() < 0.6):
            ti = clock.at(0.95, 1.0) if R.random() < 0.8 else first_post + MIN * 30
            issue_sales_invoice(o, cid, ti, lines)
    elif target == "IN_PRODUCTION":
        if R.random() < 0.08:
            issue_sales_invoice(o, cid, clock.at(0.3, 1.0), lines, note="Avans faturası")
        if stocks and R.random() < 0.25:
            tsd = clock.at(0.9, 1.0)
            sid = shipments.add(number("SHP-", tsd), oid, "DRAFT", None, pick(SHIP), tsd, None)
            for fs, _ in stocks[:3]:
                q = finished.get(fs, "approved_qty")
                if q > 0:
                    ship_items.add(sid, fs, q)
            ship_delivery.add(sid, cinfo["receiver"], cinfo["address"],
                              (tsd + dt.timedelta(days=R.randint(1, 5))).date(), None)
    assert o.status == target or (target == "IN_PRODUCTION" and o.status == "IN_PRODUCTION"), (o.status, target)


SHIPPED_ITEMS = []
SALES_INVOICES = []   # (inv_id, cid, total, t)


def issue_sales_invoice(o, cid, t, lines, note=""):
    actor = pick(FIN)
    agg = [0, 0, 0, 0, 0]
    for lid, _, _ in lines:
        r = PRICING_BY_LINE[lid]
        for i, c in enumerate((4, 5, 6, 7, 8)):
            agg[i] += r[c]
    num = inv_number("SF", t)
    key = f"sales-invoice-{o.id}"
    iid = invoices.add(num, "SALES", "CUSTOMER", cid, o.id, None, *agg, "TRY", note, key, actor, t)
    ledger.add(key, "CUSTOMER", cid, "SALES_INVOICE", iid, num, agg[4], 0, "TRY",
               f"Sales invoice for order {o.number}", actor, t)
    act(t, actor, "Accounting", "SALES_INVOICE_ISSUED", num,
        f"Customer #{cid}; Order {o.number}; Total minor TRY {agg[4]}")
    op_audit.add(o.id, None, "SALES_INVOICE_ISSUED", f"{num} (Total minor TRY {agg[4]})", actor, t)
    SALES_INVOICES.append((iid, cid, agg[4], t, num))


PRICING_BY_LINE = {}


# ---------------------------------------------------------------------------
# Faturalar (satinalma), tahsilat/odeme, iadeler, transferler
# ---------------------------------------------------------------------------
def purchase_invoices_and_payments():
    pricing_by_line = {r[0]: r for r in pl_pricing.rows}
    lines_by_po = defaultdict(list)
    for r in po_lines.rows:
        lines_by_po[r[1]].append(r[0])
    first_receipt = {}
    for r in receipts.rows:
        first_receipt.setdefault(r[2], r[5])
    pay_seq = 0
    for po in pos.rows:
        pid, num, sup, status = po[0], po[1], po[2], po[3]
        if status not in ("RECEIVED", "PARTIALLY_RECEIVED", "ORDERED"):
            continue
        if status == "ORDERED" and R.random() < 0.8:
            continue
        t = first_receipt.get(pid, po[5] + dt.timedelta(days=1)) + dt.timedelta(hours=R.uniform(2, 72))
        if t >= NOW or R.random() < 0.05:
            continue
        agg = [0, 0, 0, 0, 0]
        for lid in lines_by_po[pid]:
            r = pricing_by_line[lid]
            for i, c in enumerate((4, 5, 6, 7, 8)):
                agg[i] += r[c]
        if agg[4] <= 0:
            continue
        actor = pick(FIN)
        inum = inv_number("AF", t)
        key = f"purchase-invoice-{pid}"
        iid = invoices.add(inum, "PURCHASE", "SUPPLIER", sup, None, pid, *agg, "TRY",
                           f"Tedarikçi fatura no: {R.randint(100000, 999999)}", key, actor, t)
        ledger.add(key, "SUPPLIER", sup, "PURCHASE_INVOICE", iid, inum, 0, agg[4], "TRY",
                   f"Purchase invoice for PO {num}", actor, t)
        act(t, actor, "Accounting", "PURCHASE_INVOICE_ISSUED", inum, f"Supplier #{sup}; PO {num}; Total minor TRY {agg[4]}")
        # odeme (vade 30-90 gun)
        tp = t + dt.timedelta(days=R.randint(30, 90))
        if tp < NOW and R.random() < 0.9:
            parts = [agg[4]] if R.random() < 0.75 else [agg[4] // 2, agg[4] - agg[4] // 2]
            for part in parts:
                if tp >= NOW:
                    break
                pay_seq += 1
                ref = f"ODM-{tp.year}-{pay_seq:05d}"
                ledger.add(f"payment-{pay_seq}", "SUPPLIER", sup, "PAYMENT", None, ref, part, 0, "TRY",
                           f"Havale ile ödeme - {inum}", actor, tp)
                act(tp, actor, "Accounting", "SUPPLIER_PAYMENT", ref, f"Supplier #{sup}; amount minor TRY {part}")
                tp += dt.timedelta(days=R.randint(10, 30))


def collections_():
    seq = 0
    for iid, cid, total, t, num in SALES_INVOICES:
        tc = t + dt.timedelta(days=R.randint(15, 75))
        if tc >= NOW:
            continue
        mode = weighted([("FULL", 70), ("PARTIAL", 20), ("NONE", 10)])
        if mode == "NONE":
            continue
        amount = total if mode == "FULL" else int(total * R.uniform(0.3, 0.8))
        parts = [amount] if R.random() < 0.6 or amount < 1000 else [amount // 2, amount - amount // 2]
        for part in parts:
            if tc >= NOW or part <= 0:
                break
            seq += 1
            ref = f"TAH-{tc.year}-{seq:05d}"
            actor = pick(FIN)
            ledger.add(f"collection-{seq}", "CUSTOMER", cid, "COLLECTION", None, ref, 0, part, "TRY",
                       f"{pick(['Havale', 'EFT', 'Çek', 'Kredi kartı'])} ile tahsilat - {num}", actor, tc)
            act(tc, actor, "Accounting", "CUSTOMER_COLLECTION", ref, f"Customer #{cid}; amount minor TRY {part}")
            tc += dt.timedelta(days=R.randint(10, 30))


RETURN_REASONS = ["Beden uyumsuzluğu", "Dikiş hatası", "Renk farkı", "Leke", "Yanlış ürün gönderimi",
                  "Kumaş boncuklanması", "Fermuar arızası", "Baskı soyulması", "Ölçü tablosuna uygun değil"]


def build_returns():
    rseq = 0
    for iid, t_deliv, cinfo, oid in SHIPPED_ITEMS:
        if R.random() > 0.03:
            continue
        q_item = ship_items.get(iid, "quantity")
        q = max(1, int(q_item * R.uniform(0.01, 0.06)))
        t = t_deliv + dt.timedelta(days=R.uniform(2, 20))
        if t >= NOW - dt.timedelta(hours=2):
            continue
        actor = pick(SHIP)
        rnum = number("RET-", t)
        rseq += 1
        reason = pick(RETURN_REASONS)
        rid = returns_.add(rnum, iid, q, reason, "RECEIVED", "")
        return_events.add(rid, "RETURN_RECEIVED", f"Quantity: {q}", actor, t)
        act(t, actor, "Returns", "RECEIVED", rnum, f"Quantity: {q}; {reason}")
        target = weighted([("RECEIVED", 20), ("REWORK", 20), ("RESOLVED", 45), ("SCRAPPED", 15)])
        if target == "RECEIVED":
            continue
        t = clamp(t + dt.timedelta(days=R.uniform(1, 5)))
        if target == "SCRAPPED" and R.random() < 0.5:
            notes = "Ürün onarılamaz durumda, imha edildi"
            returns_.set(rid, "status", "SCRAPPED")
            returns_.set(rid, "resolution_notes", notes)
            return_events.add(rid, "RETURN_SCRAPPED", "Corrective action recorded", actor, t)
            act(t, actor, "Returns", "SCRAPPED", rnum, notes)
            continue
        notes = pick(["Dikişler yeniden yapılacak", "Leke çıkarma ve yeniden ütü", "Etiket değişimi",
                      "Fermuar değişimi", "Yeniden kalite kontrol"])
        returns_.set(rid, "status", "REWORK")
        returns_.set(rid, "resolution_notes", notes)
        return_events.add(rid, "RETURN_REWORK", "Corrective action recorded", actor, t)
        act(t, actor, "Returns", "REWORK", rnum, notes)
        if target == "REWORK":
            continue
        t = clamp(t + dt.timedelta(days=R.uniform(1, 6)))
        final = "SCRAPPED" if target == "SCRAPPED" else "RESOLVED"
        notes = "Onarım tamamlandı" if final == "RESOLVED" else "Onarım başarısız, hurdaya ayrıldı"
        returns_.set(rid, "status", final)
        returns_.set(rid, "resolution_notes", notes)
        return_events.add(rid, f"RETURN_{final}", "Corrective action recorded", actor, t)
        act(t, actor, "Returns", final, rnum, notes)
        if final != "RESOLVED" or R.random() > 0.7:
            continue
        acc = q if R.random() < 0.7 else R.randint(0, q)
        t = clamp(t + dt.timedelta(days=R.uniform(0.5, 3)))
        rel = releases.add(rid, WH_RET, acc, q - acc, "İade kalite kontrolü tamamlandı", pick(QC), t)
        return_events.add(rid, "RETURN_QC_RELEASED", f"Accepted: {acc}; rejected: {q - acc}", actor, t)
        if acc > 0 and R.random() < 0.6:
            t = clamp(t + dt.timedelta(days=R.uniform(0.5, 4)))
            dnum = f"RPL-{t.year}-{rseq:05d}"
            dq = R.randint(1, acc)
            delivered = t + dt.timedelta(days=R.uniform(1, 4))
            delivered = delivered if delivered < NOW and R.random() < 0.8 else None
            replacements.add(dnum, rel, dq, cinfo["receiver"], cinfo["address"], actor, t,
                             actor if delivered else None, delivered)
            return_events.add(rid, "REPLACEMENT_DISPATCHED", f"Dispatch: {dnum}; quantity: {dq}", actor, t)
            if delivered:
                return_events.add(rid, "REPLACEMENT_DELIVERED", f"Dispatch: {dnum}", actor, delivered)


def build_transfers():
    candidates = [l for l in range(1, len(stock_lots.rows) + 1)
                  if stock_lots.get(l, "warehouse_id") in (WH_FABRIC, WH_ACC) and lot_avail(l) > 0]
    R.shuffle(candidates)
    for lid in candidates[:220]:
        av = lot_avail(lid)
        mid = stock_lots.get(lid, "material_id")
        if MINFO[mid]["unit"] == "PIECE":
            q = (av // 1000) * R.randint(2, 6) // 10 * 1000
        else:
            q = int(av * R.uniform(0.2, 0.6))
        if q <= 0:
            continue
        t = rand_between(max(LOT_READY[lid], NOW - dt.timedelta(days=120)), NOW - dt.timedelta(hours=3))
        actor = pick(INV)
        dest = WH_CUT if MINFO[mid]["kind"] in ("FAB", "YARN") or R.random() < 0.5 else WH_SUB
        tnum = number("TRF-", t)
        tid = transfers.add(tnum, lid, dest, q, "DRAFT", None, actor, None, None, None, None)
        act(t, actor, "Warehouse Transfers", "CREATED", tnum,
            f"Source lot #{lid}; destination warehouse #{dest}; quantity {q}")
        status = weighted([("RECEIVED", 75), ("IN_TRANSIT", 15), ("DRAFT", 10)])
        if status == "DRAFT":
            continue
        td = t + dt.timedelta(hours=R.uniform(0.5, 30))
        if td >= NOW:
            continue
        mv(f"transfer-dispatch-{tid}", lid, "CONSUMPTION", q, -q, 0, None, actor, td)
        transfers.set(tid, "status", "IN_TRANSIT")
        transfers.set(tid, "dispatched_by", actor)
        transfers.set(tid, "dispatched_at", td)
        if status == "IN_TRANSIT":
            continue
        tr = td + dt.timedelta(hours=R.uniform(0.5, 20))
        if tr >= NOW:
            continue
        r = stock_lots.row(lid)
        dl = find_or_create_lot(mid, dest, r[3], r[4], tr)
        mv(f"transfer-receipt-{tid}", dl, "RECEIPT", q, q, 0, None, actor, tr)
        transfers.set(tid, "status", "RECEIVED")
        transfers.set(tid, "destination_lot_id", dl)
        transfers.set(tid, "received_by", pick(INV))
        transfers.set(tid, "received_at", tr)


# ---------------------------------------------------------------------------
# Cikti
# ---------------------------------------------------------------------------
def esc(v):
    if v is None:
        return r"\N"
    if v is True:
        return "t"
    if v is False:
        return "f"
    if isinstance(v, dt.datetime):
        return v.strftime("%Y-%m-%d %H:%M:%S.%f")[:-3] + "+03"
    if isinstance(v, dt.date):
        return v.isoformat()
    return str(v).replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")


# Yukleme sirasi (FK bagimliliklari)
ORDER = ["users", "user_roles", "security_audit", "customers", "suppliers", "warehouses", "product_collections",
         "products", "garment_models", "product_variants", "materials", "bom_versions", "bom_components",
         "customer_orders", "order_lines", "order_history", "order_schedule", "order_line_pricing",
         "purchase_orders", "purchase_order_lines", "purchase_line_pricing", "mrp_purchase_orders",
         "stock_lots", "goods_receipts", "goods_receipt_lines", "stock_reservations", "stock_movements",
         "production_orders", "production_materials", "production_history", "cutting_records",
         "cutting_allocations", "cutting_consumptions", "sewing_records", "sewing_progress",
         "quality_inspections", "quality_decisions", "finished_stock", "finished_goods_movements",
         "shipments", "shipment_items", "shipment_delivery", "operational_audit",
         "cost_estimates", "cost_estimate_materials", "material_cost_postings", "material_cost_lines",
         "operation_costs", "subcontract_jobs", "subcontract_sewing_links", "subcontract_receipts",
         "subcontract_cost_postings", "warehouse_transfers", "customer_returns", "return_events",
         "return_releases", "replacement_dispatches", "commercial_invoices", "account_ledger_entries",
         "activity_events", "supplier_capacities"]

# Nihai durum verisi yuklenirken "insert anindaki durumu" kontrol eden tetikleyiciler
# (or. rezervasyon hala ACTIVE olmali) gecici olarak kapatilir; tutarlilik 03_verify.sql ile dogrulanir.
STATE_TRIGGERS = [("cutting_allocations", "trg_cutting_allocation_relationships")]


def write():
    by_name = {t.name: t for t in TABLES}
    assert set(by_name) == set(ORDER), set(by_name) ^ set(ORDER)
    with OUT.open("w", encoding="utf-8", newline="\n") as f:
        f.write("-- REGULON ERP demo verisi (generate_seed.py tarafindan uretildi, elle duzenlemeyin)\n")
        f.write(f"-- Seed: {SEED}  Uretim zamani referansi: {NOW.isoformat()}\n")
        f.write("SET client_encoding = 'UTF8';\nSET timezone = 'Europe/Istanbul';\nBEGIN;\n")
        for tbl, trg in STATE_TRIGGERS:
            f.write(f"ALTER TABLE {tbl} DISABLE TRIGGER {trg};\n")
        for name in ORDER:
            t = by_name[name]
            rows = t.finalize() if isinstance(t, TimeTable) else t.rows
            if not rows:
                continue
            f.write(f"\nCOPY {name} ({', '.join(t.cols)}) FROM stdin;\n")
            for r in rows:
                f.write("\t".join(esc(v) for v in r))
                f.write("\n")
            f.write("\\.\n")
        for tbl, trg in STATE_TRIGGERS:
            f.write(f"ALTER TABLE {tbl} ENABLE TRIGGER {trg};\n")
        f.write("\n-- Kimlik (identity) sayaclarini ileri al\nDO $$\nBEGIN\n")
        for name in ORDER:
            t = by_name[name]
            if isinstance(t, TimeTable) or t.has_id:
                f.write(f"  PERFORM setval(pg_get_serial_sequence('{name}', 'id'), COALESCE((SELECT max(id) FROM {name}), 1));\n")
        f.write("END $$;\n")
        f.write("\nINSERT INTO application_metadata(key, value) VALUES\n"
                f"  ('demo_dataset', 'regulon-demo seed {SEED}'),\n"
                f"  ('demo_reference_time', '{NOW.isoformat()}'),\n"
                "  ('source_schema', 'SQLite migrations V001-V012');\n")
        f.write("COMMIT;\n")
        for name in ORDER:
            f.write(f"ANALYZE {name};\n")
    return {n: len(by_name[n].rows) for n in ORDER}


def main():
    build_users()
    for code, name in WAREHOUSES:
        warehouses.add(code, name)
        act(START - dt.timedelta(days=4), INV[0], "Warehouses", "CREATED", code, name)
    build_parties()
    build_catalog()
    replenishment_purchases()
    build_orders()
    collections_()
    purchase_invoices_and_payments()
    build_returns()
    build_transfers()
    counts = write()
    width = max(len(k) for k in counts)
    for k, v in counts.items():
        print(f"{k:<{width}}  {v:>9,}")
    print(f"\nToplam satir: {sum(counts.values()):,}  ->  {OUT}")


if __name__ == "__main__":
    main()
