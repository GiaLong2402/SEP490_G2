import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { materialGoodsGroup } from '@/features/suppliers/goodsGroups';
import { ALLOW_DELIVERED_BEFORE_CREATED, ALLOW_PAST_DUE_DATE, type MinShelfLife, type QtyTolerance } from '@/features/suppliers/policy';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { appendLedger, audit, userName } from '@/shared/mock/services';

type ReceiptRow = (typeof db.receipts)[number];
type ReceiptStatus = 'pending' | 'completed' | 'cancelled';
interface MockLine {
  id: number; rawMaterialId: number; qtyExpected: number; qtyReceived: number | null; lotCode: string | null;
  mfgDate: string | null; expDate: string | null; unitPrice: number | null;
  qtyDelivered?: number | null; qtyExcessPending?: number | null; excessUnitPrice?: number | null; qtyTolerancePercent?: number; minShelfLifeDays?: number | null;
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

/** Các lô sẽ nhập của một dòng xác nhận: danh sách đã tách, hoặc đúng một lô bằng số vào kho. */
const lotsOf = (input: any, stock: number): { qty: number; mfgDate: string | null; expDate: string | null }[] =>
  (input.lots?.length ? input.lots : [{ ...input, qty: stock }]).map((l: any) => ({ qty: Number(l.qty), mfgDate: l.mfgDate ?? null, expDate: l.expDate ?? null }));

const lineView = (line: MockLine) => {
  const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
  return {
    ...line,
    rawMaterialCode: material?.code ?? '-',
    rawMaterialName: material?.name ?? '-',
    unit: material?.unit ?? '',
    amount: line.qtyReceived !== null && line.unitPrice !== null ? line.qtyReceived * line.unitPrice + (line.excessUnitPrice ? (line.qtyReceived - line.qtyExpected) * (line.excessUnitPrice - line.unitPrice) : 0) : null,
    qtyTolerancePercent: toleranceOf(line),
    minShelfLifeDays: minDaysOf(line),
  };
};

/** Mock: nhà cung cấp / lệnh sản xuất gắn với phiếu nguyên liệu (bảng chung chưa có cột này). */
const links = new Map<number, { supplierId: number; forProductionOrderId: number | null }>();

/** Mock: theo dõi giao hàng của phiếu nguyên liệu (ngày hẹn, ngày hàng về, kết quả đã chốt). */
type MockDeliveryStatus = 'waiting' | 'overdue' | 'early' | 'on_time' | 'late';
const deliveries = new Map<number, { original: string | null; deliveredOn: string | null; status: MockDeliveryStatus | null; days: number | null }>();
/** Phiếu hủy vì hàng không đạt hạn dùng: tính là một phiếu giao thiếu. */
const shelfLifeRejected = new Set<number>();
/** Giống API: mức lệch số lượng cho phép (%) theo nhóm hàng, lấy từ Cấu hình. */
const toleranceConfig = (key: keyof QtyTolerance) => Number(db.config.find((c) => c.key === `raw_receipt_tolerance_${key}_percent`)?.value ?? { cold: 2, spice: 1, tray: 0, bag: 0 }[key]);
const isContinuous = (unit: string | null | undefined) => ['kg', 'g', 'gram', 'l', 'lit', 'ml'].includes(String(unit ?? '').toLowerCase());
const groupOf = (line: MockLine) => {
  const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
  return material ? materialGoodsGroup(material) : null;
};
const toleranceOf = (line: MockLine) =>
  line.qtyTolerancePercent ?? toleranceConfig(groupOf(line) ?? (isContinuous(db.rawMaterials.find((m) => m.id === line.rawMaterialId)?.unit) ? 'spice' : 'tray'));
const configValue = (key: string, fallback: string) => db.config.find((c) => c.key === key)?.value ?? fallback;
const maxLateDays = () => Number(configValue('raw_receipt_max_late_days', '2'));
/** Giống API: số ngày hạn sử dụng tối thiểu phải còn lúc hàng về; khay, túi không xét. */
const minShelfLife = (): MinShelfLife => ({
  cold: Number(configValue('raw_receipt_min_shelf_life_cold_days', '5')),
  spice: Number(configValue('raw_receipt_min_shelf_life_spice_days', '30')),
});
const minDaysOf = (line: MockLine): number | null => {
  if (line.minShelfLifeDays !== undefined) return line.minShelfLifeDays;
  const group = groupOf(line);
  return group === 'cold' || group === 'spice' ? minShelfLife()[group] : null;
};
/** Âm = thiếu quá mức, dương = dư quá mức, 0 = trong mức cho phép. */
const exceeded = (line: MockLine, received = line.qtyDelivered ?? line.qtyReceived) =>
  received === null || (Math.abs(received - line.qtyExpected) / line.qtyExpected) * 100 <= toleranceOf(line) + 1e-9 ? 0 : Math.sign(received - line.qtyExpected);
/** Giao dư quá mức cho phép thì chỉ đúng số đặt vào kho. */
const stockOf = (line: MockLine, received: number) => (exceeded(line, received) > 0 ? line.qtyExpected : received);
const isOwnerSide = (userId: number | null | undefined) => {
  const roleId = db.users.find((u) => u.id === userId)?.roleId;
  return ['owner', 'admin'].includes(db.roles.find((r) => r.id === roleId)?.code ?? '');
};
/** Ghi chú của từng bước (API lấy từ nhật ký). */
const stepNotes = new Map<number, { create: string | null; close: string | null; excess: { type: 'excess' | 'excess_rejected' | 'short_accepted' | 'compensation_completed'; by: number; at: string; items: string; note: string | null }[] }>();
const notesOf = (id: number) => {
  const found = stepNotes.get(id) ?? { create: null, close: null, excess: [] };
  stepNotes.set(id, found);
  return found;
};
/** Phần thiếu đã có phiếu bù chưa hủy, hoặc Chủ đã chấp nhận thiếu. */
const shortDecided = (id: number) =>
  compensations.some((c) => c.originalId === id && extras.get(c.id)?.status !== 'cancelled') ||
  (!compensations.some((c) => c.originalId === id) && !!stepNotes.get(id)?.excess.some((e) => e.type === 'short_accepted'));
const shortText = (lines: MockLine[]) =>
  lines.filter((l) => exceeded(l) < 0).map((l) => itemText(l, l.qtyExpected - (l.qtyReceived ?? 0))).join(', ');
/** Phiếu bù → phiếu giao thiếu mà nó bù cho (API ghi trong nhật ký). */
const compensations: { id: number; originalId: number; by: number; at: string }[] = [];
/** Các mã lô kế tiếp trong ngày của một nguyên liệu. */
const nextLotCodes = (rawMaterialId: number, count: number) => {
  const day = vnToday().slice(2).replace(/-/g, '');
  const codes: string[] = [];
  for (let i = 1; codes.length < count; i++) {
    const lotCode = `NVL-${day}-${String(i).padStart(2, '0')}`;
    if (!rawLots.some((l) => l.rawMaterialId === rawMaterialId && l.lotCode === lotCode)) codes.push(lotCode);
  }
  return codes;
};
const vnToday = () => new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
const dayDiff = (from: string, to: string) => Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000);

