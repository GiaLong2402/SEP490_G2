import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { audit } from '@/shared/mock/services';
import { receiptsOfSupplier } from '@/features/receipts/mock';

/** Giống API: bỏ dấu, viết thường, gộp khoảng trắng → "Hòa Bình" trùng "hoa binh". */
const nameKey = (name: string) =>
  name.normalize('NFD').replace(/\p{M}+/gu, '').replace(/đ/gi, 'd').toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');

function toItem(s: (typeof db.suppliers)[number]) {
  // Mock chưa gắn phiếu với nhà cung cấp: khớp theo tên nguồn để có số liệu minh họa.
  const receipts = db.receipts.filter((r) => (r.source ?? '').toLowerCase() === s.name.toLowerCase());
  return { ...s, receiptCount: receipts.length, lastReceiptAt: receipts.map((r) => r.receivedAt).sort().pop() ?? null, deletable: receipts.length === 0 && receiptsOfSupplier(s.id).length === 0 };
}

function validate(body: any, id: number | null) {
  const name = String(body.name ?? '').trim().replace(/\s+/g, ' ');
  if (!name) fail(400, 'Vui lòng nhập tên nhà cung cấp');
  if (db.suppliers.some((s) => s.id !== id && nameKey(s.name) === nameKey(name))) fail(409, `Đã có nhà cung cấp tên "${name}" (hoặc tên giống vậy khi bỏ dấu)`);
  const order = ['cold', 'tray', 'bag', 'spice'];
  const goodsGroups = order.filter((g) => Array.isArray(body.goodsGroups) && body.goodsGroups.includes(g));
  return { ...body, name, supplierType: body.supplierType || 'other', isActive: body.isActive ?? true, goodsGroups };
}

mock('GET', '/suppliers', ({ query }) => {
  const rows = db.suppliers
    .filter((s) => matches(query.q, s.code, s.name, nameKey(s.name), s.taxCode, s.phone, s.contactName))
    .filter((s) => !query.status || s.isActive === (query.status === 'active'))
    .filter((s) => !query.type || s.supplierType === query.type)
    .filter((s) => !query.group || (s.goodsGroups ?? []).some((g) => g === String(query.group)))
    .sort((a, b) => (query.sort === 'desc' ? b.id - a.id : a.id - b.id));
  return paginate(rows.map(toItem), query);
});

mock('GET', '/suppliers/options', () =>
  [...db.suppliers]
    .sort((a, b) => a.id - b.id)
    .map(({ id, code, name, supplierType, isActive, goodsGroups }) => ({ id, code, name, supplierType, isActive, goodsGroups: goodsGroups ?? [] })),
);

/** Giống API: mỗi phiếu đã nhập = trung bình (thực nhận / số đặt, tối đa 1) các món, phiếu hủy vì hàng không đạt hạn dùng = 0, rồi trung bình các phiếu. */
function fillRateOf(supplierId: number) {
  const done = receiptsOfSupplier(supplierId).filter((r) => r.status === 'completed' && r.lines.length > 0);
  const rejected = receiptsOfSupplier(supplierId).filter((r) => r.status === 'cancelled' && r.delivery?.shortDelivered).length;
  if (!done.length && !rejected) return null;
  const perReceipt = done.map((r) => r.lines.reduce((sum, l) => sum + Math.min(1, Math.max(0, (l.qtyReceived ?? 0) / (l.qtyExpected || 1))), 0) / r.lines.length);
  return perReceipt.reduce((a, b) => a + b, 0) / (perReceipt.length + rejected);
}

