import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import { isFractionBelowOne } from './fraction';
import { db, nextId } from '@/shared/mock/db';
import { audit, userName } from '@/shared/mock/services';

const publicUser = ({ password: _password, ...u }: (typeof db.users)[number]) => ({ ...u, roleName: db.roles.find((r) => r.id === u.roleId)?.name ?? null });

function checkUnique(body: any, id: number | null) {
  const username = String(body.username ?? '').trim().toLowerCase();
  if (!username) fail(400, 'Vui lòng nhập tên đăng nhập');
  if (db.users.some((u) => u.username === username && u.id !== id)) fail(409, `Tên đăng nhập ${username} đã tồn tại`);
  if (body.email && db.users.some((u) => u.email === body.email && u.id !== id)) fail(409, `Email ${body.email} đã tồn tại`);
  return username;
}

mock('GET', '/admin/users', ({ query }) => {
  const rows = db.users.filter((u) => matches(query.q, u.fullName, u.username, u.email, u.employeeCode)).filter((u) => !query.roleId || u.roleId === Number(query.roleId));
  return paginate(rows.map(publicUser), query);
});

mock('POST', '/admin/users', ({ body, userId }) => {
  const now = new Date().toISOString();
  const id = nextId(db.users);
  let employeeCode = String(body.employeeCode ?? '').trim() || null;
  if (!employeeCode) {
    const max = db.users.reduce((m, u) => {
      const match = /^NV-(\d{3})$/.exec(u.employeeCode ?? '');
      return match ? Math.max(m, Number(match[1])) : m;
    }, 0);
    employeeCode = `NV-${String(max + 1).padStart(3, '0')}`;
  }
  const row = { ...body, username: checkUnique(body, null), employeeCode, id, avatarUrl: null, userType: 'staff' as const, hiredAt: null, lastLoginAt: null, createdAt: now, updatedAt: now, password: body.password };
  db.users.push(row);
  audit(userId, 'create', 'app_user', row.id);
  return publicUser(row);
});

