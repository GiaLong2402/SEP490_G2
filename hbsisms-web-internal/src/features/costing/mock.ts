import { ApiError } from '@/shared/api/client';
import { mock } from '@/shared/api/mockServer';
import type {
  CostItemBalance,
  CostMovement,
  CostPeriod,
  CostRunningBalance,
  OverheadAllocation,
} from './types';

const periods: CostPeriod[] = [];
const balances = new Map<number, CostItemBalance[]>();
let nextPeriodId = 1;
let nextBalanceId = 1;

const runningBalances: CostRunningBalance[] = [
  {
    id: 1,
    itemType: 'RAW_MATERIAL',
    itemId: 1,
    itemCode: 'NVL-DEMO',
    itemName: 'Nguyên liệu demo',
    unit: 'kg',
    qtyOnHand: 100,
    inventoryValue: 5_000_000,
    avgUnitCost: 50_000,
    updatedAt: new Date().toISOString(),
  },
  {
    id: 2,
    itemType: 'FINISHED',
    itemId: 1,
    itemCode: 'SKU-DEMO',
    itemName: 'Thành phẩm demo · Khay 1kg',
    unit: 'khay',
    qtyOnHand: 40,
    inventoryValue: 4_000_000,
    avgUnitCost: 100_000,
    updatedAt: new Date().toISOString(),
  },
];

mock('GET', '/cost-periods', () => [...periods].sort((a, b) => b.yearMonth.localeCompare(a.yearMonth)));

mock('GET', '/cost-periods/open', () => {
  const open = periods.find((p) => p.status === 'OPEN');
  if (!open) throw new ApiError(404, 'Chưa có kỳ giá vốn đang mở');
  return open;
});

mock('GET', '/cost-periods/running-balances', ({ query }) => {
  if (!query.itemType) return [...runningBalances];
  return runningBalances.filter((r) => r.itemType === query.itemType);
});

const demoMovements: CostMovement[] = [
  {
    id: 1,
    movedAt: new Date(Date.now() - 3 * 86400000).toISOString(),
    docDate: new Date(Date.now() - 3 * 86400000).toISOString().slice(0, 10),
    itemType: 'RAW_MATERIAL',
    itemId: 1,
    direction: 'IN',
    qty: 50,
    unitCost: 48_000,
    value: 2_400_000,
    avgAfter: 49_000,
    qtyAfter: 150,
    valueAfter: 7_350_000,
    refType: 'GOODS_RECEIPT',
    refId: 101,
    periodId: 1,
  },
  {
    id: 2,
    movedAt: new Date(Date.now() - 1 * 86400000).toISOString(),
    docDate: new Date(Date.now() - 1 * 86400000).toISOString().slice(0, 10),
    itemType: 'RAW_MATERIAL',
    itemId: 1,
    direction: 'OUT',
    qty: 20,
    unitCost: 49_000,
    value: 980_000,
    avgAfter: 49_000,
    qtyAfter: 130,
    valueAfter: 6_370_000,
    refType: 'MATERIAL_ISSUE',
    refId: 55,
    periodId: 1,
  },
  {
    id: 3,
    movedAt: new Date(Date.now() - 2 * 86400000).toISOString(),
    docDate: new Date(Date.now() - 2 * 86400000).toISOString().slice(0, 10),
    itemType: 'FINISHED',
    itemId: 1,
    direction: 'IN',
    qty: 10,
    unitCost: 100_000,
    value: 1_000_000,
    avgAfter: 100_000,
    qtyAfter: 50,
    valueAfter: 5_000_000,
    refType: 'FINISHED_RECEIPT',
    refId: 22,
    periodId: 1,
  },
];

mock('GET', '/cost-periods/movements', ({ query }) => {
  const itemType = String(query.itemType ?? '');
  const itemId = Number(query.itemId);
  if (!itemType || !Number.isFinite(itemId)) {
    throw new ApiError(400, 'Cần itemType và itemId');
  }
  return demoMovements.filter((m) => m.itemType === itemType && m.itemId === itemId);
});

mock('GET', '/cost-periods/:id/overhead-allocations', ({ params }) => {
  const period = periods.find((p) => p.id === Number(params.id));
  if (!period) throw new ApiError(404, 'Không tìm thấy kỳ giá vốn');
  const payload: OverheadAllocation = {
    periodId: period.id,
    yearMonth: period.yearMonth,
    periodStatus: period.status,
    overheadTotalAllocated: period.status === 'CLOSED' ? 1_500_000 : 0,
    lines:
      period.status === 'CLOSED'
        ? [
            {
              productionOrderId: 2,
              productionOrderCode: 'LSX-DEMO-02',
              kgConsumed: 40,
              sharePercent: 33.33,
              overheadAllocated: 500_000,
              materialCostFinal: 2_000_000,
              unitCostFinal: 125_000,
              actualQty: 20,
            },
            {
              productionOrderId: 1,
              productionOrderCode: 'LSX-DEMO-01',
              kgConsumed: 80,
              sharePercent: 66.67,
              overheadAllocated: 1_000_000,
              materialCostFinal: 4_000_000,
              unitCostFinal: 125_000,
              actualQty: 40,
            },
          ]
        : [],
  };
  return payload;
});

mock('GET', '/cost-periods/:id', ({ params }) => {
  const period = periods.find((p) => p.id === Number(params.id));
  if (!period) throw new ApiError(404, 'Không tìm thấy kỳ giá vốn');
  return period;
});

mock('GET', '/cost-periods/:id/balances', ({ params, query }) => {
  const rows = balances.get(Number(params.id)) ?? [];
  if (!query.itemType) return rows;
  return rows.filter((r) => r.itemType === query.itemType);
});

