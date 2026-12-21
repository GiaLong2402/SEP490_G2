export type CostPeriodStatus = 'OPEN' | 'CLOSED';
export type CostItemType = 'RAW_MATERIAL' | 'FINISHED';

export interface CostPeriod {
  id: number;
  yearMonth: string;
  periodStart: string;
  status: CostPeriodStatus;
  openedAt: string;
  openedByUserId: number | null;
  closedAt: string | null;
  closedByUserId: number | null;
  reopenReason: string | null;
  balanceCount: number;
}

export interface CostItemBalance {
  id: number;
  periodId: number;
  itemType: CostItemType;
  itemId: number;
  itemCode: string;
  itemName: string;
  openingQty: number;
  openingValue: number;
  inboundQty: number;
  inboundValue: number;
  outboundQty: number;
  outboundValue: number;
  closingQty: number;
  closingValue: number;
  avgUnitCost: number | null;
}

/** Đơn giá vốn bình quân hiện hành (số dư chạy). */
export interface CostRunningBalance {
  id: number;
  itemType: CostItemType;
  itemId: number;
  itemCode: string;
  itemName: string;
  /** NVL: kg/cái…; TP: khay. */
  unit: string | null;
  qtyOnHand: number;
  inventoryValue: number;
  avgUnitCost: number | null;
  updatedAt: string;
}

export type CostMovementDirection = 'IN' | 'OUT' | 'ADJUST';

/** Sổ lịch sử đơn giá vốn bình quân theo mặt hàng. */
export interface CostMovement {
  id: number;
  movedAt: string;
  docDate: string | null;
  itemType: CostItemType;
  itemId: number;
  direction: CostMovementDirection;
  qty: number;
  unitCost: number;
  value: number;
  avgAfter: number | null;
  qtyAfter: number | null;
  valueAfter: number | null;
  refType: string | null;
  refId: number | null;
  refCode?: string | null;
  refLink?: string | null;
  periodId: number | null;
}

export interface OverheadAllocationLine {
  productionOrderId: number;
  productionOrderCode: string;
  kgConsumed: number;
  sharePercent: number;
  overheadAllocated: number;
  materialCostFinal: number | null;
  unitCostFinal: number | null;
  actualQty: number | null;
}

export interface OverheadAllocation {
  periodId: number;
  yearMonth: string;
  periodStatus: string;
  overheadTotalAllocated: number;
  lines: OverheadAllocationLine[];
}
