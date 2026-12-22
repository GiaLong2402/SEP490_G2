import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { addOrderEvent, audit, customerName, userName } from '@/shared/mock/services';
import type { PaymentReconcileFlag } from '@/shared/domain/enums';
import { toReturnItem } from '@/features/returns/mock';

const toItem = (p: (typeof db.payments)[number]) => {
  const order = db.orders.find((o) => o.id === p.orderId);
  const slip = p.salesReturnId != null ? db.returns.find((r) => r.id === p.salesReturnId) : undefined;
  return {
    ...p,
    proofUrl: p.proofUrl ?? null,
    salesReturnId: p.salesReturnId ?? null,
    salesReturnCode: slip?.code ?? null,
    orderCode: order?.code ?? null,
    customerName: customerName(p.customerId) ?? (p.orderId ? 'Khách lẻ' : null),
    receiverName: userName(p.receivedBy),
    channel: order?.channel ?? null,
    reconcileFlag: (p.reconcileFlag ?? 'none') as PaymentReconcileFlag,
    needsRefund: Boolean(p.needsRefund),
    orderPaymentStatus: order?.paymentStatus ?? null,
  };
};

mock('GET', '/payments', ({ query }) => {
  const rows = db.payments
    .map(toItem)
    .filter((p) => matches(query.q, p.code, p.orderCode, p.customerName, p.reference))
    .filter((p) => !query.method || p.method === query.method)
    .filter((p) => !query.direction || p.direction === query.direction)
    .filter((p) => !query.status || p.status === query.status)
    .filter((p) => !query.channel || p.channel === query.channel)
    .filter((p) => !query.orderId || String(p.orderId) === String(query.orderId))
    .filter((p) => !query.reconcileFlag || p.reconcileFlag === query.reconcileFlag)
    .sort((a, b) => (query.sort === 'asc' ? a.id - b.id : b.id - a.id));
  return paginate(rows, query);
});

mock('POST', '/payments', ({ body, userId }) => {
  const amount = Number(body.amount);
  if (!(amount > 0)) fail(400, 'Số tiền phải lớn hơn 0');
  const order = db.orders.find((o) => o.id === body.orderId);
  if (!order) fail(400, 'Vui lòng chọn đơn hàng cần thu');
  const customer = db.customers.find((c) => c.id === order.customerId);
  if (order.state === 'cancelled') fail(409, 'Đơn đã hủy');
  const paidBefore = db.payments.filter((p) => p.orderId === order.id && p.status === 'success').reduce((s, p) => s + (p.direction === 'in' ? p.amount : -p.amount), 0);
  const outstanding = order.total - paidBefore;
  if (outstanding <= 0) fail(409, 'Đơn đã thu đủ');
  if (amount !== outstanding) fail(409, `Phải thu đủ phần còn lại của đơn (${outstanding})`);
  const id = nextId(db.payments);
  const row = {
    id,
    code: nextCode('TT', db.payments),
    orderId: order.id,
    customerId: customer?.id ?? null,
    method: body.method,
    direction: 'in' as const,
    amount,
    status: 'success' as const,
    reference: body.reference,
    gateway: body.method === 'payos' ? 'payos' : body.method === 'cash' ? 'cash' : 'bank',
    payosOrderCode: null,
    checkoutUrl: null,
    paidAt: new Date().toISOString(),
    receivedBy: userId,
    note: body.note,
    reconcileFlag: 'none' as const,
    needsRefund: false,
  };
  db.payments.push(row);
  const paid = db.payments.filter((p) => p.orderId === order.id && p.status === 'success').reduce((s, p) => s + (p.direction === 'in' ? p.amount : -p.amount), 0);
  order.paymentStatus = paid >= order.total ? 'paid' : 'partial';
  order.updatedAt = row.paidAt;
  addOrderEvent(order.id, 'payment', `Thu ${amount.toLocaleString('vi-VN')} ₫ (${row.code})`, userId);
  audit(userId, 'create', 'payment', id, { amount });
  return toItem(row);
});

mock('PATCH', '/payments/:id/reconcile', ({ params, body, userId }) => {
  const id = Number(params.id);
  const row = db.payments.find((p) => p.id === id);
  if (!row) fail(404, 'Không tìm thấy giao dịch');
  const flag = String(body?.flag ?? '').toLowerCase();
  if (!['none', 'short', 'over', 'duplicate'].includes(flag)) fail(400, `Cờ đối soát không hợp lệ: ${body?.flag}`);
  row.reconcileFlag = flag as PaymentReconcileFlag;
  audit(userId, 'reconcile', 'payment', id, { reconcileFlag: flag });
  return toItem(row);
});

