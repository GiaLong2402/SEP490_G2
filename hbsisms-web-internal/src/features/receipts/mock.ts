import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { appendLedger, audit, userName, variantLabel } from '@/shared/mock/services';

type ReceiptRow = (typeof db.receipts)[number];
type ReceiptStatus = 'pending' | 'completed' | 'cancelled';
interface MockLine {
  id: number; rawMaterialId: number; qtyExpected: number; qtyReceived: number | null; lotCode: string | null;
  mfgDate: string | null; expDate: string | null; unitPrice: number | null;
}
interface MockRawLot {
  id: number; rawMaterialId: number; lotCode: string; mfgDate: string | null; expDate: string | null; unitPrice: number | null;
  qtyReceived: number; qtyRemaining: number; receiptId: number | null; receiptCode: string | null; receivedAt: string; note: string | null;
}
/** Trạng thái + dòng của phiếu NVL (Inter 1 dòng 46–47). Phiếu seed cũ không có → coi là đã hoàn thành. */
const extras = new Map<number, { status: ReceiptStatus; expectedDate: string | null; completedAt: string | null; completedBy: number | null; lines: MockLine[] }>();
const rawLots: MockRawLot[] = [];
let lineSeq = 1;

/** Tồn NVL có sẵn trong dữ liệu mẫu → 1 lô "tồn đầu kỳ" (giống BE lúc khởi động). */
function ensureOpeningLots() {
  db.rawMaterials.forEach((m) => {
    const inLots = rawLots.filter((l) => l.rawMaterialId === m.id).reduce((sum, l) => sum + l.qtyRemaining, 0);
    const gap = m.qtyOnHand - inLots;
    if (gap > 0) {
      rawLots.push({ id: rawLots.length + 1, rawMaterialId: m.id, lotCode: 'TON-DAU', mfgDate: null, expDate: null, unitPrice: null, qtyReceived: gap, qtyRemaining: gap, receiptId: null, receiptCode: null, receivedAt: new Date().toISOString(), note: 'Tồn đầu kỳ (có trước khi quản lý theo lô)' });
    }
  });
}

const lineView = (line: MockLine) => {
  const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
  return {
    ...line,
    rawMaterialCode: material?.code ?? '-',
    rawMaterialName: material?.name ?? '-',
    unit: material?.unit ?? '',
    amount: line.qtyReceived !== null && line.unitPrice !== null ? line.qtyReceived * line.unitPrice : null,
  };
};

/** Mock: nhà cung cấp / lệnh sản xuất gắn với phiếu nguyên liệu (bảng chung chưa có cột này). */
const links = new Map<number, { supplierId: number; forProductionOrderId: number | null }>();

/** Mock: theo dõi giao hàng của phiếu nguyên liệu (ngày hẹn ban đầu, ngày hàng về, dời hẹn, kết quả đã chốt). */
type MockDeliveryStatus = 'waiting' | 'overdue' | 'early' | 'on_time' | 'late' | 'not_delivered';
const deliveries = new Map<number, { original: string | null; deliveredOn: string | null; count: number; note: string | null; status: MockDeliveryStatus | null; days: number | null }>();
const vnToday = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
const dayDiff = (from: string, to: string) => Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000);

function deliveryOf(r: ReceiptRow, status: ReceiptStatus, expectedDate: string | null, lines: MockLine[]) {
  if (r.receiptType !== 'raw') return null;
  const d = deliveries.get(r.id);
  let result = d?.status ?? null;
  let days = d?.days ?? null;
  if (!result && status === 'pending' && expectedDate) {
    const diff = dayDiff(vnToday(), expectedDate);
    result = diff < 0 ? 'overdue' : 'waiting';
    days = Math.abs(diff);
  }
  return {
    status: result,
    days,
    dueDate: d?.original ?? expectedDate,
    deliveredOn: d?.deliveredOn ?? null,
    rescheduleCount: d?.count ?? 0,
    rescheduleNote: d?.note ?? null,
    shortDelivered: status === 'completed' && lines.some((l) => l.qtyReceived !== null && l.qtyReceived < l.qtyExpected),
  };
}

