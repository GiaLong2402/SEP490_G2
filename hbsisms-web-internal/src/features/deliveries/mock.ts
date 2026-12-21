import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { fulfillmentLabels } from '@/shared/domain/enums';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { addOrderEvent, audit, customerName, shipHeld } from '@/shared/mock/services';
import { shipperTypeFor } from './types';

function toItem(d: (typeof db.deliveries)[number]) {
  const order = db.orders.find((o) => o.id === d.orderId);
  const address = db.addresses.find((a) => a.id === d.addressId);
  return {
    ...d,
    orderCode: order?.code ?? '—',
    customerName: customerName(order?.customerId) ?? 'Khách lẻ',
    recipientName: d.recipientName ?? address?.recipientName ?? null,
    recipientPhone: d.recipientPhone ?? address?.phone ?? null,
    addressText: d.addressText ?? (address ? [address.line1, address.ward, address.province || address.district].filter(Boolean).join(', ') : null),
    totalKhay: (d.items ?? []).reduce((sum, i) => sum + i.qtyKhay, 0),
  };
}

/** Cập nhật trạng thái đơn theo tổng số khay đã giao. */
function syncOrderState(orderId: number, userId: number | null) {
  const order = db.orders.find((o) => o.id === orderId);
  if (!order) return;
  const ordered = db.orderLines.filter((l) => l.orderId === orderId).reduce((sum, l) => sum + l.qtyKhay, 0);
  const delivered = db.deliveries.filter((d) => d.orderId === orderId && d.state === 'delivered').flatMap((d) => d.items ?? []).reduce((sum, i) => sum + i.qtyKhay, 0);
  const next = delivered >= ordered ? 'completed' : delivered > 0 ? 'partial' : order.state;
  if (next !== order.state) {
    order.state = next;
    order.updatedAt = new Date().toISOString();
    if (next === 'completed') {
      addOrderEvent(orderId, 'delivered', 'Đã giao đủ hàng', userId);
      addOrderEvent(orderId, 'completed', 'Hoàn tất đơn', userId);
    }
  }
}

const STATE_BOARD_ORDER: Record<string, number> = { ready: 0, going: 1, delivered: 2, failed: 3 };

mock('GET', '/deliveries', ({ query }) => {
  const dateFilter = typeof query.date === 'string' ? query.date.slice(0, 10) : '';
  const rows = db.deliveries
    .map(toItem)
    .filter((d) => matches(query.q, d.code, d.orderCode, d.customerName))
    .filter((d) => !query.state || d.state === query.state)
    .filter((d) => !query.fulfillmentMethod || d.fulfillmentMethod === query.fulfillmentMethod)
    .filter((d) => {
      if (!dateFilter) return true;
      const scheduled = (d.scheduledDate ?? '').slice(0, 10);
      if (scheduled === dateFilter) return true;
      // Chờ giao / Đang giao quá hạn (lịch trước ngày lọc) — khớp BE «Hôm nay gồm cả đợt chờ giao».
      if ((d.state === 'ready' || d.state === 'going') && (!scheduled || scheduled < dateFilter)) return true;
      return false;
    })
    .sort((a, b) => {
      // Lọc theo ngày (vd. Hôm nay): ưu tiên Chờ giao / Đang giao trước lịch sử đã xong.
      if (dateFilter) {
        const byState = (STATE_BOARD_ORDER[a.state] ?? 9) - (STATE_BOARD_ORDER[b.state] ?? 9);
        if (byState !== 0) return byState;
      }
      return query.sort === 'asc' ? a.id - b.id : b.id - a.id;
    });
  return paginate(rows, query);
});

