import { mock } from '@/shared/api/mockServer';
import { API_PATHS } from '@/shared/api/httpPaths';
import { orderTypeLabels, saleChannelLabels } from '@/shared/domain/enums';
import { db } from '@/shared/mock/db';
import { customerName, variantLabel } from '@/shared/mock/services';

const localDate = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

const add = (map: Map<string, number>, key: string, value: number) => map.set(key, (map.get(key) ?? 0) + value);

function parseRange(query: Record<string, string | undefined>) {
  const toDate = String(query.toDate ?? localDate(new Date()));
  const fromDate = String(query.fromDate ?? toDate);
  return { fromDate, toDate };
}

function completedInRange(fromDate: string, toDate: string) {
  return db.orders.filter((o) => {
    if (o.state !== 'completed') return false;
    const day = localDate(new Date(o.placedAt));
    return day >= fromDate && day <= toDate;
  });
}

function growthPct(current: number, previous: number): number | null {
  if (previous === 0) return null;
  return Math.round(((current - previous) / previous) * 10000) / 100;
}

function shiftRange(fromDate: string, toDate: string) {
  const from = new Date(`${fromDate}T00:00:00`);
  const to = new Date(`${toDate}T00:00:00`);
  const span = Math.round((to.getTime() - from.getTime()) / 86_400_000);
  const prevTo = new Date(from);
  prevTo.setDate(prevTo.getDate() - 1);
  const prevFrom = new Date(prevTo);
  prevFrom.setDate(prevFrom.getDate() - span);
  return { previousFrom: localDate(prevFrom), previousTo: localDate(prevTo) };
}

function orderRefund(orderId: number) {
  return db.payments
    .filter((p) => p.orderId === orderId && p.direction === 'refund' && p.status === 'success')
    .reduce((s, p) => s + p.amount, 0);
}

function orderPaidIn(orderId: number) {
  return db.payments
    .filter((p) => p.orderId === orderId && p.direction === 'in' && p.status === 'success')
    .reduce((s, p) => s + p.amount, 0);
}

/** Doanh thu nhận diện: trừ hoàn; đơn refunded giữ phần còn lại (cọc / storedPaidAmount). */
function recognizedRevenue(o: (typeof db.orders)[number]) {
  const refund = orderRefund(o.id);
  if (o.paymentStatus === 'refunded') {
    if (refund > 0) return Math.max(0, orderPaidIn(o.id) - refund);
    return Math.max(0, Number(o.storedPaidAmount ?? 0));
  }
  return Math.max(0, o.total - refund);
}

function totals(orders: typeof db.orders) {
  let revenue = 0;
  let cogs = 0;
  let orderCount = 0;
  for (const o of orders) {
    const rev = recognizedRevenue(o);
    if (rev <= 0) continue;
    orderCount += 1;
    revenue += rev;
    const factor = o.total > 0 ? rev / o.total : 0;
    for (const l of db.orderLines.filter((x) => x.orderId === o.id)) {
      cogs += Math.round(l.lineTotal * 0.4 * factor);
    }
  }
  return { revenue, cogs, profit: revenue - cogs, orderCount };
}

