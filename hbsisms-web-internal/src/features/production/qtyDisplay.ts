import { num } from '@/shared/lib/format';
import { trayName } from './components/PlanEditor';
import type { DefectReview, ProductionOrder } from './types';

/** Cân nặng 1 khay (kg); mặc định 1 nếu chưa có quy cách. */
export function trayKgOf(o: Pick<ProductionOrder, 'finishedTrayKg' | 'plannedPacks'>) {
  if (o.finishedTrayKg && o.finishedTrayKg > 0) return o.finishedTrayKg;
  const packs = o.plannedPacks ?? [];
  if (packs.length === 1 && packs[0].trayKg > 0) return packs[0].trayKg;
  return 1;
}

/** Lệnh đóng ≥ 2 quy cách (1 kg + 0,5 kg…). */
export function isMixedPack(o: Pick<ProductionOrder, 'plannedPacks'>) {
  return (o.plannedPacks?.length ?? 0) >= 2;
}

/** Làm tròn tiền VND 2 số lẻ (đồng xu) — khớp tổng NVL trên UI. */
export function money2(value: number) {
  return Math.round(value * 100) / 100;
}

/**
 * API `unitCost` / `unitCostFinal` = vốn / kg.
 * UI một quy cách → × trayKg ra đ/khay; mix pack giữ /kg.
 * Giữ 2 số lẻ (không làm tròn về đồng nguyên) để khớp tổng chi phí NVL.
 */
export function displayCostFromPerKg(
  o: Pick<ProductionOrder, 'finishedTrayKg' | 'plannedPacks'>,
  costPerKg: number | null | undefined,
) {
  if (costPerKg == null || !Number.isFinite(costPerKg)) return null;
  if (isMixedPack(o)) return money2(costPerKg);
  return money2(costPerKg * trayKgOf(o));
}