mock('PUT', '/admin/users/:id', ({ params, body, userId }) => {
  const row = db.users.find((u) => u.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy người dùng');
  if (row.id === userId && (!body.isActive || body.roleId !== row.roleId)) fail(409, 'Không thể tự khóa hoặc đổi vai trò của chính mình');
  const { password, ...rest } = body;
  Object.assign(row, rest, { username: checkUnique(body, row.id), updatedAt: new Date().toISOString() });
  if (password != null && String(password).trim()) {
    if (String(password).trim().length < 8) fail(400, 'Mật khẩu phải từ 8 ký tự');
    row.password = String(password).trim();
  }
  audit(userId, 'update', 'app_user', row.id);
  return publicUser(row);
});

mock('GET', '/admin/roles', () => db.roles.filter((r) => r.code !== 'customer'));

mock('PUT', '/admin/roles/:id', ({ params, body, userId }) => {
  const role = db.roles.find((r) => r.id === Number(params.id));
  if (!role) fail(404, 'Không tìm thấy vai trò');
  if (role.code === 'admin' && !body.permissions.includes('admin')) fail(409, 'Vai trò Quản trị phải giữ quyền quản trị');
  role.permissions = body.permissions;
  audit(userId, 'update', 'app_role', role.id, { permissions: body.permissions });
});

const MIN_SHELF_LIFE_KEY = 'raw_receipt_min_shelf_life';
const TOLERANCE_KEY = /^raw_receipt_tolerance_/;

mock('GET', '/admin/config', () => db.config);

mock('PUT', '/admin/config/:key', ({ params, body, userId }) => {
  const row = db.config.find((c) => c.key === params.key);
  if (!row) fail(404, 'Không tìm thấy cấu hình');
  if (row.valueType === 'int' && (!/^\d+$/.test(String(body.value)))) fail(400, 'Giá trị phải là số nguyên không âm');
  if (TOLERANCE_KEY.test(row.key) && Number(body.value) > 10) fail(400, 'Mức lệch cho phép phải từ 0 đến 10%');
  if (row.key === 'raw_receipt_max_late_days' && Number(body.value) > 30) fail(400, 'Số ngày được trễ phải từ 0 đến 30');
  if (row.key === MIN_SHELF_LIFE_KEY && !isFractionBelowOne(String(body.value))) fail(400, 'Hạn dùng tối thiểu phải là phân số nhỏ hơn 1, ví dụ 1/3');
  row.value = row.key === MIN_SHELF_LIFE_KEY ? String(body.value).replace(/ /g, '') : String(body.value);
  row.updatedBy = userId;
  row.updatedAt = new Date().toISOString();
  audit(userId, 'update', 'app_config', null, { key: row.key, value: row.value });
  // Bậc nhà xe: «Đến km» = Giao xa nhất (giữ fee = cước tham chiếu đã config)
  if (params.key === 'max_delivery_km' && db.deliveryFeeRules) {
    const maxKm = Number(row.value);
    if (Number.isFinite(maxKm) && maxKm > 0) {
      for (const rule of db.deliveryFeeRules) {
        if (rule.handler === 'bus' || rule.customerPaysCarrier) {
          rule.toKm = maxKm;
          rule.perKmOver = 0;
          rule.handler = 'bus';
          rule.customerPaysCarrier = true;
        }
      }
    }
  }
});

mock('GET', '/shipping/fee-rules/reference', () => {
  if (!db.deliveryFeeRules) db.deliveryFeeRules = [];
  return db.deliveryFeeRules
    .filter((r) => r.active !== false)
    .slice()
    .sort((a, b) => (a.sortOrder - b.sortOrder) || (a.id - b.id));
});

mock('GET', '/shipping/fee-rules', () => {
  if (!db.deliveryFeeRules) db.deliveryFeeRules = [];
  const maxRaw = db.config.find((c) => c.key === 'max_delivery_km')?.value?.trim();
  const maxKm = Number(maxRaw);
  const handoffRaw = db.config.find((c) => c.key === 'bus_handoff_km')?.value?.trim();
  const handoff = Number(handoffRaw);
  const handoffKm = Number.isFinite(handoff) && handoff > 0 ? handoff : 30;
  if (Number.isFinite(maxKm) && maxKm > 0) {
    for (const rule of db.deliveryFeeRules) {
      const from = Number(rule.fromKm) || 0;
      if (from >= handoffKm || rule.handler === 'bus' || rule.customerPaysCarrier) {
        rule.fromKm = from >= handoffKm ? from : handoffKm;
        rule.toKm = maxKm;
        // Giữ fee đã config (cước tham chiếu); chỉ chuẩn hóa handler / toKm.
        if (rule.fee == null) rule.fee = 0;
        rule.perKmOver = 0;
        rule.handler = 'bus';
        rule.customerPaysCarrier = true;
        if (!rule.note) rule.note = 'Người nhận trả cước thẳng cho nhà xe khi nhận hàng.';
      }
    }
  }
  return [...db.deliveryFeeRules].sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id);
});

mock('POST', '/shipping/fee-rules', ({ body }) => {
  if (!db.deliveryFeeRules) db.deliveryFeeRules = [];
  const handler = body.handler === 'bus' ? 'bus' : 'shop';
  const pays = handler === 'bus' || Boolean(body.customerPaysCarrier);
  const row = {
    id: nextId(db.deliveryFeeRules),
    fromKm: Number(body.fromKm) || 0,
    toKm: body.toKm == null || body.toKm === '' ? null : Number(body.toKm),
    fee: Number(body.fee) || 0,
    perKmOver: pays ? 0 : Number(body.perKmOver) || 0,
    handler: pays ? 'bus' as const : 'shop' as const,
    customerPaysCarrier: pays,
    note: body.note ? String(body.note) : null,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || 0,
  };
  db.deliveryFeeRules.push(row);
  return row;
});

mock('PUT', '/shipping/fee-rules/:id', ({ params, body }) => {
  if (!db.deliveryFeeRules) db.deliveryFeeRules = [];
  const row = db.deliveryFeeRules.find((r) => r.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy bậc phí');
  const handler = body.handler === 'bus' ? 'bus' : 'shop';
  const pays = handler === 'bus' || Boolean(body.customerPaysCarrier);
  Object.assign(row, {
    fromKm: Number(body.fromKm) || 0,
    toKm: body.toKm == null || body.toKm === '' ? null : Number(body.toKm),
    fee: Number(body.fee) || 0,
    perKmOver: pays ? 0 : Number(body.perKmOver) || 0,
    handler: pays ? 'bus' : 'shop',
    customerPaysCarrier: pays,
    note: body.note ? String(body.note) : null,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || 0,
  });
  return row;
});

mock('DELETE', '/shipping/fee-rules/:id', ({ params }) => {
  if (!db.deliveryFeeRules) db.deliveryFeeRules = [];
  const idx = db.deliveryFeeRules.findIndex((r) => r.id === Number(params.id));
  if (idx < 0) fail(404, 'Không tìm thấy bậc phí');
  db.deliveryFeeRules.splice(idx, 1);
});

function carrierDisplayName(row: { name: string; route: string | null }) {
  const name = String(row.name ?? '').trim();
  const route = row.route?.trim();
  return route ? `${name} (${route})` : name;
}

function ensureStops() {
  if (!db.shippingCarrierStops) db.shippingCarrierStops = [];
}

function stopsOf(carrierId: number) {
  ensureStops();
  return db.shippingCarrierStops
    .filter((s) => s.carrierId === carrierId)
    .sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id);
}