mock('POST', '/cost-periods', ({ body }) => {
  const yearMonth = String((body as { yearMonth?: string })?.yearMonth ?? '');
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(yearMonth)) {
    throw new ApiError(400, 'yearMonth phải dạng yyyy-MM');
  }
  if (periods.some((p) => p.status === 'OPEN')) {
    throw new ApiError(409, 'Đang có kỳ giá vốn mở — khóa sổ trước khi mở kỳ mới');
  }
  if (periods.some((p) => p.yearMonth === yearMonth)) {
    throw new ApiError(409, `Kỳ ${yearMonth} đã tồn tại`);
  }
  const id = nextPeriodId++;
  const period: CostPeriod = {
    id,
    yearMonth,
    periodStart: `${yearMonth}-01`,
    status: 'OPEN',
    openedAt: new Date().toISOString(),
    openedByUserId: 1,
    closedAt: null,
    closedByUserId: null,
    reopenReason: null,
    balanceCount: 2,
  };
  periods.push(period);
  balances.set(id, [
    {
      id: nextBalanceId++,
      periodId: id,
      itemType: 'RAW_MATERIAL',
      itemId: 1,
      itemCode: 'NVL-DEMO',
      itemName: 'Nguyên liệu demo',
      openingQty: 100,
      openingValue: 5_000_000,
      inboundQty: 0,
      inboundValue: 0,
      outboundQty: 0,
      outboundValue: 0,
      closingQty: 100,
      closingValue: 5_000_000,
      avgUnitCost: 50_000,
    },
    {
      id: nextBalanceId++,
      periodId: id,
      itemType: 'FINISHED',
      itemId: 1,
      itemCode: 'SKU-DEMO',
      itemName: 'Thành phẩm demo · Khay 1kg',
      openingQty: 40,
      openingValue: 4_000_000,
      inboundQty: 0,
      inboundValue: 0,
      outboundQty: 0,
      outboundValue: 0,
      closingQty: 40,
      closingValue: 4_000_000,
      avgUnitCost: 100_000,
    },
  ]);
  return period;
});

mock('POST', '/cost-periods/:id/close', ({ params }) => {
  const period = periods.find((p) => p.id === Number(params.id));
  if (!period) throw new ApiError(404, 'Không tìm thấy kỳ giá vốn');
  if (period.status !== 'OPEN') throw new ApiError(409, 'Kỳ đã khóa — không khóa lại được');
  period.status = 'CLOSED';
  period.closedAt = new Date().toISOString();
  period.closedByUserId = 1;
  const rows = balances.get(period.id) ?? [];
  for (const row of rows) {
    const qtyBase = row.openingQty + row.inboundQty;
    if (qtyBase > 0) {
      row.avgUnitCost = Math.round(((row.openingValue + row.inboundValue) / qtyBase) * 100) / 100;
    }
    row.closingQty = Math.round((row.openingQty + row.inboundQty - row.outboundQty) * 1000) / 1000;
    if (row.avgUnitCost != null && row.closingQty > 0) {
      row.closingValue = Math.round(row.closingQty * row.avgUnitCost * 100) / 100;
      row.outboundValue = Math.round((row.openingValue + row.inboundValue - row.closingValue) * 100) / 100;
    } else if (row.closingQty === 0) {
      row.closingValue = 0;
      row.outboundValue = Math.round((row.openingValue + row.inboundValue) * 100) / 100;
    }
  }
  return period;
});

mock('POST', '/cost-periods/:id/reopen', ({ params, body }) => {
  const period = periods.find((p) => p.id === Number(params.id));
  if (!period) throw new ApiError(404, 'Không tìm thấy kỳ giá vốn');
  if (period.status !== 'CLOSED') throw new ApiError(409, 'Chỉ mở lại được kỳ đã khóa');
  if (periods.some((p) => p.status === 'OPEN')) {
    throw new ApiError(409, 'Đang có kỳ giá vốn mở — khóa hoặc hủy kỳ đó trước khi mở lại');
  }
  const latest = [...periods].sort((a, b) => b.yearMonth.localeCompare(a.yearMonth))[0];
  if (latest && latest.id !== period.id) {
    throw new ApiError(409, `Có kỳ sau (${latest.yearMonth}) — hủy kỳ sau trước khi mở lại`);
  }
  const reason = String((body as { reason?: string })?.reason ?? '').trim();
  if (reason.length < 1) throw new ApiError(400, 'Lý do mở lại là bắt buộc');
  period.status = 'OPEN';
  period.closedAt = null;
  period.closedByUserId = null;
  period.reopenReason = reason;
  period.openedAt = new Date().toISOString();
  period.openedByUserId = 1;
  return period;
});

mock('POST', '/cost-periods/:id/discard', ({ params, body }) => {
  const idx = periods.findIndex((p) => p.id === Number(params.id));
  if (idx < 0) throw new ApiError(404, 'Không tìm thấy kỳ giá vốn');
  const period = periods[idx];
  if (period.status !== 'OPEN') throw new ApiError(409, 'Chỉ hủy được kỳ đang mở');
  const latest = [...periods].sort((a, b) => b.yearMonth.localeCompare(a.yearMonth))[0];
  if (!latest || latest.id !== period.id) {
    throw new ApiError(409, 'Chỉ hủy được kỳ tháng mới nhất đang mở');
  }
  const reason = String((body as { reason?: string })?.reason ?? '').trim();
  if (reason.length < 1) throw new ApiError(400, 'Lý do hủy là bắt buộc');
  periods.splice(idx, 1);
  balances.delete(period.id);
});