mock('GET', '/suppliers/suggestions', ({ query }) => {
  const rawMaterialId = Number(query.rawMaterialId);
  const minReceipts = 3;
  const candidates = db.suppliers
    .filter((s) => s.isActive)
    .map((s) => {
      const rows = receiptsOfSupplier(s.id);
      const bought = rows
        .filter((r) => r.status === 'completed')
        .flatMap((r) => r.lines.filter((l) => l.rawMaterialId === rawMaterialId && (l.qtyReceived ?? 0) > 0 && l.unitPrice !== null).map((l) => ({ r, l })));
      if (!bought.length) return null;
      const qty = bought.reduce((sum, x) => sum + (x.l.qtyReceived ?? 0), 0);
      const amount = bought.reduce((sum, x) => sum + (x.l.qtyReceived ?? 0) * (x.l.unitPrice ?? 0), 0);
      const judgedRows = rows.filter((r) => ['early', 'on_time', 'late'].includes(r.delivery?.status ?? ''));
      const onTimeRate = judgedRows.length ? judgedRows.filter((r) => ['early', 'on_time'].includes(r.delivery?.status ?? '')).length / judgedRows.length : null;
      return {
        s, receiptCount: new Set(bought.map((x) => x.r.id)).size, avgPrice: Math.round(amount / qty), unit: bought[0].l.unit,
        onTimeRate,
        lastPurchasedOn: bought.map((x) => x.r.delivery?.deliveredOn ?? x.r.receivedAt.slice(0, 10)).sort().pop() ?? null,
      };
    })
    .filter((x): x is NonNullable<typeof x> => x !== null);
  // Giống API: tỷ lệ giao không trễ cao trước, bằng nhau thì giá bình quân rẻ hơn trước; chưa đủ dữ liệu xếp cuối.
  const items = candidates.map((c) => ({
    supplierId: c.s.id, supplierCode: c.s.code, supplierName: c.s.name,
    status: c.receiptCount < minReceipts || c.onTimeRate === null ? ('insufficient' as const) : ('ranked' as const),
    receiptCount: c.receiptCount, avgPrice: c.avgPrice, unit: c.unit, onTimeRate: c.onTimeRate, lastPurchasedOn: c.lastPurchasedOn,
  }));
  items.sort((a, b) => Number(a.status === 'insufficient') - Number(b.status === 'insufficient') || (b.onTimeRate ?? -1) - (a.onTimeRate ?? -1) || a.avgPrice - b.avgPrice);
  return { rawMaterialId, minReceipts, items };
});