function deliveryOf(r: ReceiptRow, status: ReceiptStatus, expectedDate: string | null, lines: MockLine[]) {
  if (r.receiptType !== 'raw') return null;
  const d = deliveries.get(r.id);
  let result = d?.status ?? null;
  let days = d?.days ?? null;
  if (!result && status === 'pending' && expectedDate) {
    const diff = dayDiff(vnToday(), expectedDate);
    result = -diff > maxLateDays() ? 'overdue' : 'waiting';
    days = result === 'overdue' ? -diff : diff;
  }
  return {
    status: result,
    days,
    dueDate: d?.original ?? expectedDate,
    deliveredOn: d?.deliveredOn ?? null,
    shortDelivered: shelfLifeRejected.has(r.id) || (status === 'completed' && lines.some((l) => exceeded(l) < 0)),
    shortPending: status === 'completed' && lines.some((l) => exceeded(l) < 0) && !shortDecided(r.id),
    overDelivered: status === 'completed' && lines.some((l) => exceeded(l) > 0),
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

const matchesDelivery = (r: ReturnType<typeof toItem>, delivery: unknown) =>
  delivery === 'short' ? !!r.delivery?.shortDelivered : delivery === 'short_pending' ? !!r.delivery?.shortPending : delivery === 'excess_pending' ? r.lines.some((l) => l.qtyExcessPending) : r.delivery?.status === delivery;

mock('GET', '/goods-receipts', ({ query }) => {
  const rows = db.receipts
    .filter((r) => !query.receiptType || r.receiptType === query.receiptType)
    .map(toItem)
    .filter((r) => matches(query.q, r.code, r.source, r.supplierName, r.supplierCode))
    .filter((r) => !query.supplierId || r.supplierId === Number(query.supplierId))
    .filter((r) => !query.status || r.status === query.status)
    .filter((r) => !query.delivery || matchesDelivery(r, query.delivery))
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
    .filter((r) => !query.delivery || matchesDelivery(r, query.delivery))
    .filter((r) => (!query.from || receiptDay(r) >= String(query.from)) && (!query.to || receiptDay(r) <= String(query.to)));
  return { amount: rows.reduce((sum, r) => sum + (r.totalAmount ?? 0), 0), count: rows.length };
});

// Đặt trước '/goods-receipts/:id' để không bị hiểu là id.
mock('GET', '/goods-receipts/rules', () => ({
  qtyTolerance: { cold: toleranceConfig('cold'), spice: toleranceConfig('spice'), tray: toleranceConfig('tray'), bag: toleranceConfig('bag') },
  maxLateDays: maxLateDays(),
  minShelfLife: minShelfLife(),
}));

mock('GET', '/goods-receipts/:id', ({ params }) => {
  const row = db.receipts.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu nhập');
  return toItem(row);
});

mock('GET', '/goods-receipts/:id/lot-codes', ({ params }) => {
  const extra = extras.get(Number(params.id));
  if (!extra) fail(404, 'Không tìm thấy phiếu nhập');
  return [...new Set(extra.lines.map((l) => l.rawMaterialId))].map((rawMaterialId) => ({ rawMaterialId, lotCodes: nextLotCodes(rawMaterialId, 50) }));
});

mock('GET', '/goods-receipts/:id/detail', ({ params }) => {
  const row = db.receipts.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu nhập');
  const receipt = toItem(row);
  const notes = stepNotes.get(row.id);
  const closed = { actorName: receipt.completerName ?? receipt.receiverName, at: receipt.completedAt ?? receipt.receivedAt, items: null, note: notes?.close ?? null };
  const linkOf = (id: number) => { const r = toItem(db.receipts.find((x) => x.id === id)!); return { id: r.id, code: r.code, status: r.status }; };
  const original = compensations.find((c) => c.id === row.id);
  const made = compensations.filter((c) => c.originalId === row.id);
  return {
    receipt,
    compensates: original ? linkOf(original.originalId) : null,
    compensations: made.map((c) => linkOf(c.id)),
    lots: rawLots.filter((l) => l.receiptId === row.id),
    history: [
      { type: 'created', actorName: receipt.receiverName, at: receipt.receivedAt, items: null, note: notes ? notes.create : row.note },
      ...(receipt.status === 'completed' ? [{ type: 'completed', ...closed }] : []),
      ...(notes?.excess ?? []).map((e) => ({ type: e.type, actorName: userName(e.by), at: e.at, items: e.items, note: e.note })),
      ...made.map((c) => ({ type: 'compensated', actorName: userName(c.by), at: c.at, items: linkOf(c.id).code, note: null })),
      ...(receipt.status === 'cancelled' ? [{ type: 'cancelled', ...closed }] : []),
    ].sort((a, b) => String(a.at).localeCompare(String(b.at))),
  };
});

/** Phiếu còn phần dư chờ quyết; chỉ Chủ / Admin. */
function excessRow(id: number, userId: number | null | undefined) {
  if (!isOwnerSide(userId)) fail(403, 'Chỉ Chủ cửa hàng được quyết định phần giao dư');
  const row = db.receipts.find((r) => r.id === id);
  const extra = row && extras.get(row.id);
  if (!row || extra?.status !== 'completed') fail(409, 'Chỉ phiếu nguyên liệu đã nhập kho mới có phần giao dư');
  if (!extra.lines.some((l) => l.qtyExcessPending)) fail(409, `Phiếu ${row.code} không còn phần dư nào chờ quyết định`);
  return { row, extra };
}
const itemText = (line: MockLine, qty: number) => `${lineView(line).rawMaterialName} ${qty.toLocaleString('vi-VN')} ${lineView(line).unit}`;
/** Đóng mọi phần dư còn chờ, trả về các món không lấy. */
const closeExcess = (lines: MockLine[]) =>
  lines.filter((l) => l.qtyExcessPending).map((l) => {
    const text = itemText(l, l.qtyExcessPending!);
    l.qtyExcessPending = null;
    return text;
  });

mock('POST', '/goods-receipts/:id/short/accept', ({ params, body, userId }) => {
  if (!isOwnerSide(userId)) fail(403, 'Chỉ Chủ cửa hàng được quyết định phần giao thiếu');
  const row = db.receipts.find((r) => r.id === Number(params.id));
  const extra = row && extras.get(row.id);
  if (!row || extra?.status !== 'completed' || !shortText(extra.lines)) fail(409, 'Phiếu không giao thiếu');
  if (shortDecided(row.id)) fail(409, `Phần giao thiếu của phiếu ${row.code} đã được quyết định`);
  notesOf(row.id).excess.push({ type: 'short_accepted', by: userId!, at: new Date().toISOString(), items: shortText(extra.lines), note: body?.note ?? null });
  audit(userId, 'accept_short', 'goods_receipt', row.id);
  return toItem(row);
});

mock('POST', '/goods-receipts/:id/excess', ({ params, body, userId }) => {
  const { row, extra } = excessRow(Number(params.id), userId);
  const now = new Date().toISOString();
  const pairs = (body.lines as { lineId: number; qty: number; unitPrice: number | null; mfgDate: string | null; expDate: string | null }[]).map((input) => {
    const line = extra.lines.find((l) => l.id === input.lineId);
    if (!line) fail(400, 'Dòng không thuộc phiếu này');
    if (!(Number(input.qty) > 0)) fail(400, 'Số lượng nhận thêm phải lớn hơn 0');
    if (input.qty > (line.qtyExcessPending ?? 0)) fail(400, `${lineView(line).rawMaterialName} chỉ dư ${line.qtyExcessPending ?? 0} ${lineView(line).unit}`);
    return { line, input };
  });
  pairs.forEach(({ line, input }) => {
    const [lotCode] = nextLotCodes(line.rawMaterialId, 1);
    const price = input.unitPrice ?? line.unitPrice;
    rawLots.push({ id: rawLots.length + 1, rawMaterialId: line.rawMaterialId, lotCode, mfgDate: input.mfgDate, expDate: input.expDate, unitPrice: price, qtyReceived: input.qty, qtyRemaining: input.qty, receiptId: row.id, receiptCode: row.code, receivedAt: now, note: null });
    line.qtyReceived = (line.qtyReceived ?? 0) + input.qty;
    line.qtyExcessPending = Math.round((line.qtyExcessPending! - input.qty) * 1000) / 1000 || null;
    line.excessUnitPrice = price === line.unitPrice ? null : price;
    const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
    if (material) material.qtyOnHand += input.qty;
  });
  const rejected = closeExcess(extra.lines);
  row.items = extra.lines.map((l) => ({ name: lineView(l).rawMaterialName, qty: l.qtyReceived ?? 0, unit: lineView(l).unit }));
  notesOf(row.id).excess.push({
    type: 'excess', by: userId!, at: now, note: body.note ?? null,
    items: pairs.map(({ line, input }) => itemText(line, input.qty)).join(', ') + (rejected.length ? `. Không lấy ${rejected.join(', ')}, trả nhà cung cấp` : ''),
  });
  audit(userId, 'receive_excess', 'goods_receipt', row.id);
  return toItem(row);
});

mock('POST', '/goods-receipts/:id/excess/reject', ({ params, body, userId }) => {
  const { row, extra } = excessRow(Number(params.id), userId);
  notesOf(row.id).excess.push({ type: 'excess_rejected', by: userId!, at: new Date().toISOString(), items: closeExcess(extra.lines).join(', '), note: body?.note ?? null });
  audit(userId, 'reject_excess', 'goods_receipt', row.id);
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
  if (!ALLOW_PAST_DUE_DATE && String(body.expectedDate) < new Date().toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' })) fail(400, 'Ngày hẹn giao không được trước hôm nay');
  if (body.compensatesReceiptId) {
    if (!isOwnerSide(userId)) fail(403, 'Chỉ Chủ cửa hàng được lập phiếu cho phần thiếu');
    const original = db.receipts.find((r) => r.id === Number(body.compensatesReceiptId));
    if (!original) fail(404, 'Không tìm thấy phiếu giao thiếu');
    if (toItem(original).status !== 'completed' || !toItem(original).delivery?.shortDelivered) fail(409, `Phiếu ${original.code} không giao thiếu nên không cần lập phiếu bù`);
  }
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
  deliveries.set(id, { original: body.expectedDate, deliveredOn: null, status: null, days: null });
  notesOf(id).create = body.note ?? null;
  audit(userId, 'create', 'goods_receipt', id);
  if (body.compensatesReceiptId) {
    compensations.push({ id, originalId: Number(body.compensatesReceiptId), by: userId!, at: now });
    audit(userId, 'compensate', 'goods_receipt', Number(body.compensatesReceiptId));
  }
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
      const lots = lotsOf(input, stockOf(line, qty));
      if (lots.some((l) => !(l.qty > 0))) fail(400, `Số lượng từng lô của ${name} phải lớn hơn 0`);
      if (Math.abs(lots.reduce((sum, l) => sum + l.qty, 0) - stockOf(line, qty)) > 0.0005) fail(400, `Tổng số lượng các lô của ${name} phải bằng số vào kho`);
      lots.forEach((l) => {
        if (l.mfgDate && l.expDate && l.expDate < l.mfgDate) fail(400, `HSD của ${name} không được trước ngày sản xuất`);
        if (l.expDate && l.expDate < today) fail(400, `HSD của ${name} đã qua - không nhập kho lô hết hạn`);
      });
    }
    total += qty;
  });
  if (!(total > 0)) fail(400, 'Không có món nào được nhận. Hãy hủy phiếu.');
  const deliveredOn: string = body.deliveredOn || vnToday();
  if (deliveredOn > vnToday()) fail(400, 'Ngày hàng về không được sau hôm nay');
  const createdOn = new Date(row.receivedAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
  if (!ALLOW_DELIVERED_BEFORE_CREATED && deliveredOn < createdOn) fail(400, 'Ngày hàng về không được trước ngày lập phiếu');
  extra.lines.forEach((line) => {
    const input = inputs.get(line.id);
    const min = minDaysOf(line);
    if (min === null || !(Number(input.qtyReceived) > 0)) return;
    const short = lotsOf(input, Number(input.qtyReceived)).find((l) => l.expDate && dayDiff(deliveredOn, l.expDate) < min);
    if (short) fail(400, `${lineView(line).rawMaterialName} còn ${dayDiff(deliveredOn, short.expDate!)} ngày, cần tối thiểu ${min} ngày. Không nhận lô này.`);
  });
  const note = String(body.note ?? '').trim() || null;
  if (deliveredOn < vnToday() && !note) fail(400, 'Hàng về trước hôm nay - vui lòng ghi lý do nhập kho muộn');
  ensureOpeningLots();
  const now = new Date().toISOString();
  extra.lines.forEach((line) => {
    const input = inputs.get(line.id);
    const delivered = Number(input.qtyReceived);
    line.qtyTolerancePercent = toleranceOf(line);
    line.minShelfLifeDays = minDaysOf(line);
    const qty = stockOf(line, delivered);
    line.qtyReceived = qty;
    if (delivered > qty) {
      line.qtyDelivered = delivered;
      line.qtyExcessPending = Math.round((delivered - qty) * 1000) / 1000;
    }
    if (qty <= 0) return;
    line.unitPrice = Number(input.unitPrice);
    lotsOf(input, qty).forEach((lot, index) => {
      const [lotCode] = nextLotCodes(line.rawMaterialId, 1);
      // Dòng phiếu giữ lô hết hạn sớm nhất (giống backend).
      if (index === 0 || (lot.expDate && (!line.expDate || lot.expDate < line.expDate))) {
        line.lotCode = lotCode;
        line.mfgDate = lot.mfgDate;
        line.expDate = lot.expDate;
      }
      rawLots.push({ id: rawLots.length + 1, rawMaterialId: line.rawMaterialId, lotCode, mfgDate: lot.mfgDate, expDate: lot.expDate, unitPrice: line.unitPrice, qtyReceived: lot.qty, qtyRemaining: lot.qty, receiptId: row.id, receiptCode: row.code, receivedAt: now, note: null });
    });
    const material = db.rawMaterials.find((m) => m.id === line.rawMaterialId);
    if (material) material.qtyOnHand += qty;
  });
  extra.status = 'completed';
  extra.completedAt = now;
  extra.completedBy = userId;
  const track = deliveries.get(row.id) ?? { original: extra.expectedDate, deliveredOn: null, status: null, days: null };
  const due = track.original ?? extra.expectedDate;
  track.deliveredOn = deliveredOn;
  if (due) {
    const diff = dayDiff(due, deliveredOn);
    track.status = diff < 0 ? 'early' : diff === 0 ? 'on_time' : 'late';
    track.days = Math.abs(diff);
  }
  deliveries.set(row.id, track);
  row.items = extra.lines.map((l) => ({ name: lineView(l).rawMaterialName, qty: l.qtyReceived ?? 0, unit: lineView(l).unit }));
  notesOf(row.id).close = note;
  const compensated = compensations.find((c) => c.id === row.id);
  if (compensated) {
    const missing = shortText(extra.lines);
    notesOf(compensated.originalId).excess.push({ type: 'compensation_completed', by: userId!, at: now, items: `${row.code}, ${missing ? `còn thiếu ${missing}` : 'giao đủ'}`, note: null });
  }
  if (note) row.note = row.note ? `${row.note} - ${note}` : note;
  audit(userId, 'complete', 'goods_receipt', row.id);
  return toItem(row);
});

mock('POST', '/goods-receipts/:id/cancel', ({ params, body, userId }) => {
  const reason = String(body?.reason ?? '').trim();
  if (!reason) fail(400, 'Vui lòng nhập lý do hủy phiếu');
  const { row, extra } = pendingRow(Number(params.id));
  if (row.receiptType === 'raw' && !isOwnerSide(userId) && row.receivedBy !== userId) {
    fail(403, `Bạn chỉ hủy được phiếu do chính mình tạo. Phiếu ${row.code} cần Chủ cửa hàng hủy.`);
  }
  if (body?.supplierLate) {
    const due = row.receiptType === 'raw' ? extra.expectedDate : null;
    const lateDays = due ? dayDiff(due, vnToday()) : 0;
    if (lateDays <= 0) fail(400, `Phiếu ${row.code} chưa quá ngày hẹn giao nên không thể hủy vì nhà cung cấp trễ`);
    deliveries.set(row.id, { original: due, deliveredOn: null, status: 'late', days: lateDays });
  }
  if (body?.shelfLifeRejected) shelfLifeRejected.add(row.id);
  extra.status = 'cancelled';
  extra.completedAt = new Date().toISOString();
  extra.completedBy = userId;
  notesOf(row.id).close = reason;
  const cancelNote = `Hủy: ${reason}`;
  row.note = row.note ? `${row.note} - ${cancelNote}` : cancelNote;
  audit(userId, 'cancel', 'goods_receipt', row.id);
  return toItem(row);
});

/** Cho mock trang chi tiết nhà cung cấp: các phiếu đã gắn nhà cung cấp này. */
export const receiptsOfSupplier = (supplierId: number) =>
  db.receipts.filter((r) => links.get(r.id)?.supplierId === supplierId).map(toItem);
