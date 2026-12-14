import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { addOrderEvent, appendLedger, audit, customerName, locationCode, userName, variantLabel } from '@/shared/mock/services';

function toItem(r: (typeof db.returns)[number]) {
  const order = db.orders.find((o) => o.id === r.orderId);
  const delivery = r.deliveryId != null ? db.deliveries.find((d) => d.id === r.deliveryId) : null;
  const paidIn = db.payments
    .filter((p) => p.orderId === r.orderId && p.direction === 'in' && p.status === 'success')
    .reduce((s, p) => s + Number(p.amount), 0);
  const paidOut = db.payments
    .filter((p) => p.orderId === r.orderId && p.direction === 'refund' && p.status === 'success')
    .reduce((s, p) => s + Number(p.amount), 0);
  const netPaid = Math.max(0, paidIn - paidOut);
  const slip = Number(r.amount) || 0;
  const merchandiseBase = Math.min(slip, Number(order?.subtotal ?? slip));
  let refundMode: 'full' | 'staff_percent' | 'carrier_manual' = 'full';
  if (delivery) {
    // Chưa bắt đầu giao / chưa xuất → hoàn đủ (khách hủy sớm). % chỉ khi đã đi giao.
    const everShipped = Boolean(delivery.startedAt);
    if (delivery.shipperType === 'carrier') refundMode = 'carrier_manual';
    else if (everShipped) refundMode = 'staff_percent';
    else refundMode = 'full';
  }
  const defaultRefundPercent = 70;
  const suggestedRefundAmount =
    refundMode === 'staff_percent'
      ? Math.round((merchandiseBase * defaultRefundPercent) / 100)
      : refundMode === 'carrier_manual'
        ? netPaid
        : Math.min(slip, netPaid || slip);
  return {
    ...r,
    orderCode: order?.code ?? null,
    customerName: customerName(r.customerId) ?? 'Khách lẻ',
    creatorName: userName(r.createdBy),
    items: (r.items ?? []).map((i) => ({ ...i, ...variantLabel(i.variantId) })),
    refundMode,
    suggestedRefundAmount,
    refundPercentOptions: refundMode === 'staff_percent' ? [50, 70, 100] : [],
    defaultRefundPercent: refundMode === 'staff_percent' ? defaultRefundPercent : null,
    merchandiseBase,
    netPaid,
    shippingFeeReference: null,
    shippingPayOnDelivery: refundMode === 'carrier_manual',
    shipperType: delivery?.shipperType ?? null,
    refundedAmount: (r as { refundedAmount?: number | null }).refundedAmount ?? null,
  };
}

/** Số khay còn trả được (khách trả sau khi nhận) = đã bán − phiếu trả chưa từ chối (không tính phiếu nhận về). */
function returnableLines(orderId: number) {
  const returned = new Map<number, number>();
  db.returns
    .filter((r) => r.orderId === orderId && r.status !== 'rejected' && !(r as { deliveryId?: number | null }).deliveryId)
    .flatMap((r) => r.items ?? [])
    .forEach((i) => returned.set(i.variantId, (returned.get(i.variantId) ?? 0) + i.qty));
  return db.orderLines
    .filter((l) => l.orderId === orderId)
    .map((l) => {
      const label = variantLabel(l.variantId);
      return { variantId: l.variantId, sku: label.sku, productName: label.productName, packLabel: label.packLabel, unitPrice: l.unitPrice, maxQty: l.qtyKhay - (returned.get(l.variantId) ?? 0) };
    })
    .filter((l) => l.maxQty > 0);
}