mock('GET', '/suppliers/:id', ({ params }) => {
  const row = db.suppliers.find((s) => s.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy nhà cung cấp');
  return toItem(row);
});

mock('POST', '/suppliers', ({ body, userId }) => {
  const now = new Date().toISOString();
  const row = { ...validate(body, null), id: nextId(db.suppliers), code: nextCode('NCC', db.suppliers, 3), createdAt: now, updatedAt: now };
  db.suppliers.push(row);
  audit(userId, 'create', 'supplier', row.id);
  return toItem(row);
});

mock('PUT', '/suppliers/:id', ({ params, body, userId }) => {
  const row = db.suppliers.find((s) => s.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy nhà cung cấp');
  Object.assign(row, validate(body, row.id), { updatedAt: new Date().toISOString() });
  audit(userId, 'update', 'supplier', row.id);
  return toItem(row);
});

mock('DELETE', '/suppliers/:id', ({ params, userId }) => {
  const i = db.suppliers.findIndex((s) => s.id === Number(params.id));
  if (i < 0) fail(404, 'Không tìm thấy nhà cung cấp');
  const s = db.suppliers[i];
  const n = receiptsOfSupplier(s.id).length;
  if (n > 0) fail(409, `Không xóa được ${s.name} vì đã có ${n} phiếu nhập. Hãy chuyển sang “Ngừng hợp tác” để giữ lịch sử.`);
  db.suppliers.splice(i, 1);
  audit(userId, 'delete', 'supplier', s.id);
  return null;
});

mock('GET', '/suppliers/:id/summary', ({ params }) => {
  const s = db.suppliers.find((x) => x.id === Number(params.id));
  if (!s) fail(404, 'Không tìm thấy nhà cung cấp');
  const rows = receiptsOfSupplier(s.id);
  const live = rows.filter((r) => r.status !== 'cancelled');
  const times = live.map((r) => r.completedAt ?? r.receivedAt).sort();
  const count = (status: string) => rows.filter((r) => r.delivery?.status === status).length;
  const early = count('early');
  const onTime = count('on_time');
  const late = count('late');
  const judged = early + onTime + late;
  const lateDays = rows.filter((r) => r.delivery?.status === 'late').reduce((sum, r) => sum + (r.delivery?.days ?? 0), 0);
  return {
    supplier: toItem(s),
    receiptCount: live.length,
    completedCount: rows.filter((r) => r.status === 'completed').length,
    pendingCount: rows.filter((r) => r.status === 'pending').length,
    overdueCount: count('overdue'),
    cancelledCount: rows.length - live.length,
    totalAmount: rows.filter((r) => r.status === 'completed').reduce((sum, r) => sum + (r.totalAmount ?? 0), 0),
    firstReceiptAt: times[0] ?? null,
    lastReceiptAt: times[times.length - 1] ?? null,
    delivery: {
      judged, early, onTime, late,
      shortDelivered: rows.filter((r) => r.delivery?.shortDelivered).length,
      overDelivered: rows.filter((r) => r.delivery?.overDelivered).length,
      onTimeRate: judged ? (early + onTime) / judged : null,
      avgLateDays: late ? lateDays / late : null,
      fillRate: fillRateOf(s.id),
      noDueDate: rows.filter((r) => r.status === 'completed' && !r.delivery?.status).length,
    },
  };
});

mock('GET', '/suppliers/:id/prices', ({ params }) => {
  const s = db.suppliers.find((x) => x.id === Number(params.id));
  if (!s) fail(404, 'Không tìm thấy nhà cung cấp');
  const bought = receiptsOfSupplier(s.id)
    .filter((r) => r.status === 'completed')
    .sort((a, b) => (b.delivery?.deliveredOn ?? b.receivedAt).localeCompare(a.delivery?.deliveredOn ?? a.receivedAt) || b.id - a.id)
    .flatMap((r) => r.lines.filter((l) => (l.qtyReceived ?? 0) > 0 && l.unitPrice !== null).map((l) => ({ r, l })));
  const groups = new Map<number, typeof bought>();
  bought.forEach((x) => groups.set(x.l.rawMaterialId, [...(groups.get(x.l.rawMaterialId) ?? []), x]));
  return [...groups.values()].map((list) => {
    const { r, l } = list[0];
    const qty = list.reduce((sum, x) => sum + (x.l.qtyReceived ?? 0), 0);
    const amount = list.reduce((sum, x) => sum + (x.l.qtyReceived ?? 0) * (x.l.unitPrice ?? 0), 0);
    const priceList = list.map((x) => x.l.unitPrice ?? 0);
    return {
      rawMaterialId: l.rawMaterialId, rawMaterialCode: l.rawMaterialCode, rawMaterialName: l.rawMaterialName, unit: l.unit,
      purchases: list.length, totalQty: qty, totalAmount: amount, lastPrice: l.unitPrice, lastPurchasedOn: r.delivery?.deliveredOn ?? r.receivedAt.slice(0, 10),
      lastReceiptCode: r.code, minPrice: Math.min(...priceList), maxPrice: Math.max(...priceList), avgPrice: qty ? Math.round(amount / qty) : null,
      previousPrice: list.length > 1 ? list[1].l.unitPrice : null,
      history: list.map((x) => ({
        receiptId: x.r.id, receiptCode: x.r.code, purchasedOn: x.r.delivery?.deliveredOn ?? x.r.receivedAt.slice(0, 10),
        qty: x.l.qtyReceived ?? 0, unitPrice: x.l.unitPrice ?? 0, amount: (x.l.qtyReceived ?? 0) * (x.l.unitPrice ?? 0),
      })),
    };
  });
});
