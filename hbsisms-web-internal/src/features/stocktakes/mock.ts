import { fail, matches, mock, paginate } from '@/shared/api/mockServer';
import type { StocktakeCountHistory } from '@/shared/domain/entities';
import { db, nextCode, nextId } from '@/shared/mock/db';
import { audit, createApproval, locationCode, userName, variantLabel } from '@/shared/mock/services';

const MAX_RECOUNT = 2;
const countHistory: StocktakeCountHistory[] = [];

function toItem(s: (typeof db.stocktakes)[number]) {
  const lines = db.stocktakeLines.filter((l) => l.stocktakeId === s.id);
  const pendingApproval = s.status === 'pending_approval'
    || db.approvals.some((a) => a.refType === 'stocktake' && a.refId === s.id && a.status === 'pending');
  return {
    ...s,
    creatorName: userName(s.createdBy),
    counterName: userName(s.countedBy),
    lineCount: lines.length,
    countedCount: lines.filter((l) => l.countedQty !== null).length,
    diffTotal: lines.filter((l) => l.countedQty !== null).reduce((sum, l) => sum + l.diff, 0),
    pendingApproval,
    recountCount: s.recountCount ?? 0,
    decidedBy: s.decidedBy ?? null,
    decidedAt: s.decidedAt ?? null,
    decisionNote: s.decisionNote ?? null,
    deciderName: userName(s.decidedBy ?? null),
  };
}

function toDetail(id: number) {
  const row = db.stocktakes.find((s) => s.id === id);
  if (!row) fail(404, 'Không tìm thấy phiếu kiểm kê');
  return {
    ...toItem(row),
    lines: db.stocktakeLines.filter((l) => l.stocktakeId === id).map((l) => ({
      ...l,
      ...variantLabel(l.variantId),
      lotCode: db.lots.find((x) => x.id === l.lotId)?.lotCode ?? null,
      locationCode: locationCode(l.locationId),
    })),
    countHistory: countHistory.filter((h) => db.stocktakeLines.some((l) => l.id === h.lineId && l.stocktakeId === id)),
  };
}

function snapshotRound(row: (typeof db.stocktakes)[number], userId: number | null) {
  const lines = db.stocktakeLines.filter((l) => l.stocktakeId === row.id && l.countedQty != null);
  const maxRound = countHistory
    .filter((h) => lines.some((l) => l.id === h.lineId))
    .reduce((m, h) => Math.max(m, h.roundNo), 0);
  const roundNo = maxRound + 1;
  const recordedAt = new Date().toISOString();
  lines.forEach((l) => {
    countHistory.push({
      id: countHistory.length + 1,
      roundNo,
      lineId: l.id,
      systemQty: l.systemQty,
      countedQty: l.countedQty!,
      diff: l.countedQty! - l.systemQty,
      recordedAt,
      recordedByName: userName(userId),
    });
  });
}

mock('GET', '/stocktakes', ({ query }) => {
  const rows = db.stocktakes
    .filter((s) => matches(query.q, s.code, s.scope))
    .filter((s) => !query.status || s.status === query.status)
    .sort((a, b) => b.id - a.id);
  return paginate(rows.map(toItem), query);
});

mock('GET', '/stocktakes/:id', ({ params }) => toDetail(Number(params.id)));

mock('POST', '/stocktakes', ({ body, userId }) => {
  const id = nextId(db.stocktakes);
  const warehouseId = body.warehouseId == null ? null : Number(body.warehouseId);
  const scoped = db.locations.filter((l) => {
    const wh = db.warehouses.find((w) => w.id === l.warehouseId);
    return wh?.isActive !== false
      && (warehouseId == null || l.warehouseId === warehouseId)
      && (!body.zone || l.zone === body.zone);
  });
  if (!scoped.length) {
    fail(409, body.zone ? 'Khu vực này không có vị trí trong kho đã chọn' : 'Chưa có vị trí kho đang dùng');
  }
  const zoneLocationIds = scoped.map((l) => l.id);
  const onHand = (s: (typeof db.stock)[number]) => s.qtyAvailable + s.qtyHeld;
  const stocks = db.stock.filter((s) => zoneLocationIds.includes(s.locationId) && onHand(s) > 0);
  if (!stocks.length) fail(409, 'Khu vực này không có hàng để kiểm kê');
  const wh = warehouseId == null ? null : db.warehouses.find((w) => w.id === warehouseId);
  const area = body.zone ?? 'Toàn kho';
  const scope = wh ? `${wh.code} · ${area}` : area;
  db.stocktakes.push({
    id,
    code: nextCode('KK', db.stocktakes),
    scope,
    status: 'counting',
    createdBy: userId,
    countedBy: userId,
    startedAt: new Date().toISOString(),
    closedAt: null,
    note: body.note,
    recountCount: 0,
    decidedBy: null,
    decidedAt: null,
    decisionNote: null,
  });
  stocks.forEach((s) => db.stocktakeLines.push({
    id: nextId(db.stocktakeLines),
    stocktakeId: id,
    variantId: s.variantId,
    lotId: s.lotId,
    locationId: s.locationId,
    systemQty: onHand(s),
    countedQty: null,
    diff: 0,
  }));
  return toDetail(id);
});