/** SL còn nhận về từ một đợt giao thất bại. */
function returnableLinesForDelivery(deliveryId: number) {
  const delivery = db.deliveries.find((d) => d.id === deliveryId);
  if (!delivery || delivery.state !== 'failed') fail(409, 'Chỉ nhận hàng về từ đợt giao thất bại');
  const returned = new Map<number, number>();
  db.returns
    .filter((r) => (r as { deliveryId?: number | null }).deliveryId === deliveryId && r.status !== 'rejected')
    .flatMap((r) => r.items ?? [])
    .forEach((i) => returned.set(i.variantId, (returned.get(i.variantId) ?? 0) + i.qty));

  // Đợt «Trọn đơn» checkout (items rỗng) = giao cả đơn → lấy đủ dòng đơn.
  const rawItems = delivery.items ?? [];
  const items =
    rawItems.length > 0
      ? rawItems
      : db.orderLines
          .filter((l) => l.orderId === delivery.orderId)
          .map((l) => ({ orderLineId: l.id, qtyKhay: l.qtyKhay }));

  const byVariant = new Map<number, { maxQty: number; unitPrice: number }>();
  for (const item of items) {
    const line = db.orderLines.find((l) => l.id === item.orderLineId);
    if (!line) continue;
    const remain = item.qtyKhay - (returned.get(line.variantId) ?? 0);
    if (remain <= 0) continue;
    const cur = byVariant.get(line.variantId);
    if (cur) cur.maxQty += remain;
    else byVariant.set(line.variantId, { maxQty: remain, unitPrice: line.unitPrice });
  }
  return [...byVariant.entries()].map(([variantId, v]) => {
    const label = variantLabel(variantId);
    return { variantId, sku: label.sku, productName: label.productName, packLabel: label.packLabel, unitPrice: v.unitPrice, maxQty: v.maxQty };
  });
}

function canReceiveBackFromFailedDelivery(deliveryId: number) {
  const delivery = db.deliveries.find((d) => d.id === deliveryId);
  if (!delivery || delivery.state !== 'failed') return false;
  const siblings = db.deliveries.filter((d) => d.orderId === delivery.orderId).sort((a, b) => a.id - b.id);
  if (siblings.some((d) => d.state === 'ready' || d.state === 'going')) return false;
  const latestFailed = [...siblings].reverse().find((d) => d.state === 'failed');
  return latestFailed?.id === deliveryId;
}

mock('GET', '/returns/returnable-orders', ({ query }) => {
  const deliveryId = query.deliveryId != null && query.deliveryId !== '' ? Number(query.deliveryId) : null;
  if (deliveryId != null) {
    const delivery = db.deliveries.find((d) => d.id === deliveryId);
    if (!delivery) fail(404, 'Không tìm thấy đợt giao');
    if (!canReceiveBackFromFailedDelivery(deliveryId)) return [];
    const order = db.orders.find((o) => o.id === delivery.orderId);
    if (!order) return [];
    const lines = returnableLinesForDelivery(deliveryId);
    if (!lines.length) return [];
    return [{ id: order.id, code: order.code, customerName: customerName(order.customerId) ?? 'Khách lẻ', lines }];
  }
  const q = String(query.q ?? '').trim().toLowerCase();
  return db.orders
    .filter((o) => ['delivered', 'completed', 'partial'].includes(o.state))
    .sort((a, b) => b.placedAt.localeCompare(a.placedAt))
    .map((o) => ({ id: o.id, code: o.code, customerName: customerName(o.customerId) ?? 'Khách lẻ', lines: returnableLines(o.id) }))
    .filter((o) => o.lines.length > 0)
    .filter((o) => !q || matches(q, o.code, o.customerName))
    .slice(0, 100);
});

mock('GET', '/returns', ({ query }) => {
  const rows = db.returns.map(toItem).filter((r) => matches(query.q, r.code, r.orderCode, r.customerName)).filter((r) => !query.status || r.status === query.status).sort((a, b) => b.createdAt.localeCompare(a.createdAt));
  return paginate(rows, query);
});