mock('POST', '/deliveries', ({ body, userId }) => {
  const order = db.orders.find((o) => o.id === body.orderId);
  if (!order) fail(404, 'Không tìm thấy đơn hàng');
  const existing = db.deliveries.filter((d) => d.orderId === order.id);
  const active = existing.filter((d) => d.state !== 'failed');
  if (active.length > 0) fail(409, 'Đơn chỉ được giao một lần — đã có chuyến giao');
  const receiveBack = db.returns.some(
    (r) => r.orderId === order.id && r.deliveryId != null && r.status !== 'rejected',
  );
  if (receiveBack) fail(409, 'Đơn đã nhận hàng về kho sau giao thất bại — không tạo giao lại');
  const address = db.addresses.find((a) => a.id === (body.addressId ?? order.shipAddressId));
  const distanceKm = order.distanceKm ?? address?.distanceKm ?? null;
  const handoffRaw = db.config.find((c) => c.key === 'bus_handoff_km')?.value?.trim();
  const handoffKm = Number(handoffRaw);
  const handoff = Number.isFinite(handoffKm) && handoffKm > 0 ? handoffKm : 30;
  const maxAttempts = distanceKm != null && distanceKm > handoff ? 1 : 2;
  const attempt = existing.length + 1;
  if (attempt > maxAttempts) {
    fail(
      409,
      distanceKm != null && distanceKm > handoff
        ? `Đơn gửi nhà xe (> ${handoff} km) chỉ giao một lần — không tạo giao lại`
        : `Đơn trong ${handoff} km chỉ giao tối đa ${maxAttempts} lần`,
    );
  }
  const items = body.items.filter((i: any) => i.qtyKhay > 0);
  if (!items.length) fail(400, 'Giao hàng phải có ít nhất một khay');
  // Một lần giao = đủ toàn bộ khay từng dòng.
  const lines = db.orderLines.filter((l) => l.orderId === order.id);
  lines.forEach((line) => {
    const qty = items.filter((i: any) => i.orderLineId === line.id).reduce((s: number, i: any) => s + i.qtyKhay, 0);
    if (qty !== line.qtyKhay) fail(409, 'Phải giao đủ toàn bộ khay của đơn trong một lần');
  });
  items.forEach((item: any) => {
    const line = db.orderLines.find((l) => l.id === item.orderLineId);
    if (!line || line.orderId !== order.id) fail(400, 'Dòng hàng không thuộc đơn');
  });
  const row = { ...body, items, legLabel: 'Trọn đơn', id: nextId(db.deliveries), code: nextCode('DL', db.deliveries), state: 'ready' as const, startedAt: null, deliveredAt: null };
  db.deliveries.push(row);
  addOrderEvent(order.id, 'delivery', `Tạo giao hàng ${row.legLabel}`, userId);
  return toItem(row);
});