mock('GET', API_PATHS.analytics.revenue, ({ query }) => {
  const { fromDate, toDate } = parseRange(query as Record<string, string | undefined>);
  const currentOrders = completedInRange(fromDate, toDate);
  const cur = totals(currentOrders);
  const { previousFrom, previousTo } = shiftRange(fromDate, toDate);
  const prev = totals(completedInRange(previousFrom, previousTo));

  const groupBy = String(query.groupBy ?? 'day') === 'month' ? 'month' : 'day';
  const byBucket = new Map<string, { revenue: number; profit: number; orderCount: number }>();
  for (const o of currentOrders) {
    const rev = recognizedRevenue(o);
    if (rev <= 0) continue;
    const day = localDate(new Date(o.placedAt));
    const period = groupBy === 'month' ? day.slice(0, 7) : day;
    const row = byBucket.get(period) ?? { revenue: 0, profit: 0, orderCount: 0 };
    row.revenue += rev;
    row.orderCount += 1;
    const factor = o.total > 0 ? rev / o.total : 0;
    const lineCogs = db.orderLines
      .filter((l) => l.orderId === o.id)
      .reduce((s, l) => s + Math.round(l.lineTotal * 0.4 * factor), 0);
    row.profit += rev - lineCogs;
    byBucket.set(period, row);
  }
  // Mock: không đọc bảng overhead — coi 5% doanh thu là chi phí SX để demo lãi ròng.
  const overhead = Math.round(cur.revenue * 0.05);
  const prevOverhead = Math.round(prev.revenue * 0.05);
  const netProfit = cur.profit - overhead;
  const prevNet = prev.profit - prevOverhead;

  const periods: string[] = [];
  if (groupBy === 'month') {
    const start = new Date(`${fromDate}T00:00:00`);
    const end = new Date(`${toDate}T00:00:00`);
    const cur = new Date(start.getFullYear(), start.getMonth(), 1);
    const last = new Date(end.getFullYear(), end.getMonth(), 1);
    while (cur <= last) {
      periods.push(`${cur.getFullYear()}-${String(cur.getMonth() + 1).padStart(2, '0')}`);
      cur.setMonth(cur.getMonth() + 1);
    }
  } else {
    const cur = new Date(`${fromDate}T00:00:00`);
    const end = new Date(`${toDate}T00:00:00`);
    while (cur <= end) {
      periods.push(localDate(cur));
      cur.setDate(cur.getDate() + 1);
    }
  }

  const series = periods.map((period) => {
    const v = byBucket.get(period) ?? { revenue: 0, profit: 0, orderCount: 0 };
    const dayOh = Math.round(v.revenue * 0.05);
    const net = v.profit - dayOh;
    return {
      period,
      revenue: v.revenue,
      cogs: v.revenue - v.profit,
      profit: v.profit,
      marginPct: v.revenue ? Math.round((v.profit / v.revenue) * 10000) / 100 : 0,
      orderCount: v.orderCount,
      overhead: dayOh,
      netProfit: net,
      netMarginPct: v.revenue ? Math.round((net / v.revenue) * 10000) / 100 : 0,
    };
  });

  return {
    fromDate,
    toDate,
    groupBy,
    revenue: cur.revenue,
    cogs: cur.cogs,
    profit: cur.profit,
    marginPct: cur.revenue ? Math.round((cur.profit / cur.revenue) * 10000) / 100 : 0,
    orderCount: cur.orderCount,
    series,
    previousFrom,
    previousTo,
    previousRevenue: prev.revenue,
    previousProfit: prev.profit,
    previousOrderCount: prev.orderCount,
    revenueGrowthPct: growthPct(cur.revenue, prev.revenue),
    profitGrowthPct: growthPct(cur.profit, prev.profit),
    orderCountGrowthPct: growthPct(cur.orderCount, prev.orderCount),
    overhead,
    netProfit,
    netMarginPct: cur.revenue ? Math.round((netProfit / cur.revenue) * 10000) / 100 : 0,
    previousOverhead: prevOverhead,
    previousNetProfit: prevNet,
    netProfitGrowthPct: growthPct(netProfit, prevNet),
    overheadEmbeddedInCogs: false,
    retainedFromVoided: 0,
    voidedBreakdown: {
      forfeitCount: 0,
      forfeitAmount: 0,
      partialRefundCount: 0,
      partialRefundAmount: 0,
      fullRefundCount: 0,
      collected: 0,
    },
  };
});