mock('PUT', '/stocktakes/:id/lines', ({ params, body, userId }) => {
  const row = db.stocktakes.find((s) => s.id === Number(params.id));
  if (!row || row.status !== 'counting') fail(409, 'Phiếu không còn ở trạng thái đang đếm');
  if (toItem(row).pendingApproval) fail(409, 'Phiếu đang chờ duyệt, không thể sửa số đếm');
  body.counts.forEach(({ lineId, countedQty }: { lineId: number; countedQty: number | null }) => {
    const line = db.stocktakeLines.find((l) => l.id === lineId && l.stocktakeId === row.id);
    if (!line) return;
    if (countedQty != null && countedQty < 0) fail(400, 'Số đếm không được âm');
    line.countedQty = countedQty;
    line.diff = countedQty == null ? 0 : countedQty - line.systemQty;
  });
  row.countedBy = userId;
});

mock('POST', '/stocktakes/:id/complete', ({ params, userId }) => {
  const row = db.stocktakes.find((s) => s.id === Number(params.id));
  if (!row || row.status !== 'counting') fail(409, 'Phiếu không còn ở trạng thái đang đếm');
  if (toItem(row).pendingApproval) fail(409, 'Phiếu đang chờ duyệt, không thể sửa số đếm');
  const lines = db.stocktakeLines.filter((l) => l.stocktakeId === row.id);
  if (lines.some((l) => l.countedQty === null)) fail(409, 'Còn dòng chưa đếm');
  snapshotRound(row, userId);
  const diffs = lines.filter((l) => l.diff !== 0);
  if (diffs.length === 0) {
    row.status = 'done';
    row.closedAt = new Date().toISOString();
    row.decidedBy = userId;
    row.decidedAt = row.closedAt;
    row.decisionNote = 'Khớp — không chênh lệch';
    audit(userId, 'complete', 'stocktake', row.id);
    return { needsApproval: false };
  }
  row.status = 'pending_approval';
  createApproval('stocktake', 'stocktake', row.id, `${row.code}: chênh lệch ${diffs.length} dòng, tổng ${diffs.reduce((s, l) => s + l.diff, 0)} khay`, userId);
  return { needsApproval: true };
});

mock('POST', '/stocktakes/:id/resume-recount', ({ params, userId }) => {
  const row = db.stocktakes.find((s) => s.id === Number(params.id));
  if (!row || row.status !== 'awaiting_recount') fail(409, 'Phiếu không ở trạng thái chờ kiểm kê lại');
  const onHand = (s: (typeof db.stock)[number]) => s.qtyAvailable + s.qtyHeld;
  db.stocktakeLines.filter((l) => l.stocktakeId === row.id).forEach((line) => {
    const stock = db.stock.find((s) => s.variantId === line.variantId && s.lotId === line.lotId && s.locationId === line.locationId);
    if (stock) line.systemQty = onHand(stock);
    line.countedQty = null;
    line.diff = 0;
  });
  row.status = 'counting';
  row.countedBy = userId;
  return toDetail(row.id);
});

mock('POST', '/stocktakes/:id/cancel', ({ params, body, userId }) => {
  const row = db.stocktakes.find((s) => s.id === Number(params.id));
  if (!row || (row.status !== 'counting' && row.status !== 'awaiting_recount')) {
    fail(409, 'Chỉ hủy được phiếu đang đếm hoặc chờ kiểm kê lại');
  }
  if (row.status === 'counting' && toItem(row).pendingApproval) fail(409, 'Phiếu đang chờ duyệt, không thể hủy từ kho');
  const reason = String(body?.note || '').trim();
  if (!reason) fail(400, 'Lý do hủy là bắt buộc');
  row.status = 'cancelled';
  row.closedAt = new Date().toISOString();
  row.decidedBy = userId;
  row.decidedAt = row.closedAt;
  row.decisionNote = reason;
  const stamp = `Hủy phiếu: ${reason}`;
  row.note = row.note?.trim() ? `${row.note} · ${stamp}` : stamp;
  audit(userId, 'cancel', 'stocktake', row.id);
});

export { countHistory as mockStocktakeCountHistory, MAX_RECOUNT as MOCK_STOCKTAKE_MAX_RECOUNT };