mock('POST', '/returns', ({ body, userId }) => {
  const order = db.orders.find((o) => o.id === body.orderId);
  if (!order) fail(400, 'Vui lòng chọn đơn hàng');
  const deliveryId = body.deliveryId != null ? Number(body.deliveryId) : null;
  const lines = deliveryId != null ? returnableLinesForDelivery(deliveryId) : returnableLines(order.id);
  if (deliveryId != null) {
    const delivery = db.deliveries.find((d) => d.id === deliveryId);
    if (!delivery) fail(400, 'Không tìm thấy đợt giao');
    if (delivery.orderId !== order.id) fail(400, 'Đợt giao không thuộc đơn đã chọn');
    if (delivery.state !== 'failed') fail(409, 'Chỉ nhận hàng về từ đợt giao thất bại');
    const siblings = db.deliveries.filter((d) => d.orderId === order.id).sort((a, b) => a.id - b.id);
    if (siblings.some((d) => d.state === 'ready' || d.state === 'going')) {
      fail(409, 'Đơn đang có chuyến giao lại — không nhận về từ chuyến cũ');
    }
    const latestFailed = [...siblings].reverse().find((d) => d.state === 'failed');
    if (!latestFailed || latestFailed.id !== deliveryId) {
      fail(409, 'Chỉ nhận về từ chuyến giao thất bại gần nhất');
    }
  } else if (!['delivered', 'completed', 'partial'].includes(order.state)) {
    fail(409, 'Chỉ trả hàng khi đơn đã giao / giao một phần / hoàn tất');
  }
  const items = body.items.filter((i: { qty: number }) => i.qty > 0).map((i: { variantId: number; qty: number }) => {
    const line = lines.find((l) => l.variantId === i.variantId);
    if (!line || i.qty > line.maxQty) fail(409, 'Số lượng trả vượt quá số đã mua');
    return { variantId: i.variantId, lotId: null, qty: i.qty, amount: i.qty * line.unitPrice };
  });
  if (!items.length) fail(400, 'Phiếu trả phải có ít nhất một khay');
  const row = {
    id: nextId(db.returns),
    code: nextCode('TH', db.returns),
    orderId: order.id,
    deliveryId,
    customerId: order.customerId,
    reason: body.reason,
    amount: items.reduce((s: number, i: { amount: number }) => s + i.amount, 0),
    items,
    status: 'pending' as const,
    createdBy: userId,
    createdAt: new Date().toISOString(),
  };
  db.returns.push(row);
  addOrderEvent(
    order.id,
    'return',
    deliveryId == null ? `Tạo phiếu trả ${row.code}` : `Tạo phiếu nhận hàng về ${row.code} (đợt giao #${deliveryId})`,
    userId,
  );
  return toItem(row);
});

mock('GET', '/returns/:id/inspect-defaults', ({ params }) => {
  const row = db.returns.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu trả');
  const lines = (row.items ?? []).map((item) => {
    const out = [...db.ledger]
      .reverse()
      .find((e) => e.variantId === item.variantId && e.refType === 'sales_order_line' && (e.entryType === 'out' || e.entryType === 'hold' || e.entryType === 'release') && e.locationId != null);
    const stock = db.stock.filter((s) => s.variantId === item.variantId).sort((a, b) => b.lotId - a.lotId)[0];
    const locationId = out?.locationId ?? stock?.locationId ?? null;
    const loc = locationId == null ? null : db.locations.find((l) => l.id === locationId);
    const label = loc ? [locationCode(loc.id), loc.zone].filter(Boolean).join(' · ') : null;
    return {
      variantId: item.variantId,
      lotId: item.lotId ?? out?.lotId ?? stock?.lotId ?? null,
      shippedLocationId: locationId,
      shippedLocationLabel: label,
      quarantineLocationId: null,
      quarantineLocationLabel: null,
    };
  });
  return {
    quarantineLocationId: null,
    quarantineLabel: null,
    lines,
  };
});

const ALLOWED: Record<string, string[]> = {
  pending: ['received', 'discarded', 'rejected'],
  received: ['refunded'],
  discarded: ['refunded'],
};