const toItem = (r: ReceiptRow) => {
  const extra = extras.get(r.id);
  const link = links.get(r.id);
  const supplier = link ? db.suppliers.find((s) => s.id === link.supplierId) : undefined;
  const lines = (extra?.lines ?? []).map(lineView);
  const amounts = lines.map((l) => l.amount).filter((a): a is number => a !== null);
  return {
    ...r,
    receiverName: userName(r.receivedBy),
    supplierName: supplier?.name ?? (r.source?.trim() || '-'),
    supplierId: supplier?.id ?? null,
    supplierCode: supplier?.code ?? null,
    forProductionOrderId: link?.forProductionOrderId ?? null,
    forProductionOrderCode: null as string | null,
    status: extra?.status ?? ('completed' as ReceiptStatus),
    expectedDate: extra?.expectedDate ?? null,
    completedAt: extra?.completedAt ?? null,
    completerName: extra?.completedBy ? userName(extra.completedBy) : null,
    totalAmount: amounts.length ? amounts.reduce((a, b) => a + b, 0) : null,
    lines,
    delivery: deliveryOf(r, extra?.status ?? 'completed', extra?.expectedDate ?? null, extra?.lines ?? []),
  };
};

/** Ưu tiên unitId; chuỗi unit cũ chỉ dùng khi không có unitId. Trả về code + đơn vị đã chuẩn hóa. */
function checkRawMaterial(body: any, id: number | null) {
  const code = String(body.code ?? '').trim();
  if (!code || !String(body.name ?? '').trim()) fail(400, 'Vui lòng nhập mã, tên và đơn vị');
  if (db.rawMaterials.some((m) => m.code === code && m.id !== id)) fail(409, `Mã ${code} đã tồn tại`);
  if (body.reorderLevel !== null && body.reorderLevel !== undefined && Number(body.reorderLevel) < 0) fail(400, 'Mức đặt lại không được âm');
  let unitId: number | null = null;
  let unit: string;
  if (body.unitId !== null && body.unitId !== undefined) {
    const ref = db.units.find((u) => u.id === Number(body.unitId));
    if (!ref) fail(404, 'Không tìm thấy đơn vị tính');
    const current = id === null ? undefined : db.rawMaterials.find((m) => m.id === id);
    if (!ref.isActive && ref.id !== current?.unitId) fail(400, 'Đơn vị tính đã ngừng sử dụng');
    unitId = ref.id;
    unit = ref.code;
  } else {
    const legacy = String(body.unit ?? '').trim();
    if (!legacy) fail(400, 'Vui lòng nhập mã, tên và đơn vị');
    const matched = db.units.find((u) => u.code.toLowerCase() === legacy.toLowerCase());
    unitId = matched?.id ?? null;
    unit = matched?.code ?? legacy;
  }
  return { code, unit, unitId };
}

mock('GET', '/raw-materials', ({ query }) => {
  const q = String(query.q ?? '').trim().toLowerCase();
  return db.rawMaterials.filter((m) => {
    if (q && !m.code.toLowerCase().includes(q) && !m.name.toLowerCase().includes(q)) return false;
    if (query.activeOnly === 'true' && !m.isActive) return false;
    if (query.activeOnly === 'false' && m.isActive) return false;
    if (query.lowStock === 'true' && !(m.reorderLevel !== null && m.qtyOnHand < m.reorderLevel)) return false;
    return true;
  });
});