const netPaidForOrder = (orderId: number) =>
  db.payments
    .filter((p) => p.orderId === orderId && p.status === 'success')
    .reduce((s, p) => s + (p.direction === 'in' ? p.amount : -p.amount), 0);

const OPEN_RETURN = ['pending', 'received', 'discarded'];

/** Giống BE: có returnId → phiếu đó; không → phiếu chưa hoàn (ưu tiên đã nhận / bỏ hàng). */
function resolveRefundTarget(orderId: number, returnId: number | null) {
  if (returnId != null) {
    const row = db.returns.find((r) => r.id === returnId);
    if (!row) fail(404, 'Không tìm thấy phiếu trả');
    if (row.orderId !== orderId) fail(400, 'Phiếu trả không thuộc đơn đã chọn');
    return row;
  }
  const open = db.returns.filter((r) => r.orderId === orderId && OPEN_RETURN.includes(r.status)).sort((a, b) => a.id - b.id);
  return open.find((r) => r.status !== 'pending') ?? open[0] ?? null;
}

function awaitingReceiveBack(orderId: number) {
  const latest = db.deliveries.filter((d) => d.orderId === orderId).sort((a, b) => b.id - a.id)[0];
  if (!latest || latest.state !== 'failed' || !(latest.startedAt || latest.failureReason)) return false;
  return !db.returns.some((r) => r.deliveryId === latest.id && r.status !== 'rejected');
}

function refundBlockReason(orderId: number, target: (typeof db.returns)[number] | null, net: number) {
  if (target) {
    if (target.status === 'refunded') return `Phiếu ${target.code} đã hoàn tiền`;
    if (target.status === 'rejected') return `Phiếu ${target.code} đã hủy`;
    if (target.status === 'pending') return `Phiếu trả ${target.code} chưa nhận hàng / bỏ hàng — xử lý ở trang Hoàn hàng trước khi hoàn`;
  } else if (awaitingReceiveBack(orderId)) {
    return 'Đơn giao thất bại sau khi đã đi giao — tạo phiếu nhận hàng về trước khi hoàn';
  }
  if (!(net > 0)) return 'Đơn không còn số đã thu để hoàn';
  return null;
}

mock('GET', '/payments/refund-context', ({ query }) => {
  const orderId = Number(query.orderId);
  const order = db.orders.find((o) => o.id === orderId);
  if (!order) fail(404, 'Không tìm thấy đơn hàng');
  const returnId = query.returnId != null && query.returnId !== '' ? Number(query.returnId) : null;
  const target = resolveRefundTarget(orderId, returnId);
  const paidIn = db.payments.filter((p) => p.orderId === orderId && p.status === 'success' && p.direction === 'in').reduce((s, p) => s + p.amount, 0);
  const refunded = db.payments.filter((p) => p.orderId === orderId && p.status === 'success' && p.direction === 'refund').reduce((s, p) => s + p.amount, 0);
  const net = paidIn - refunded;
  return {
    orderId,
    orderCode: order.code,
    customerName: customerName(order.customerId) ?? 'Khách lẻ',
    paidIn,
    refunded,
    netPaid: net,
    pendingReturn: target ? toReturnItem(target) : null,
    blockedReason: refundBlockReason(orderId, target, net),
  };
});