function applyStockIn(variantId: number, locationId: number | null, qty: number, refId: number, note: string, userId: number | null) {
  let stock = locationId != null
    ? db.stock.filter((s) => s.variantId === variantId && s.locationId === locationId).sort((a, b) => b.lotId - a.lotId)[0]
    : undefined;
  if (!stock) stock = db.stock.filter((s) => s.variantId === variantId).sort((a, b) => b.lotId - a.lotId)[0];
  if (!stock) return;
  stock.qtyAvailable += qty;
  appendLedger({
    variantId,
    lotId: stock.lotId,
    locationId: stock.locationId,
    toLocationId: null,
    entryType: 'return',
    qtyDelta: qty,
    balanceAfter: stock.qtyAvailable,
    refType: 'sales_return',
    refId,
    note,
    createdBy: userId,
  });
}

mock('PATCH', '/returns/:id/status', ({ params, body, userId }) => {
  const row = db.returns.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu trả');
  if (!ALLOWED[row.status]?.includes(body.status)) fail(409, 'Không thể chuyển sang trạng thái này');
  row.status = body.status;
  if (body.status === 'received') {
    const inspections = Array.isArray(body.inspections) ? body.inspections : null;
    if (inspections?.length) {
      const remaining = new Map<number, number>();
      row.items?.forEach((item) => remaining.set(item.variantId, (remaining.get(item.variantId) ?? 0) + item.qty));
      for (const line of inspections) {
        if (line.qty <= 0) continue;
        const left = remaining.get(line.variantId) ?? 0;
        if (line.qty > left) fail(409, 'Số lượng nhận vượt quá phiếu trả');
        remaining.set(line.variantId, left - line.qty);
        applyStockIn(
          line.variantId,
          line.locationId ?? null,
          line.qty,
          row.id,
          `Nhập lại hàng trả — ${row.code}`,
          userId,
        );
      }
      if ([...remaining.values()].some((q) => q > 0)) fail(400, 'Chưa nhận đủ số lượng trên phiếu trả');
    } else {
      row.items?.forEach((item) => {
        applyStockIn(item.variantId, null, item.qty, row.id, `Nhập lại hàng trả — ${row.code}`, userId);
      });
    }
  }
  // discarded: không cộng tồn (đã OUT) — mock không mô phỏng trừ HOLD.
  if (body.status === 'refunded') {
    const actor = db.users.find((u) => u.id === userId);
    const role = db.roles.find((r) => r.id === actor?.roleId);
    if (!role?.permissions.includes('approve')) fail(403, 'Chỉ Chủ cửa hàng / Admin được ghi nhận hoàn tiền');
    const proof = typeof body.refundProofUrl === 'string' ? body.refundProofUrl.trim() : '';
    if (!proof) fail(400, 'Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền');
    const order = db.orders.find((o) => o.id === row.orderId);
    const slipAmt = Number(row.amount) || 0;
    if (!(slipAmt > 0)) fail(400, 'Giá trị phiếu trả phải lớn hơn 0');
    const paidIn = db.payments
      .filter((p) => p.orderId === row.orderId && p.direction === 'in' && p.status === 'success')
      .reduce((s, p) => s + Number(p.amount), 0);
    const paidOut = db.payments
      .filter((p) => p.orderId === row.orderId && p.direction === 'refund' && p.status === 'success')
      .reduce((s, p) => s + Number(p.amount), 0);
    const net = Math.max(0, paidIn - paidOut);
    let refundAmt =
      body.refundAmount != null && Number.isFinite(Number(body.refundAmount))
        ? Number(body.refundAmount)
        : slipAmt;
    if (row.deliveryId != null && (body.refundAmount == null || !Number.isFinite(Number(body.refundAmount)))) {
      const delivery = db.deliveries.find((d) => d.id === row.deliveryId);
      const isCarrier = delivery?.shipperType === 'carrier';
      if (isCarrier) fail(400, 'Vui lòng nhập số tiền hoàn thực tế cho đơn xe khách');
      const base = Math.min(slipAmt, Number(order?.subtotal ?? slipAmt));
      refundAmt = Math.round((base * 70) / 100);
    }
    if (!(refundAmt > 0)) fail(400, 'Số tiền hoàn phải lớn hơn 0');
    if (net > 0 && refundAmt > net + 0.001) fail(400, `Số tiền hoàn không được vượt số đã thu còn lại (${net}₫)`);
    row.refundProofUrl = proof;
    (row as { refundedAmount?: number; refundNote?: string | null }).refundedAmount = refundAmt;
    if (typeof body.refundNote === 'string' && body.refundNote.trim()) {
      (row as { refundNote?: string | null }).refundNote = body.refundNote.trim();
    }
    {
      const id = nextId(db.payments);
      db.payments.push({ id, code: nextCode('TT', db.payments), orderId: row.orderId, customerId: row.customerId, method: order?.paymentMethod === 'bank_transfer' ? 'bank_transfer' : 'cash', direction: 'refund', amount: refundAmt, status: 'success', reference: row.code, gateway: null, payosOrderCode: null, checkoutUrl: null, paidAt: new Date().toISOString(), receivedBy: userId, note: `Hoàn tiền ${row.code} (ghi nhận thủ công)` });
    }
  }
  if (row.orderId) {
    const label =
      body.status === 'received' ? 'đã nhận hàng'
        : body.status === 'discarded' ? 'đã bỏ hàng (không nhập tồn)'
          : body.status === 'refunded' ? 'đã hoàn tiền'
            : 'đã hủy';
    addOrderEvent(row.orderId, 'return', `Phiếu trả ${row.code}: ${label}`, userId);
  }
  // Nhận về / bỏ hàng từ giao thất bại → đóng đơn (giống BE).
  if ((body.status === 'received' || body.status === 'discarded') && row.deliveryId != null && row.orderId) {
    const order = db.orders.find((o) => o.id === row.orderId);
    if (order && order.state !== 'cancelled' && order.state !== 'completed' && order.state !== 'expired') {
      const hadPaid = order.paymentStatus === 'paid' || order.paymentStatus === 'partial';
      order.allocationStatus = 'none';
      order.holdExpiresAt = null;
      db.orderLines.filter((l) => l.orderId === order.id).forEach((l) => { l.outstandingQty = 0; });
      order.state = 'cancelled';
      order.paymentStatus = hadPaid ? 'refund_pending' : 'unpaid';
      addOrderEvent(
        order.id,
        'cancelled',
        hadPaid
          ? `Hủy sau ${body.status === 'received' ? 'nhận hàng về' : 'bỏ hàng'} phiếu ${row.code} (đã thu tiền — chờ hoàn tiền)`
          : `Hủy sau ${body.status === 'received' ? 'nhận hàng về' : 'bỏ hàng'} phiếu ${row.code}`,
        userId,
      );
    }
  }
  audit(userId, 'update', 'sales_return', row.id, { status: body.status });
});

mock('PATCH', '/returns/:id/refund-proof', ({ params, body, userId }) => {
  const row = db.returns.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy phiếu trả');
  if (row.status !== 'refunded') fail(409, 'Chỉ đính kèm bill khi phiếu đã hoàn tiền');
  const actor = db.users.find((u) => u.id === userId);
  const role = db.roles.find((r) => r.id === actor?.roleId);
  if (!role?.permissions.includes('approve')) fail(403, 'Chỉ Chủ cửa hàng / Admin được đính kèm minh chứng hoàn tiền');
  const proof = typeof body.refundProofUrl === 'string' ? body.refundProofUrl.trim() : '';
  if (!proof) fail(400, 'Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền');
  row.refundProofUrl = proof;
  audit(userId, 'update', 'sales_return', row.id, { refundProofUrl: proof });
});
