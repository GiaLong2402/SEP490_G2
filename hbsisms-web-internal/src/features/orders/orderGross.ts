import type { SalesOrderLine } from '@/shared/domain/entities';

/** Đơn vị vốn / khay — ưu tiên vốn chốt. */
export function lineUnitCost(line: Pick<SalesOrderLine, 'unitCost' | 'finalUnitCost'>): number {
  if (line.finalUnitCost != null) return line.finalUnitCost;
  if (line.unitCost != null) return line.unitCost;
  return 0;
}

export function lineCogs(line: Pick<SalesOrderLine, 'unitCost' | 'finalUnitCost' | 'qtyKhay'>): number {
  return lineUnitCost(line) * line.qtyKhay;
}

export function lineGross(
  line: Pick<SalesOrderLine, 'unitCost' | 'finalUnitCost' | 'qtyKhay' | 'lineTotal'>,
): number {
  return line.lineTotal - lineCogs(line);
}

export function hasAnyCost(line: Pick<SalesOrderLine, 'unitCost' | 'finalUnitCost'>): boolean {
  return line.finalUnitCost != null || line.unitCost != null;
}

export function orderGrossTotals(
  lines: Pick<SalesOrderLine, 'unitCost' | 'finalUnitCost' | 'qtyKhay' | 'lineTotal'>[],
): { cogs: number; grossProfit: number } {
  let cogs = 0;
  let grossProfit = 0;
  for (const line of lines) {
    const c = lineCogs(line);
    cogs += c;
    grossProfit += line.lineTotal - c;
  }
  return { cogs, grossProfit };
}