export function costUnitLabel(o: Pick<ProductionOrder, 'plannedPacks'>) {
  return isMixedPack(o) ? ' / kg' : ' / khay';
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

/** Nhãn cân nặng ngắn: "1 kg" / "0,5 kg". */
function trayWeightShort(trayKg: number) {
  if (trayKg === 0.5) return '0,5 kg';
  if (trayKg === 1) return '1 kg';
  return `${num(trayKg)} kg`;
}

/** Nhãn quy cách: "Khay 0,5 kg" / mix gọn "2×1 kg + 8×0,5 kg". */
export function packLabelOf(o: ProductionOrder) {
  const packs = o.plannedPacks ?? [];
  if (packs.length >= 2) {
    return packs
      .map((p) => `${num(p.qty)}×${trayWeightShort(p.trayKg > 0 ? p.trayKg : 1)}`)
      .join(' + ');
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

/** Tổng khay vật lý lúc kế hoạch (mix = cộng từng quy cách). */
export function plannedTrayCount(o: ProductionOrder) {
  const packs = o.plannedPacks ?? [];
  if (packs.length >= 2) {
    return packs.reduce((sum, p) => sum + Number(p.qty), 0);
  }
  return plannedPhysicalQty(o);
}

/** Kg quy đổi → số khay vật lý tối thiểu (1 kg + 0,5 kg). */
function kgToTrayCount(kg: number) {
  const left = Math.max(0, Math.round(kg * 2) / 2);
  const one = Math.floor(left);
  const half = Math.round((left - one) * 2);
  return one + half;
}

/** Tách số chính + dòng phụ cho cột danh sách (dễ quét hơn một chuỗi dài). */
export function plannedQtyParts(o: ProductionOrder): { primary: string; secondary: string | null } {
  const label = packLabelOf(o);
  if (!hasLockedPack(o) || !label) {
    return {
      primary: `${num(Number(o.plannedQty))} khay`,
      secondary: 'Quy đổi 1 kg · chưa khóa quy cách',
    };
  }
  // Luôn hiện khay vật lý — mix cũng vậy (không xen kg ở dòng chính).
  return {
    primary: `${num(plannedTrayCount(o))} khay`,
    secondary: label,
  };
}

/**
 * Cột «Số lượng» trên danh sách lệnh — dòng chính luôn «N khay»:
 * — Chưa báo làm xong: khay kế hoạch.
 * — Đã có actualQty (chờ nhập / hoàn thành): khay đạt + dòng phụ KH / hỏng / quy cách.
 */
export function listQtyParts(o: ProductionOrder): { primary: string; secondary: string | null } {
  const closed =
    o.actualQty != null
    && (o.status === 'awaiting_receipt' || o.status === 'completed');
  const allDefect =
    closed
    && Number(o.actualQty) === 0
    && o.defectQty != null
    && Number(o.defectQty) > 0;
  const reported = closed && (Number(o.actualQty) > 0 || allDefect);

  if (!reported) {
    return plannedQtyParts(o);
  }

  if (allDefect) {
    const label = packLabelOf(o);
    const planTrays = plannedTrayCount(o);
    const defectKg = Number(o.defectQty);
    const defectTrays =
      (o.plannedPacks?.length ?? 0) >= 2
        ? kgToTrayCount(defectKg)
        : (actualPhysicalQty(o, defectKg) ?? defectKg);
    const bits = [`KH ${num(planTrays)}`, `hỏng ${num(defectTrays)}`];
    if (label) bits.push(label);
    return {
      primary: '0 khay đạt',
      secondary: bits.join(' · '),
    };
  }

  const label = packLabelOf(o);
  const mixed = (o.plannedPacks?.length ?? 0) >= 2;
  const defectOneKg = o.defectQty != null && Number(o.defectQty) > 0 ? Number(o.defectQty) : 0;
  const planTrays = plannedTrayCount(o);

  if (mixed) {
    const planKg = Number(o.plannedQty);
    const actualKg = Number(o.actualQty);
    const defectTrays = defectOneKg > 0 ? kgToTrayCount(defectOneKg) : 0;
    // Đạt + hỏng = KH (kg) → khay đạt = khay KH − khay hỏng (cùng cách đếm UI báo sản lượng).
    const actualTrays =
      Number.isFinite(actualKg)
      && Number.isFinite(planKg)
      && Math.abs(actualKg + defectOneKg - planKg) < 1e-6
        ? Math.max(0, planTrays - defectTrays)
        : kgToTrayCount(actualKg);
    const bits = [`KH ${num(planTrays)}`];
    if (defectTrays > 0) bits.push(`hỏng ${num(defectTrays)}`);
    if (label) bits.push(label);
    return {
      primary: `${num(actualTrays)} khay đạt`,
      secondary: bits.join(' · '),
    };
  }

  const actualTrays = actualPhysicalQty(o, o.actualQty) ?? Number(o.actualQty);
  const defectTrays = defectOneKg > 0 ? (actualPhysicalQty(o, defectOneKg) ?? defectOneKg) : 0;
  const bits = [`KH ${num(planTrays)}`];
  if (defectTrays > 0) bits.push(`hỏng ${num(defectTrays)}`);
  if (label) bits.push(label);
  return {
    primary: `${num(actualTrays)} khay đạt`,
    secondary: bits.join(' · '),
  };
}

/** Số khay đạt / hỏng của lần báo đang chờ duyệt, đếm theo khay thật như lúc kho nhập. */
export function reviewQtyParts(o: ProductionOrder, r: DefectReview) {
  const plan = o.plannedPacks ?? [];
  if (plan.length < 2) {
    return {
      good: `${num(actualPhysicalQty(o, r.actualQty) ?? 0)} khay`,
      goodSub: null,
      bad: `${num(actualPhysicalQty(o, r.defectQty) ?? 0)} khay`,
      badSub: null,
    };
  }
  const rows = plan.map((p) => {
    const good = Number(r.packs.find((x) => x.variantId === p.variantId)?.qty ?? 0);
    return { label: trayWeightShort(p.trayKg), good, bad: Number(p.qty) - good };
  });
  const text = (key: 'good' | 'bad') =>
    rows.filter((x) => x[key] > 0).map((x) => `${num(x[key])}×${x.label}`).join(' + ');
  const sum = (key: 'good' | 'bad') => rows.reduce((t, x) => t + x[key], 0);
  // Khay đạt lệch quy cách so với kế hoạch thì không suy ra được số khay hỏng từng loại → ghi theo kg.
  const exact = rows.every((x) => x.bad >= 0);
  return {
    good: `${num(sum('good'))} khay`,
    goodSub: text('good'),
    bad: exact ? `${num(sum('bad'))} khay` : `${num(r.defectQty)} kg`,
    badSub: exact ? text('bad') : null,
  };
}

/** Một dòng (info list / toast): ghép primary · secondary. */
export function formatPlannedQty(o: ProductionOrder) {
  const { primary, secondary } = plannedQtyParts(o);
  return secondary ? `${primary} · ${secondary}` : primary;
}

/**
 * Nhãn số lượng trên phiếu in xuất NVL — dễ đọc cho Kho, tránh «kg quy đổi».
 * Ví dụ: «5 khay 1 kg + 6 khay 0,5 kg» / «3 khay 1 kg».
 */
export function printIssueProductQty(o: ProductionOrder): string {
  const packs = o.plannedPacks ?? [];
  if (packs.length >= 2) {
    return packs
      .map((p) => `${num(p.qty)} khay ${trayWeightShort(p.trayKg > 0 ? p.trayKg : 1)}`)
      .join(' + ');
  }
  if (packs.length === 1) {
    const p = packs[0];
    const trayKg = p.trayKg > 0 ? p.trayKg : 1;
    return `${num(p.qty)} khay ${trayWeightShort(trayKg)}`;
  }
  if (hasLockedPack(o)) {
    return `${num(plannedPhysicalQty(o))} khay ${trayWeightShort(trayKgOf(o))}`;
  }
  return `${num(Number(o.plannedQty))} khay`;
}
