import { num } from '@/shared/lib/format';
import { trayName } from './components/PlanEditor';
import type { ProductionOrder } from './types';

/** Cân nặng 1 khay (kg); mặc định 1 nếu chưa có quy cách. */
export function trayKgOf(o: Pick<ProductionOrder, 'finishedTrayKg'>) {
  return o.finishedTrayKg && o.finishedTrayKg > 0 ? o.finishedTrayKg : 1;
}

/**
 * Số khay hiển thị / nhập UI.
 * Lệnh đặt trước: plannedQty API = quy đổi 1 kg → đổi ra khay vật lý của quy cách khóa.
 */
export function plannedPhysicalQty(o: ProductionOrder) {
  if (o.packLocked) {
    return Math.round(Number(o.plannedQty) / trayKgOf(o));
  }
  return Number(o.plannedQty);
}

/** actualQty API (quy đổi 1 kg) → khay vật lý khi lệnh khóa quy cách. */
export function actualPhysicalQty(o: ProductionOrder, actualOneKg: number | null | undefined) {
  if (actualOneKg == null) return null;
  if (o.packLocked) {
    return Math.round(Number(actualOneKg) / trayKgOf(o));
  }
  return Number(actualOneKg);
}

/** Nhãn quy cách: "Khay 0,5 kg" / "Khay 1 kg". */
export function packLabelOf(o: ProductionOrder) {
  const trayKg = trayKgOf(o);
  if (o.finishedVariantId || o.finishedVariantSku || o.finishedVariantPackLabel || o.finishedTrayKg) {
    return trayName({
      sku: o.finishedVariantSku ?? '',
      packLabel: o.finishedVariantPackLabel ?? o.finishedVariantSku,
      unitWeightG: Math.round(trayKg * 1000),
    });
  }
  return 'Khay 1 kg';
}

/** Ví dụ: "60 khay · Khay 0,5 kg". */
export function formatPlannedQty(o: ProductionOrder) {
  return `${num(plannedPhysicalQty(o))} khay · ${packLabelOf(o)}`;
}