mock('GET', '/raw-materials/:id', ({ params }) => {
  const row = db.rawMaterials.find((m) => m.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy nguyên liệu');
  return row;
});

mock('POST', '/raw-materials', ({ body, userId }) => {
  const row = { ...body, ...checkRawMaterial(body, null), id: nextId(db.rawMaterials), qtyOnHand: 0 };
  db.rawMaterials.push(row);
  audit(userId, 'create', 'raw_material', row.id);
  return row;
});

// Không nhận qtyOnHand: tồn chỉ thay đổi qua phiếu nhập.
mock('PUT', '/raw-materials/:id', ({ params, body, userId }) => {
  const row = db.rawMaterials.find((m) => m.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy nguyên liệu');
  const { qtyOnHand: _ignored, ...rest } = body;
  Object.assign(row, rest, checkRawMaterial(body, row.id));
  audit(userId, 'update', 'raw_material', row.id);
  return row;
});

mock('GET', '/raw-materials/:id/lots', ({ params, query }) => {
  const material = db.rawMaterials.find((m) => m.id === Number(params.id));
  if (!material) fail(404, 'Không tìm thấy nguyên liệu');
  ensureOpeningLots();
  return rawLots
    .filter((l) => l.rawMaterialId === material.id && (query.availableOnly !== 'true' || l.qtyRemaining > 0))
    .sort((a, b) => (a.expDate === null ? 1 : 0) - (b.expDate === null ? 1 : 0) || (a.expDate ?? '').localeCompare(b.expDate ?? '') || a.receivedAt.localeCompare(b.receivedAt));
});

/** WAC NVL mock: bình quân đơn giản theo tồn lô còn lại. */
mock('GET', '/raw-materials/:id/avg-unit-cost', ({ params }) => {
  const id = Number(params.id);
  const material = db.rawMaterials.find((m) => m.id === id);
  if (!material) fail(404, 'Không tìm thấy nguyên liệu');
  ensureOpeningLots();
  const lots = rawLots.filter((l) => l.rawMaterialId === id && l.qtyRemaining > 0);
  let qty = 0;
  let value = 0;
  for (const l of lots) {
    qty += l.qtyRemaining;
    value += l.qtyRemaining * (l.unitPrice ?? 0);
  }
  if (!(qty > 0)) return { rawMaterialId: id, avgUnitCost: null, source: 'NONE' };
  return { rawMaterialId: id, avgUnitCost: Math.round(value / qty), source: 'WAC' };
});

interface MockPurchasePrice {
  id: number;
  rawMaterialId: number;
  unitPrice: number;
  effectiveFrom: string;
  effectiveTo: string | null;
  note: string | null;
  createdByUserId: number | null;
  createdAt: string;
}
const purchasePrices: MockPurchasePrice[] = [];
let purchasePriceSeq = 1;

mock('GET', '/raw-materials/:id/purchase-price-history', ({ params }) => {
  const id = Number(params.id);
  const material = db.rawMaterials.find((m) => m.id === id);
  if (!material) fail(404, 'Không tìm thấy nguyên liệu');
  return purchasePrices
    .filter((p) => p.rawMaterialId === id)
    .sort((a, b) => (a.effectiveFrom < b.effectiveFrom ? 1 : a.effectiveFrom > b.effectiveFrom ? -1 : b.id - a.id))
    .map((p) => ({
      id: p.id,
      rawMaterialId: p.rawMaterialId,
      rawMaterialCode: material.code,
      rawMaterialName: material.name,
      unitPrice: p.unitPrice,
      effectiveFrom: p.effectiveFrom,
      effectiveTo: p.effectiveTo,
      current: p.effectiveTo == null,
      note: p.note,
      createdByUserId: p.createdByUserId,
      createdByName: p.createdByUserId ? userName(p.createdByUserId) : null,
      createdAt: p.createdAt,
    }));
});

mock('GET', '/raw-materials/:id/purchase-price', ({ params, query }) => {
  const id = Number(params.id);
  const material = db.rawMaterials.find((m) => m.id === id);
  if (!material) fail(404, 'Không tìm thấy nguyên liệu');
  const asOf = String(query.date || new Date().toISOString().slice(0, 10));
  const hit = purchasePrices
    .filter(
      (p) =>
        p.rawMaterialId === id
        && p.effectiveFrom <= asOf
        && (p.effectiveTo == null || p.effectiveTo >= asOf),
    )
    .sort((a, b) => (a.effectiveFrom < b.effectiveFrom ? 1 : -1))[0];
  if (!hit) return { rawMaterialId: id, asOf, unitPrice: null, historyId: null, found: false };
  return { rawMaterialId: id, asOf, unitPrice: hit.unitPrice, historyId: hit.id, found: true };
});

mock('POST', '/raw-materials/:id/purchase-price', ({ params, body, userId }) => {
  const id = Number(params.id);
  const material = db.rawMaterials.find((m) => m.id === id);
  if (!material) fail(404, 'Không tìm thấy nguyên liệu');
  const unitPrice = Number(body.unitPrice);
  const effectiveFrom = String(body.effectiveFrom || '');
  if (!(unitPrice > 0) || !effectiveFrom) fail(400, 'Đơn giá và ngày hiệu lực bắt buộc');
  const open = purchasePrices.find((p) => p.rawMaterialId === id && p.effectiveTo == null);
  if (open) {
    if (effectiveFrom < open.effectiveFrom) fail(400, 'Ngày hiệu lực không trước phiên bản đang mở');
    const prev = new Date(effectiveFrom);
    prev.setDate(prev.getDate() - 1);
    open.effectiveTo = effectiveFrom <= open.effectiveFrom ? effectiveFrom : prev.toISOString().slice(0, 10);
  }
  const row: MockPurchasePrice = {
    id: purchasePriceSeq++,
    rawMaterialId: id,
    unitPrice,
    effectiveFrom,
    effectiveTo: null,
    note: body.note ? String(body.note) : null,
    createdByUserId: userId ?? null,
    createdAt: new Date().toISOString(),
  };
  purchasePrices.unshift(row);
  const qty = material.qtyOnHand;
  const previousAvg = qty > 0 ? unitPrice : null;
  return {
    price: {
      id: row.id,
      rawMaterialId: id,
      rawMaterialCode: material.code,
      rawMaterialName: material.name,
      unitPrice: row.unitPrice,
      effectiveFrom: row.effectiveFrom,
      effectiveTo: null,
      current: true,
      note: row.note,
      createdByUserId: row.createdByUserId,
      createdByName: row.createdByUserId ? userName(row.createdByUserId) : null,
      createdAt: row.createdAt,
    },
    revalued: qty > 0,
    qtyOnHand: qty,
    previousAvgUnitCost: previousAvg,
    newAvgUnitCost: qty > 0 ? unitPrice : null,
    valueDelta: 0,
  };
});

mock('GET', '/goods-receipts', ({ query }) => {
  const rows = db.receipts
    .filter((r) => !query.receiptType || r.receiptType === query.receiptType)
    .map(toItem)
    .filter((r) => matches(query.q, r.code, r.source, r.supplierName, r.supplierCode))
    .filter((r) => !query.supplierId || r.supplierId === Number(query.supplierId))
    .filter((r) => !query.status || r.status === query.status)
    .filter((r) => !query.delivery || (query.delivery === 'short' ? !!r.delivery?.shortDelivered : r.delivery?.status === query.delivery))
    .filter((r) => (!query.from || receiptDay(r) >= String(query.from)) && (!query.to || receiptDay(r) <= String(query.to)))
    .sort((a, b) => (query.sort === 'asc' ? a.id - b.id : b.id - a.id));
  return paginate(rows, query);
});

/** Ngày hiện ở cột "Ngày": đã nhập → hàng về, đã hủy → ngày hủy, đang chờ → ngày lập phiếu. */
const receiptDay = (r: ReturnType<typeof toItem>) =>
  (r.status === 'completed' ? r.delivery?.deliveredOn ?? r.completedAt : r.status === 'cancelled' ? r.completedAt : r.receivedAt)?.slice(0, 10) ?? '';

mock('GET', '/goods-receipts/total', ({ query }) => {
  const rows = db.receipts
    .filter((r) => r.receiptType === 'raw')
    .map(toItem)
    .filter((r) => r.status === 'completed' && r.totalAmount !== null)
    .filter((r) => matches(query.q, r.code, r.source, r.supplierName, r.supplierCode))
    .filter((r) => !query.supplierId || r.supplierId === Number(query.supplierId))
    .filter((r) => !query.status || r.status === query.status)
    .filter((r) => !query.delivery || (query.delivery === 'short' ? !!r.delivery?.shortDelivered : r.delivery?.status === query.delivery))
    .filter((r) => (!query.from || receiptDay(r) >= String(query.from)) && (!query.to || receiptDay(r) <= String(query.to)));
  return { amount: rows.reduce((sum, r) => sum + (r.totalAmount ?? 0), 0), count: rows.length };
});

mock('GET', '/goods-receipts/:id', ({ params }) => {
  const row = db.receipts.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu nhập');
  return toItem(row);
});

mock('POST', '/goods-receipts', ({ body, userId }) => {
  if (body.receiptType === 'finished') {
    fail(400, 'Không tạo phiếu nhập thành phẩm tại đây. Thành phẩm nhập qua lệnh sản xuất.');
  }
  const supplier = db.suppliers.find((s) => s.id === Number(body.supplierId));
  if (!supplier) fail(400, 'Vui lòng chọn nhà cung cấp');
  if (!supplier.isActive) fail(400, `Nhà cung cấp ${supplier.name} đã ngừng hợp tác, vui lòng chọn nơi khác`);
  if (!body.expectedDate) fail(400, 'Vui lòng chọn ngày nhà cung cấp hẹn giao');
  const source = supplier.name;
  const id = nextId(db.receipts);
  const now = new Date().toISOString();
  let items: ReceiptRow['items'] = [];
  if (body.receiptType === 'finished') {
    fail(400, 'Không tạo phiếu nhập thành phẩm tại đây. Thành phẩm nhập qua lệnh sản xuất.');
  }
  // Phiếu NVL: Chờ nhập — chưa cộng tồn.
  if (!body.rawLines?.length) fail(400, 'Phiếu phải có ít nhất một dòng');
  const seen = new Set<number>();
  const lines: MockLine[] = body.rawLines.map((line: any) => {
    const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
    if (!material) fail(404, 'Không tìm thấy nguyên liệu');
    if (!material.isActive) fail(409, `${material.name} đã ngừng dùng`);
    if (seen.has(material.id)) fail(400, 'Mỗi nguyên liệu chỉ nhập một dòng trên phiếu');
    seen.add(material.id);
    const qty = Number(line.qty);
    if (!(qty > 0)) fail(400, 'Số lượng dự kiến phải lớn hơn 0');
    const continuous = ['kg', 'g', 'gram', 'l', 'lit', 'ml'].includes(String(material.unit ?? '').toLowerCase());
    if (!continuous && !Number.isInteger(qty)) {
      fail(400, `${material.name}: đơn vị đếm cái không được nhập số thập phân — nhập số nguyên`);
    }
    return { id: lineSeq++, rawMaterialId: material.id, qtyExpected: qty, qtyReceived: null, lotCode: null, mfgDate: null, expDate: null, unitPrice: null };
  });
  items = lines.map((l) => ({ name: lineView(l).rawMaterialName, qty: l.qtyExpected, unit: lineView(l).unit }));
  const row = { id, code: nextCode('PN', db.receipts), receiptType: body.receiptType, source, receivedBy: userId, receivedAt: now, note: body.note ?? null, items };
  db.receipts.push(row);
  links.set(id, { supplierId: supplier.id, forProductionOrderId: body.forProductionOrderId ?? null });
  extras.set(id, { status: 'pending', expectedDate: body.expectedDate ?? null, completedAt: null, completedBy: null, lines });
  deliveries.set(id, { original: body.expectedDate, deliveredOn: null, count: 0, note: null, status: null, days: null });
  audit(userId, 'create', 'goods_receipt', id);
  return toItem(row);
});

function pendingRow(id: number) {
  const row = db.receipts.find((r) => r.id === id);
  if (!row) fail(404, 'Không tìm thấy phiếu nhập');
  const extra = extras.get(id);
  if (!extra || extra.status === 'completed') fail(409, `Phiếu ${row.code} đã nhập kho`);
  if (extra.status === 'cancelled') fail(409, `Phiếu ${row.code} đã hủy`);
  return { row, extra };
}

mock('POST', '/goods-receipts/:id/complete', ({ params, body, userId }) => {
  const { row, extra } = pendingRow(Number(params.id));
  // Dòng 52: phiếu TP pending từ lệnh SX — body { lotCode?, mfgDate?, expDate, locationId, qty, note? }.
  if (row.receiptType === 'finished') {
    const qty = Number(body?.qty);
    const locationId = Number(body?.locationId);
    const expDate = String(body?.expDate ?? '');
    const mfgDate = body?.mfgDate ? String(body.mfgDate) : null;
    if (!(Number.isInteger(qty) && qty > 0)) fail(400, 'Số lượng phải là số nguyên dương');
    if (!(locationId > 0)) fail(400, 'Vị trí là bắt buộc');
    if (!expDate) fail(400, 'Hạn sử dụng là bắt buộc');
    if (mfgDate && expDate < mfgDate) fail(400, 'HSD không được trước ngày sản xuất');
    const today = new Date().toISOString().slice(0, 10);
    if (expDate < today) fail(400, 'HSD đã qua — không nhập kho lô hết hạn');
    if (!db.locations.some((l) => l.id === locationId)) fail(404, 'Không tìm thấy vị trí');
    const skuHint = String(row.items[0]?.name ?? '').split(' · ')[0].trim();
    const variant = db.variants.find((v) => v.sku === skuHint) ?? db.variants.find((v) => v.isActive);
    if (!variant) fail(400, 'Phiếu thiếu dòng thành phẩm');
    const now = new Date().toISOString();
    let lotCode = String(body?.lotCode ?? '').trim();
    if (!lotCode) {
      const day = now.slice(2, 10).replace(/-/g, '');
      lotCode = `LOT-${day}-01`;
    }
    let lot = db.lots.find((l) => l.lotCode.toLowerCase() === lotCode.toLowerCase());
    if (lot && lot.variantId !== variant.id) fail(409, `Mã lô ${lotCode} đã thuộc quy cách khác`);
    if (!lot) {
      lot = { id: nextId(db.lots), lotCode, variantId: variant.id, mfgDate, expDate, receivedAt: now, note: null };
      db.lots.push(lot);
    }
    const existing = db.stock.find((s) => s.variantId === variant.id && s.lotId === lot!.id && s.locationId === locationId);
    if (existing) {
      existing.qtyAvailable += qty;
      existing.updatedAt = now;
    } else {
      db.stock.push({ id: nextId(db.stock), variantId: variant.id, lotId: lot.id, locationId, qtyAvailable: qty, qtyHeld: 0, qtyQuarantine: 0, qtyExpired: 0, updatedAt: now });
    }
    appendLedger({
      variantId: variant.id, lotId: lot.id, locationId, toLocationId: null, entryType: 'in', qtyDelta: qty,
      balanceAfter: existing ? existing.qtyAvailable : qty, refType: 'goods_receipt', refId: row.id,
      note: `Nhập thành phẩm ${row.code}`, createdBy: userId,
    });
    extra.status = 'completed';
    extra.completedAt = now;
    extra.completedBy = userId;
    row.receivedAt = now;
    row.items = [{ name: `${variant.sku} · ${lotCode}`, qty, unit: 'khay' }];
    if (body?.note) row.note = row.note ? `${row.note} - ${body.note}` : body.note;
    audit(userId, 'complete', 'goods_receipt', row.id);
    return toItem(row);
  }
  if (row.receiptType !== 'raw') fail(409, 'Chỉ phiếu nhập nguyên liệu mới xác nhận nhập kho theo bước này');
  const inputs = new Map<number, any>((body.lines ?? []).map((l: any) => [l.lineId, l]));
  const today = new Date().toISOString().slice(0, 10);
  let total = 0;
  extra.lines.forEach((line) => {
    const input = inputs.get(line.id);
    const name = lineView(line).rawMaterialName;
    if (!input) fail(400, `Thiếu số lượng thực nhận cho ${name}`);
    const qty = Number(input.qtyReceived);
    if (!(qty >= 0)) fail(400, 'Số lượng thực nhận không được âm');
    if (qty > 0) {
      const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
      const continuous = ['kg', 'g', 'gram', 'l', 'lit', 'ml'].includes(String(material?.unit ?? '').toLowerCase());
      if (!continuous && !Number.isInteger(qty)) {
        fail(400, `${name}: đơn vị đếm cái không được nhập số thập phân — nhập số nguyên`);
      }
      if (!(Number(input.unitPrice) > 0)) fail(400, `Vui lòng nhập đơn giá nhập lớn hơn 0 cho ${name}`);
      if (input.mfgDate && input.expDate && input.expDate < input.mfgDate) fail(400, `HSD của ${name} không được trước ngày sản xuất`);
      if (input.expDate && input.expDate < today) fail(400, `HSD của ${name} đã qua - không nhập kho lô hết hạn`);
    }
    total += qty;
  });
  if (!(total > 0)) fail(400, 'Phải có ít nhất một dòng thực nhận lớn hơn 0 - nếu hàng không về, hãy hủy phiếu');
  const deliveredOn: string = body.deliveredOn || vnToday();
  if (deliveredOn > vnToday()) fail(400, 'Ngày hàng về không được sau hôm nay');
  const createdOn = new Date(row.receivedAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
  if (deliveredOn < createdOn) fail(400, 'Ngày hàng về không được trước ngày lập phiếu');
  ensureOpeningLots();
  const now = new Date().toISOString();
  extra.lines.forEach((line) => {
    const input = inputs.get(line.id);
    const qty = Number(input.qtyReceived);
    line.qtyReceived = qty;
    line.mfgDate = input.mfgDate ?? null;
    line.expDate = input.expDate ?? null;
    if (qty <= 0) return;
    let lotCode = String(input.lotCode ?? '').trim();
    if (!lotCode) {
      const day = now.slice(2, 10).replace(/-/g, '');
      for (let i = 1; ; i++) {
        lotCode = `NVL-${day}-${String(i).padStart(2, '0')}`;
        if (!rawLots.some((l) => l.rawMaterialId === line.rawMaterialId && l.lotCode === lotCode)) break;
      }
    } else if (rawLots.some((l) => l.rawMaterialId === line.rawMaterialId && l.lotCode.toLowerCase() === lotCode.toLowerCase())) {
      fail(409, `Mã lô ${lotCode} đã có cho nguyên liệu ${lineView(line).rawMaterialName}`);
    }
    line.lotCode = lotCode;
    line.unitPrice = Number(input.unitPrice);
    rawLots.push({ id: rawLots.length + 1, rawMaterialId: line.rawMaterialId, lotCode, mfgDate: line.mfgDate, expDate: line.expDate, unitPrice: line.unitPrice, qtyReceived: qty, qtyRemaining: qty, receiptId: row.id, receiptCode: row.code, receivedAt: now, note: null });
    const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
    if (material) material.qtyOnHand += qty;
  });
  extra.status = 'completed';
  extra.completedAt = now;
  extra.completedBy = userId;
  const track = deliveries.get(row.id) ?? { original: extra.expectedDate, deliveredOn: null, count: 0, note: null, status: null, days: null };
  const due = track.original ?? extra.expectedDate;
  track.deliveredOn = deliveredOn;
  if (due) {
    const diff = dayDiff(due, deliveredOn);
    track.status = diff < 0 ? 'early' : diff === 0 ? 'on_time' : 'late';
    track.days = Math.abs(diff);
  }
  deliveries.set(row.id, track);
  row.receivedAt = now;
  row.items = extra.lines.map((l) => ({ name: lineView(l).rawMaterialName, qty: l.qtyReceived ?? 0, unit: lineView(l).unit }));
  if (body.note) row.note = row.note ? `${row.note} - ${body.note}` : body.note;
  audit(userId, 'complete', 'goods_receipt', row.id);
  return toItem(row);
});

mock('POST', '/goods-receipts/:id/cancel', ({ params, body, userId }) => {
  const { row, extra } = pendingRow(Number(params.id));
  extra.status = 'cancelled';
  extra.completedAt = new Date().toISOString();
  extra.completedBy = userId;
  const reason = String(body?.reason ?? '').trim();
  const noShow = !!body?.supplierNoShow && row.receiptType === 'raw';
  if (noShow) {
    const track = deliveries.get(row.id) ?? { original: extra.expectedDate, deliveredOn: null, count: 0, note: null, status: null, days: null };
    deliveries.set(row.id, { ...track, status: 'not_delivered', days: null });
  }
  const cancelNote = noShow ? `Hủy (nhà cung cấp không giao)${reason ? `: ${reason}` : ''}` : reason ? `Hủy: ${reason}` : '';
  if (cancelNote) row.note = row.note ? `${row.note} - ${cancelNote}` : cancelNote;
  audit(userId, 'cancel', 'goods_receipt', row.id);
  return toItem(row);
});

mock('PATCH', '/goods-receipts/:id/expected-date', ({ params, body, userId }) => {
  const { row, extra } = pendingRow(Number(params.id));
  if (row.receiptType !== 'raw') fail(409, 'Chỉ phiếu nhập nguyên liệu mới dời được ngày hẹn giao');
  const next = String(body?.expectedDate ?? '');
  const reason = String(body?.reason ?? '').trim();
  if (!next) fail(400, 'Vui lòng chọn ngày hẹn mới');
  if (next < vnToday()) fail(400, 'Ngày hẹn mới không được trước hôm nay');
  if (next === extra.expectedDate) fail(400, 'Ngày hẹn mới trùng ngày hẹn hiện tại');
  if (!reason) fail(400, 'Vui lòng nhập lý do dời hẹn');
  const track = deliveries.get(row.id) ?? { original: null, deliveredOn: null, count: 0, note: null, status: null, days: null };
  deliveries.set(row.id, { ...track, original: track.original ?? extra.expectedDate, count: track.count + 1, note: reason });
  extra.expectedDate = next;
  audit(userId, 'reschedule', 'goods_receipt', row.id);
  return toItem(row);
});

/** Cho mock trang chi tiết nhà cung cấp: các phiếu đã gắn nhà cung cấp này. */
export const receiptsOfSupplier = (supplierId: number) =>
  db.receipts.filter((r) => links.get(r.id)?.supplierId === supplierId).map(toItem);