function toCarrierResponse(row: (typeof db.shippingCarriers)[number]) {
  return { ...row, displayName: carrierDisplayName(row), stops: stopsOf(row.id), drivers: driversOf(row.id), hasDeliveries: carrierHasDeliveries(row) };
}

function carrierHasDeliveries(row: (typeof db.shippingCarriers)[number]) {
  const stopIds = new Set(stopsOf(row.id).map((s) => s.id));
  return db.deliveries.some(
    (d) =>
      d.shipperType === 'carrier'
      && ((d.carrierStopId != null && stopIds.has(d.carrierStopId)) || d.shipperName === carrierDisplayName(row)),
  );
}

function driversOf(carrierId: number) {
  if (!db.shippingCarrierDrivers) db.shippingCarrierDrivers = [];
  return db.shippingCarrierDrivers.filter((d) => d.carrierId === carrierId);
}

function driverInput(carrierId: number, body: Record<string, unknown>, selfId?: number) {
  const name = String(body.name ?? '').trim();
  const phone = String(body.phone ?? '').replace(/[\s.()-]/g, '').replace(/^\+84/, '0');
  if (!name) fail(400, 'Vui lòng nhập tên tài xế');
  if (!/^0[3-9]\d{8}$/.test(phone)) fail(400, 'Số điện thoại tài xế phải là số di động 10 số (đầu 03–09)');
  const dup = driversOf(carrierId).find((d) => d.phone === phone && d.id !== selfId);
  if (dup) fail(409, `Số ${phone} đã có trong nhà xe này (tài xế ${dup.name})`);
  return { name, phone, licensePlate: String(body.licensePlate ?? '').trim().toUpperCase() || null };
}

function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number) {
  const toRad = (d: number) => (d * Math.PI) / 180;
  const R = 6371;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) ** 2
    + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) ** 2;
  return Math.round(R * 2 * Math.asin(Math.sqrt(a)) * 100) / 100;
}

mock('GET', '/shipping/carriers', ({ query }) => {
  if (!db.shippingCarriers) db.shippingCarriers = [];
  const activeOnly = String(query.activeOnly ?? 'true') !== 'false';
  const rows = db.shippingCarriers
    .filter((c) => !activeOnly || c.active)
    .sort((a, b) => a.sortOrder - b.sortOrder || a.id - b.id);
  return rows.map(toCarrierResponse);
});

mock('GET', '/shipping/carriers/suggest-for-delivery', ({ query }) => {
  const deliveryId = Number(query.deliveryId);
  const delivery = db.deliveries.find((d) => d.id === deliveryId);
  if (!delivery) fail(404, 'Không tìm thấy đợt giao');
  const order = db.orders.find((o) => o.id === delivery.orderId);
  const addr = order?.shipAddressId != null
    ? db.addresses.find((a) => a.id === order.shipAddressId)
    : null;
  const lat = addr?.latitude;
  const lng = addr?.longitude;
  if (lat == null || lng == null) return [];
  if (!db.shippingCarriers) db.shippingCarriers = [];
  ensureStops();
  const best = new Map<number, {
    carrierId: number;
    displayName: string;
    phone: string | null;
    stopId: number;
    stopName: string;
    stopAddress: string;
    distanceKm: number;
  }>();
  for (const stop of db.shippingCarrierStops.filter((s) => s.active)) {
    const carrier = db.shippingCarriers.find((c) => c.id === stop.carrierId && c.active);
    if (!carrier) continue;
    const km = haversineKm(Number(lat), Number(lng), stop.latitude, stop.longitude);
    const cur = best.get(carrier.id);
    if (!cur || km < cur.distanceKm) {
      best.set(carrier.id, {
        carrierId: carrier.id,
        displayName: carrierDisplayName(carrier),
        phone: carrier.phone,
        stopId: stop.id,
        stopName: stop.name,
        stopAddress: stop.addressText,
        distanceKm: km,
      });
    }
  }
  return [...best.values()].sort((a, b) => a.distanceKm - b.distanceKm || a.carrierId - b.carrierId);
});