mock('PATCH', '/payments/:id/refund-proof', ({ params, body, userId }) => {
  const row = db.payments.find((p) => p.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy giao dịch');
  if (row.direction !== 'refund') fail(409, 'Chỉ đính kèm bill cho giao dịch hoàn tiền');
  const proof = typeof body?.proofUrl === 'string' ? body.proofUrl.trim() : '';
  if (!proof) fail(400, 'Vui lòng đính kèm ảnh bill hoàn tiền');
  row.proofUrl = proof;
  const slip = row.salesReturnId != null ? db.returns.find((r) => r.id === row.salesReturnId) : undefined;
  if (slip) slip.refundProofUrl = proof;
  audit(userId, 'update', 'payment', row.id, { proofUrl: proof });
  return toItem(row);
});

mock('POST', '/payments/refund', ({ body, userId }) => {
  let amount = Number(body.amount);
  if (!['cash', 'bank_transfer'].includes(body.method)) {
    fail(400, 'Phương thức hoàn chỉ hỗ trợ tiền mặt hoặc chuyển khoản');
  }
  const proofUrl = typeof body.proofUrl === 'string' && body.proofUrl.trim() ? body.proofUrl.trim() : null;
  const note = typeof body.note === 'string' && body.note.trim() ? body.note.trim() : null;
  if (body.method === 'bank_transfer' && !proofUrl) fail(400, 'Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền');
  if (body.method === 'cash' && !note) fail(400, 'Hoàn tiền mặt: ghi rõ đã trả cho ai, ở đâu để làm bằng chứng');
  const order = db.orders.find((o) => o.id === body.orderId);
  if (!order) fail(404, 'Không tìm thấy đơn hàng');

  const returnId = body.returnId != null ? Number(body.returnId) : null;
  const slip = resolveRefundTarget(order.id, returnId);
  if (returnId == null && slip) fail(409, `Đơn có phiếu trả ${slip.code} chưa hoàn — hoàn theo phiếu`);
  if (returnId == null && awaitingReceiveBack(order.id)) {
    fail(409, 'Đơn giao thất bại sau khi đã đi giao — tạo phiếu nhận hàng về trước khi hoàn');
  }
  if (slip) {
    const blocked = refundBlockReason(order.id, slip, netPaidForOrder(order.id));
    if (blocked) fail(409, blocked);
    const item = toReturnItem(slip);
    if (item.refundMode === 'full') amount = Math.min(Number(slip.amount), item.netPaid);
    else if (!(amount > 0)) amount = item.suggestedRefundAmount;
  }
  if (!(amount > 0)) fail(400, 'Số tiền phải lớn hơn 0');

  let source = body.sourcePaymentId != null ? db.payments.find((p) => p.id === body.sourcePaymentId) : undefined;
  if (body.sourcePaymentId != null && !source) fail(404, 'Không tìm thấy giao dịch nguồn');
  if (source && source.orderId !== order.id) fail(400, 'Giao dịch nguồn không thuộc đơn hàng');
  if (source && source.direction !== 'in') fail(400, 'Giao dịch nguồn phải là phiếu thu');

  const net = netPaidForOrder(order.id);
  if (!(net > 0)) fail(409, 'Đơn không còn số tiền đã thu để hoàn');
  if (amount > net) fail(409, 'Số tiền hoàn vượt quá phần đã thu còn lại');

  const id = nextId(db.payments);
  const row = {
    id,
    code: nextCode('TT', db.payments),
    orderId: order.id,
    customerId: order.customerId ?? source?.customerId ?? null,
    method: body.method,
    direction: 'refund' as const,
    amount,
    status: 'success' as const,
    reference: slip?.code ?? null,
    gateway: body.method === 'cash' ? 'cash' : 'bank',
    payosOrderCode: null,
    checkoutUrl: null,
    paidAt: new Date().toISOString(),
    receivedBy: userId,
    note: slip ? `Hoàn phiếu trả ${slip.code}${note ? `: ${note}` : ''}` : note,
    reconcileFlag: 'none' as const,
    needsRefund: false,
    proofUrl,
    salesReturnId: slip?.id ?? null,
  };
  db.payments.push(row);
  if (slip) {
    slip.status = 'refunded';
    slip.refundProofUrl = proofUrl;
    slip.refundedAmount = amount;
    slip.refundNote = note;
    addOrderEvent(order.id, 'return', `Phiếu trả ${slip.code}: đã hoàn tiền`, userId);
  }

  const clearFlag = (p: (typeof db.payments)[number]) => {
    if (p.needsRefund) p.needsRefund = false;
  };
  if (source) clearFlag(source);
  else {
    db.payments
      .filter((p) => p.orderId === order.id && p.direction === 'in' && p.status === 'success' && p.needsRefund)
      .forEach(clearFlag);
  }

  const remaining = netPaidForOrder(order.id);
  order.paymentStatus = remaining <= 0 ? 'refunded' : remaining >= order.total ? 'paid' : 'partial';
  order.updatedAt = row.paidAt;
  addOrderEvent(order.id, 'refund', `Hoàn ${amount.toLocaleString('vi-VN')} ₫ (${row.code})`, userId);
  audit(userId, 'refund', 'payment', id, { amount, direction: 'refund', sourcePaymentId: source?.id ?? null });
  return toItem(row);
});
