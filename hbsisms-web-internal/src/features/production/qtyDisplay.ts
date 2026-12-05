import { num } from '@/shared/lib/format';
import { trayName } from './components/PlanEditor';
import type { ProductionOrder } from './types';

/** Cân nặng 1 khay (kg); mặc định 1 nếu chưa có quy cách. */
export function trayKgOf(o: Pick<ProductionOrder, 'finishedTrayKg' | 'plannedPacks'>) {
  if (o.finishedTrayKg && o.finishedTrayKg > 0) return o.finishedTrayKg;
  const packs = o.plannedPacks ?? [];
  if (packs.length === 1 && packs[0].trayKg > 0) return packs[0].trayKg;
  return 1;
}

function hasLockedPack(o: ProductionOrder) {
  return (
    !!o.packLocked
    || !!o.finishedVariantId
    || (o.plannedPacks != null && o.plannedPacks.length > 0)
  );
}

/**
 * Số khay hiển thị / nhập UI.
 * Lệnh khóa một quy cách: plannedQty API = quy đổi 1 kg → đổi ra khay vật lý.
 */
export function plannedPhysicalQty(o: ProductionOrder) {
  if (o.packLocked || (o.plannedPacks?.length === 1) || !!o.finishedVariantId) {
    return Math.round(Number(o.plannedQty) / trayKgOf(o));
  }
  return Number(o.plannedQty);
}

/** actualQty API (quy đổi 1 kg) → khay vật lý khi lệnh khóa quy cách. */
export function actualPhysicalQty(o: ProductionOrder, actualOneKg: number | null | undefined) {
  if (actualOneKg == null) return null;
  if (o.packLocked || (o.plannedPacks?.length === 1) || !!o.finishedVariantId) {
    return Math.round(Number(actualOneKg) / trayKgOf(o));
  }
  return Number(actualOneKg);
}

/** Nhãn quy cách: "Khay 0,5 kg" / "Khay 1 kg" — không bịa khi chưa khóa. */
export function packLabelOf(o: ProductionOrder) {
  const packs = o.plannedPacks ?? [];
  if (packs.length >= 2) {
    return packs.map((p) => `${num(p.qty)}×${p.packLabel || p.sku}`).join(' + ');
  }
  if (packs.length === 1) {
    const p = packs[0];
    return trayName({
      sku: p.sku,
      packLabel: p.packLabel ?? p.sku,
      unitWeightG: Math.round((p.trayKg > 0 ? p.trayKg : 1) * 1000),
    });
  }
  if (o.finishedVariantId || o.finishedVariantSku || o.finishedVariantPackLabel || o.finishedTrayKg) {
    const trayKg = trayKgOf(o);
    return trayName({
      sku: o.finishedVariantSku ?? '',
      packLabel: o.finishedVariantPackLabel ?? o.finishedVariantSku,
      unitWeightG: Math.round(trayKg * 1000),
    });
  }
  return null;
}

/** Ví dụ: "60 khay · Khay 0,5 kg" hoặc "10 khay · chưa khóa quy cách". */
export function formatPlannedQty(o: ProductionOrder) {
  const label = packLabelOf(o);
  if (!hasLockedPack(o) || !label) {
    return `${num(Number(o.plannedQty))} khay quy đổi 1 kg · chưa khóa quy cách`;
  }
  if ((o.plannedPacks?.length ?? 0) >= 2) {
    return `${num(Number(o.plannedQty))} kg quy đổi · ${label}`;
  }
  return `${num(plannedPhysicalQty(o))} khay · ${label}`;
}