mock('POST', '/shipping/carriers', ({ body }) => {
  if (!db.shippingCarriers) db.shippingCarriers = [];
  const name = String(body.name ?? '').trim();
  if (!name) fail(400, 'Tên nhà xe bắt buộc');
  const row = {
    id: nextId(db.shippingCarriers),
    name,
    route: body.route ? String(body.route).trim() || null : null,
    phone: body.phone ? String(body.phone).trim() || null : null,
    note: body.note ? String(body.note).trim() || null : null,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || db.shippingCarriers.length * 10 + 10,
  };
  db.shippingCarriers.push(row);
  return toCarrierResponse(row);
});

mock('PUT', '/shipping/carriers/:id', ({ params, body }) => {
  if (!db.shippingCarriers) db.shippingCarriers = [];
  const row = db.shippingCarriers.find((c) => c.id === Number(params.id));
  if (!row) fail(404, 'Không tìm thấy nhà xe');
  const name = String(body.name ?? '').trim();
  if (!name) fail(400, 'Tên nhà xe bắt buộc');
  Object.assign(row, {
    name,
    route: body.route ? String(body.route).trim() || null : null,
    phone: body.phone ? String(body.phone).trim() || null : null,
    note: body.note ? String(body.note).trim() || null : null,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || row.sortOrder,
  });
  return toCarrierResponse(row);
});

mock('DELETE', '/shipping/carriers/:id', ({ params }) => {
  if (!db.shippingCarriers) db.shippingCarriers = [];
  ensureStops();
  const idx = db.shippingCarriers.findIndex((c) => c.id === Number(params.id));
  if (idx < 0) fail(404, 'Không tìm thấy nhà xe');
  if (carrierHasDeliveries(db.shippingCarriers[idx])) fail(409, 'Nhà xe đã có chuyến giao, bạn chuyển sang Ngừng dùng nhé');
  const carrierId = db.shippingCarriers[idx].id;
  db.shippingCarriers.splice(idx, 1);
  db.shippingCarrierStops = db.shippingCarrierStops.filter((s) => s.carrierId !== carrierId);
  db.shippingCarrierDrivers = (db.shippingCarrierDrivers ?? []).filter((d) => d.carrierId !== carrierId);
});

mock('GET', '/shipping/carriers/:id/stops', ({ params }) => {
  const carrierId = Number(params.id);
  if (!db.shippingCarriers?.some((c) => c.id === carrierId)) fail(404, 'Không tìm thấy nhà xe');
  return stopsOf(carrierId);
});

mock('POST', '/shipping/carriers/:id/stops', ({ params, body }) => {
  const carrierId = Number(params.id);
  if (!db.shippingCarriers?.some((c) => c.id === carrierId)) fail(404, 'Không tìm thấy nhà xe');
  ensureStops();
  const name = String(body.name ?? '').trim();
  const addressText = String(body.addressText ?? '').trim();
  const latitude = Number(body.latitude);
  const longitude = Number(body.longitude);
  if (!name) fail(400, 'Tên điểm dừng bắt buộc');
  if (!addressText) fail(400, 'Địa chỉ điểm dừng bắt buộc');
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) fail(400, 'Điểm dừng cần tọa độ (lat/lng)');
  const row = {
    id: nextId(db.shippingCarrierStops),
    carrierId,
    name,
    addressText,
    latitude,
    longitude,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || stopsOf(carrierId).length * 10 + 10,
  };
  db.shippingCarrierStops.push(row);
  return row;
});

mock('PUT', '/shipping/carriers/:id/stops/:stopId', ({ params, body }) => {
  const carrierId = Number(params.id);
  const stopId = Number(params.stopId);
  ensureStops();
  const row = db.shippingCarrierStops.find((s) => s.id === stopId && s.carrierId === carrierId);
  if (!row) fail(404, 'Không tìm thấy điểm dừng');
  const name = String(body.name ?? '').trim();
  const addressText = String(body.addressText ?? '').trim();
  const latitude = Number(body.latitude);
  const longitude = Number(body.longitude);
  if (!name) fail(400, 'Tên điểm dừng bắt buộc');
  if (!addressText) fail(400, 'Địa chỉ điểm dừng bắt buộc');
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) fail(400, 'Điểm dừng cần tọa độ (lat/lng)');
  Object.assign(row, {
    name,
    addressText,
    latitude,
    longitude,
    active: body.active !== false,
    sortOrder: Number(body.sortOrder) || row.sortOrder,
  });
  return row;
});