mock('GET', API_PATHS.analytics.topProducts, ({ query }) => {
  const { fromDate, toDate } = parseRange(query as Record<string, string | undefined>);
  const limit = Math.min(50, Math.max(1, Number(query.limit ?? 10)));
  const sortBy = String(query.sortBy ?? 'revenue');
  const map = new Map<number, { productName: string; sku: string; packLabel: string; qtyKhay: number; revenue: number; profit: number }>();
  for (const o of completedInRange(fromDate, toDate)) {
    const rev = recognizedRevenue(o);
    if (rev <= 0 || o.total <= 0) continue;
    const factor = rev / o.total;
    for (const l of db.orderLines.filter((x) => x.orderId === o.id)) {
      const label = variantLabel(l.variantId);
      const row = map.get(l.variantId) ?? {
        productName: label.productName,
        sku: label.sku,
        packLabel: label.packLabel,
        qtyKhay: 0,
        revenue: 0,
        profit: 0,
      };
      row.qtyKhay += l.qtyKhay * factor;
      row.revenue += l.lineTotal * factor;
      row.profit += (l.lineTotal - Math.round(l.lineTotal * 0.4)) * factor;
      map.set(l.variantId, row);
    }
  }
  const rows = [...map.entries()].map(([variantId, v]) => ({ variantId, ...v }));
  rows.sort((a, b) => {
    if (sortBy === 'qty') return b.qtyKhay - a.qtyKhay;
    if (sortBy === 'profit') return b.profit - a.profit;
    return b.revenue - a.revenue;
  });
  return rows.slice(0, limit);
});

mock('GET', API_PATHS.analytics.topCustomers, ({ query }) => {
  const { fromDate, toDate } = parseRange(query as Record<string, string | undefined>);
  const limit = Math.min(50, Math.max(1, Number(query.limit ?? 10)));
  const sortBy = String(query.sortBy ?? 'revenue');
  const map = new Map<string, { customerId: number | null; customerName: string; orderType: string; orderCount: number; revenue: number; profit: number }>();
  for (const o of completedInRange(fromDate, toDate)) {
    const rev = recognizedRevenue(o);
    if (rev <= 0) continue;
    const key = o.customerId == null ? 'walkin' : String(o.customerId);
    const row = map.get(key) ?? {
      customerId: o.customerId,
      customerName: customerName(o.customerId) ?? 'Khách vãng lai',
      orderType: o.orderType,
      orderCount: 0,
      revenue: 0,
      profit: 0,
    };
    row.orderCount += 1;
    row.revenue += rev;
    const factor = o.total > 0 ? rev / o.total : 0;
    const cogs = db.orderLines
      .filter((l) => l.orderId === o.id)
      .reduce((s, l) => s + Math.round(l.lineTotal * 0.4 * factor), 0);
    row.profit += rev - cogs;
    map.set(key, row);
  }
  const rows = [...map.values()];
  rows.sort((a, b) => (sortBy === 'profit' ? b.profit - a.profit : b.revenue - a.revenue));
  return rows.slice(0, limit);
});

/** Giữ mock cũ cho channel / loại đơn nếu còn caller khác. */
mock('GET', '/reports/sales', ({ query }) => {
  const days = Math.min(90, Math.max(1, Number(query.days ?? 30)));
  const daily = Array.from({ length: days }, (_, i) => {
    const d = new Date();
    d.setDate(d.getDate() - (days - 1 - i));
    return { date: localDate(d), revenue: 0, orders: 0 };
  });
  const inRange = db.orders.filter((o) => localDate(new Date(o.placedAt)) >= daily[0].date);
  const sold = inRange.filter((o) => o.state === 'completed');
  const channel = new Map<string, number>();
  const type = new Map<string, number>();
  sold.forEach((o) => {
    const point = daily.find((p) => p.date === localDate(new Date(o.placedAt)));
    if (point) {
      point.revenue += o.total;
      point.orders += 1;
    }
    add(channel, o.channel ? saleChannelLabels[o.channel] : 'Khác', o.total);
    add(type, orderTypeLabels[o.orderType], o.total);
  });
  const revenue = sold.reduce((sum, o) => sum + o.total, 0);
  const rank = (map: Map<string, number>, limit = 8) =>
    [...map.entries()].map(([label, value]) => ({ label, value })).sort((a, b) => b.value - a.value).slice(0, limit);
  return {
    days,
    revenue,
    orderCount: sold.length,
    avgOrder: sold.length ? Math.round(revenue / sold.length) : 0,
    cancelledCount: inRange.length - sold.length,
    daily,
    byChannel: rank(channel),
    byOrderType: rank(type),
    topProducts: [],
    topCustomers: [],
  };
});