mock('PATCH', '/deliveries/:id', ({ params, body, userId }) => {
  const row = db.deliveries.find((d) => d.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy đợt giao');
  const delivered = row.state === 'delivered';
  if (delivered && body.state) fail(409, 'Đợt giao đã hoàn tất');
  if (body.note) row.note = body.note;
  if (body.shipperType) (row as { shipperType?: string }).shipperType = body.shipperType;
  if (typeof body.shipperName === 'string' && body.shipperName.trim()) {
    const name = body.shipperName.trim();
    (row as { shipperName?: string; carrier?: string | null }).shipperName = name;
    (row as { carrier?: string | null }).carrier = name;
  }
  if (body.actualCost != null && Number.isFinite(Number(body.actualCost))) {
    (row as { actualCost?: number | null }).actualCost = Math.max(0, Number(body.actualCost));
  }
  if (body.failureReason) (row as { failureReason?: string }).failureReason = body.failureReason;
  if (Array.isArray(body.proofImageUrls)) {
    const urls = body.proofImageUrls
      .map((u: unknown) => (typeof u === 'string' ? u.trim() : ''))
      .filter((u: string) => u.startsWith('https://'))
      .slice(0, 5);
    (row as { proofImageUrls?: string[] }).proofImageUrls = urls;
  }
  if (body.state) {
    const order = db.orders.find((o) => o.id === row.orderId);
    if (order && order.state !== 'to_ship' && order.state !== 'partial') {
      fail(409, 'Chỉ được bắt đầu/cập nhật giao khi đơn ở trạng thái Chờ giao hoặc Giao một phần');
    }
    if (body.state === 'delivered' && order) {
      const cod = order.paymentMethod === 'cod' && order.fulfillmentMethod !== 'pickup';
      if (cod && order.paymentStatus !== 'paid') {
        fail(409, 'Đơn COD — cần ghi nhận thanh toán đủ trước khi xác nhận đã giao');
      }
    }
    if (body.state === 'going') {
      const name = String((row as { shipperName?: string }).shipperName ?? '').trim();
      if (row.fulfillmentMethod !== 'pickup' && !name) {
        fail(400, 'Giao tận nơi cần chọn người giao (nhân viên hoặc đơn vị vận chuyển)');
      }
      const shipperType = String((row as { shipperType?: string }).shipperType ?? body.shipperType ?? '');
      const handoffKm = Number(db.config.find((c) => c.key === 'bus_handoff_km')?.value) || 0;
      const required = shipperTypeFor(row.distanceKm, handoffKm);
      if (required && shipperType !== required) {
        fail(400, required === 'carrier' ? `Đơn từ ${handoffKm} km trở lên chỉ gửi nhà xe` : `Đơn dưới ${handoffKm} km chỉ do nhân viên cửa hàng giao`);
      }
      if (shipperType === 'carrier') {
        const stopId = body.carrierStopId != null ? Number(body.carrierStopId) : null;
        if (stopId == null || !Number.isFinite(stopId)) {
          fail(400, 'Vui lòng chọn điểm dừng nhà xe');
        }
        const stop = db.shippingCarrierStops?.find((s) => s.id === stopId && s.active);
        const carrier = stop ? db.shippingCarriers?.find((c) => c.id === stop.carrierId && c.active) : null;
        if (!stop || !carrier) fail(400, 'Điểm dừng hoặc nhà xe không còn hoạt động');
        const driverId = body.carrierDriverId != null ? Number(body.carrierDriverId) : null;
        if (driverId == null) fail(400, 'Vui lòng chọn tài xế');
        const driver = db.shippingCarrierDrivers?.find((x) => x.id === driverId && x.carrierId === carrier.id);
        if (!driver) fail(400, 'Tài xế không còn trong danh sách của nhà xe này');
        Object.assign(row, {
          driverName: driver.name,
          driverPhone: driver.phone,
          driverLicensePlate: driver.licensePlate,
        });
        const displayName = carrier.route?.trim()
          ? `${carrier.name} (${carrier.route.trim()})`
          : carrier.name;
        (row as { shipperName?: string; carrier?: string | null }).shipperName = displayName;
        (row as { carrier?: string | null }).carrier = displayName;
        (row as { carrierPhone?: string | null }).carrierPhone = carrier.phone?.trim() || null;
        (row as { carrierStopId?: number | null }).carrierStopId = stop.id;
        (row as { pickupStopName?: string | null }).pickupStopName = stop.name;
        (row as { pickupStopAddressText?: string | null }).pickupStopAddressText = stop.addressText;
        (row as { pickupStopDistanceKm?: number | null }).pickupStopDistanceKm = null;
      }
    }
    if (body.state === 'delivered') {
      const proofs = (row as { proofImageUrls?: string[] }).proofImageUrls ?? [];
      if (proofs.length === 0 && row.fulfillmentMethod !== 'pickup') fail(400, 'Vui lòng tải ảnh bằng chứng đã giao hàng');
    }
    row.state = body.state;
    if (body.state === 'delivered') {
      row.deliveredAt = new Date().toISOString();
      row.items?.forEach((item) => {
        const line = db.orderLines.find((l) => l.id === item.orderLineId);
        if (line) shipHeld(line.variantId, item.qtyKhay, row.id, userId);
      });
      addOrderEvent(row.orderId, 'delivery', `Đã giao ${row.legLabel}`, userId);
      syncOrderState(row.orderId, userId);
    } else if (body.state === 'failed') {
      addOrderEvent(row.orderId, 'delivery', `Giao thất bại ${row.legLabel}${body.note ? `: ${body.note}` : ''}`, userId);
    } else if (body.state === 'going') {
      const scheduled = row.scheduledDate?.slice(0, 10) ?? null;
      const today = new Date();
      const ymd = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`;
      if (scheduled && scheduled > ymd) {
        fail(409, `Chưa đến ngày giao (${scheduled}) — chưa thể bắt đầu giao`);
      }
      row.startedAt = new Date().toISOString();
      const shipperType = (row as { shipperType?: string }).shipperType;
      const shipperName = (row as { shipperName?: string }).shipperName;
      const who =
        shipperName
          ? ` · ${shipperType === 'carrier' ? 'Nhà xe' : 'Nhân viên'} · ${shipperName}`
          : '';
      addOrderEvent(
        row.orderId,
        'delivery',
        `Bắt đầu giao ${row.legLabel} · ${fulfillmentLabels[row.fulfillmentMethod]}${who}`,
        userId,
      );
    }
    audit(userId, 'update', 'delivery', row.id, { state: body.state });
  } else {
    audit(userId, 'update', 'delivery', row.id, {
      shipperName: (row as { shipperName?: string }).shipperName,
      actualCost: (row as { actualCost?: number | null }).actualCost,
    });
  }
});