mock('DELETE', '/shipping/carriers/:id/stops/:stopId', ({ params }) => {
  const carrierId = Number(params.id);
  const stopId = Number(params.stopId);
  ensureStops();
  const idx = db.shippingCarrierStops.findIndex((s) => s.id === stopId && s.carrierId === carrierId);
  if (idx < 0) fail(404, 'Không tìm thấy điểm dừng');
  db.shippingCarrierStops.splice(idx, 1);
});

mock('GET', '/shipping/carriers/:id/drivers', ({ params }) => {
  const carrierId = Number(params.id);
  if (!db.shippingCarriers?.some((c) => c.id === carrierId)) fail(404, 'Không tìm thấy nhà xe');
  return driversOf(carrierId);
});

mock('POST', '/shipping/carriers/:id/drivers', ({ params, body }) => {
  const carrierId = Number(params.id);
  if (!db.shippingCarriers?.some((c) => c.id === carrierId)) fail(404, 'Không tìm thấy nhà xe');
  const input = driverInput(carrierId, body);
  const row = { id: nextId(db.shippingCarrierDrivers), carrierId, ...input };
  db.shippingCarrierDrivers.push(row);
  return row;
});

mock('PUT', '/shipping/carriers/:id/drivers/:driverId', ({ params, body }) => {
  const carrierId = Number(params.id);
  const row = driversOf(carrierId).find((d) => d.id === Number(params.driverId));
  if (!row) fail(404, 'Không tìm thấy tài xế');
  return Object.assign(row, driverInput(carrierId, body, row.id));
});

mock('DELETE', '/shipping/carriers/:id/drivers/:driverId', ({ params }) => {
  const row = driversOf(Number(params.id)).find((d) => d.id === Number(params.driverId));
  if (!row) fail(404, 'Không tìm thấy tài xế');
  db.shippingCarrierDrivers.splice(db.shippingCarrierDrivers.indexOf(row), 1);
});

mock('GET', '/shipping/staff-options', () => {
  // Chỉ role nhân viên (sales / warehouse) — không admin / owner.
  const staffRoleIds = new Set(
    db.roles.filter((r) => r.code === 'sales' || r.code === 'warehouse').map((r) => r.id),
  );
  return db.users
    .filter((u) => u.isActive && u.roleId != null && staffRoleIds.has(u.roleId))
    .sort((a, b) => a.fullName.localeCompare(b.fullName, 'vi'))
    .map((u) => ({ id: u.id, fullName: u.fullName, employeeCode: u.employeeCode }));
});

mock('GET', '/admin/audit-log', ({ query }) => {
  const day = (iso: string) => iso.slice(0, 10);
  const codeOf = (type: string | null, id: number | null, detail: unknown) => {
    const fromDetail =
      detail && typeof detail === 'object'
        ? String((detail as { code?: string; orderCode?: string }).code ?? (detail as { orderCode?: string }).orderCode ?? '').trim()
        : '';
    if (fromDetail) return fromDetail;
    if (id == null || !type) return null;
    if (type === 'goods_receipt') return db.receipts.find((r) => r.id === id)?.code ?? null;
    if (type === 'sales_order') return db.orders.find((o) => o.id === id)?.code ?? null;
    if (type === 'quote') return db.quotes.find((q) => q.id === id)?.code ?? null;
    return null;
  };
  const rows = db.auditLog
    .map((a) => ({
      ...a,
      userName: userName(a.userId),
      entityCode: codeOf(a.entityType, a.entityId, a.detail),
    }))
    .filter((a) => matches(query.q, a.userName, a.entityType, a.action, a.entityCode))
    .filter((a) => !query.action || a.action === query.action)
    .filter((a) => !query.entityType || a.entityType === query.entityType)
    .filter((a) => !query.dateFrom || day(a.createdAt) >= String(query.dateFrom))
    .filter((a) => !query.dateTo || day(a.createdAt) <= String(query.dateTo))
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt) || b.id - a.id);
  return paginate(rows, query);
});
