import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Check, CircleAlert, PackagePlus } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { canWarehouseOps, useAuth } from '@/features/auth';
import { useUnitLabel } from '@/features/receipts';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, money, num, todayISO } from '@/shared/lib/format';
import { Alert, Button, Chip, DateInput, ErrorState, Field, InfoTip, Input, PageLoading } from '@/shared/ui';
import { productionApi } from '../api';
import { useMaterialIssue, usePackagingPreview, useProductVariants } from '../hooks';
import { packLabelOf, plannedPhysicalQty, plannedQtyParts } from '../qtyDisplay';
import type { ProductionOrder } from '../types';
import { ActionBar, HistoryCard, OverviewCard, Section, Stacked, StepLayout, SuffixInput, orderHistory } from './OrderShell';

/** Lý do hỏng khay thành phẩm — chọn nhanh hoặc tự ghi (Khác). */
const DEFECT_REASONS = ['Hỏng khi đóng gói'] as const;

type PackMode = 'ONE_KG' | 'HALF_KG' | 'SPLIT';

function isOneKgPack(label: string | null | undefined, weightG: number | null | undefined) {
  if (weightG === 1000) return true;
  if (weightG === 500) return false;
  const t = (label ?? '').toLowerCase();
  if (/0[,.]5|500g|1\/2/.test(t)) return false;
  return /1\s*kg|1000g/.test(t);
}
function isHalfKgPack(label: string | null | undefined, weightG: number | null | undefined) {
  if (weightG === 500) return true;
  if (weightG === 1000) return false;
  return /0[,.]5|500g|1\/2/.test((label ?? '').toLowerCase());
}

/** Bước 03: báo làm xong — khay đạt/hỏng, đóng gói, chi phí SX. Hao hụt NVL đã nằm trong BOM lúc lập KH/xuất. */
export function CompletePanel({ order }: { order: ProductionOrder }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { user } = useAuth();
  const canComplete = canWarehouseOps(user?.roleCode);
  const unitLabel = useUnitLabel();
  const plannedPacks = order.plannedPacks ?? [];
  const planPackLocked = plannedPacks.length > 0;
  /**
   * Đã khóa quy cách: đơn đặt trước, plannedPacks từ KH, hoặc finishedVariant đã gắn lúc KH.
   * Lệnh cũ (chưa khóa) vẫn cho chọn pack ở bước này.
   */
  const packUiLocked = !!order.packLocked || planPackLocked || !!order.finishedVariantId;
  /** Lệnh đã chia ≥2 quy cách lúc KH — báo đạt theo khay vật lý từng loại. */
  const mixPlanMode = plannedPacks.length >= 2;
  /** UI đếm khay vật lý khi một quy cách (không phải SPLIT nhiều dòng). */
  const physicalPlanMode =
    !mixPlanMode
    && (!!order.packLocked
      || plannedPacks.length === 1
      || (!!order.finishedVariantId && plannedPacks.length < 2));
  const planOneKg = mixPlanMode
    ? (plannedPacks.find((p) => p.trayKg === 1 || isOneKgPack(p.packLabel, Math.round(p.trayKg * 1000)))?.qty ?? 0)
    : 0;
  const planHalfKg = mixPlanMode
    ? (plannedPacks.find((p) => p.trayKg === 0.5 || isHalfKgPack(p.packLabel, Math.round(p.trayKg * 1000)))?.qty ?? 0)
    : 0;
  const lockedTrayKg =
    order.finishedTrayKg && order.finishedTrayKg > 0
      ? order.finishedTrayKg
      : plannedPacks.length === 1 && plannedPacks[0].trayKg > 0
        ? plannedPacks[0].trayKg
        : 1;
  const issue = useMaterialIssue(order.materialIssueId);
  const variantsQ = useProductVariants(order.productId);
  const oneKgVariant = (variantsQ.data ?? []).find((v) => isOneKgPack(v.packLabel, v.unitWeightG)) ?? null;
  const halfKgVariant = (variantsQ.data ?? []).find((v) => isHalfKgPack(v.packLabel, v.unitWeightG)) ?? null;
  const canSplit = !!oneKgVariant && !!halfKgVariant;

  const [okQty, setOkQty] = useState('');
  const [defectQty, setDefectQty] = useState('');
  const [doneDate, setDoneDate] = useState(todayISO());
  const [reason, setReason] = useState('');
  const [otherReason, setOtherReason] = useState('');
  const [touched, setTouched] = useState(false);
  const [packMode, setPackMode] = useState<PackMode>('ONE_KG');
  const [qtyOneKg, setQtyOneKg] = useState('');
  const [qtyHalfKg, setQtyHalfKg] = useState('');
  useEffect(() => {
    if (planPackLocked) {
      if (plannedPacks.length >= 2) {
        setPackMode('SPLIT');
        const one = plannedPacks.find((p) => p.trayKg === 1 || isOneKgPack(p.packLabel, Math.round(p.trayKg * 1000)));
        const half = plannedPacks.find((p) => p.trayKg === 0.5 || isHalfKgPack(p.packLabel, Math.round(p.trayKg * 1000)));
        const oneQty = one?.qty ?? 0;
        const halfQty = half?.qty ?? 0;
        setQtyOneKg(String(oneQty));
        setQtyHalfKg(String(halfQty));
        const okKg = oneQty + halfQty / 2;
        setOkQty(String(okKg));
        setDefectQty('0');
      } else if (plannedPacks.length === 1) {
        const p = plannedPacks[0];
        const half = p.trayKg === 0.5 || isHalfKgPack(p.packLabel, Math.round(p.trayKg * 1000));
        setPackMode(half ? 'HALF_KG' : 'ONE_KG');
      }
      return;
    }
    if (physicalPlanMode) return;
    if (oneKgVariant) setPackMode('ONE_KG');
    else if (halfKgVariant) setPackMode('HALF_KG');
  }, [physicalPlanMode, planPackLocked, oneKgVariant?.id, halfKgVariant?.id, order.id]); // eslint-disable-line react-hooks/exhaustive-deps

  // Đặt trước / 1 quy cách khóa: UI theo khay vật lý; API vẫn nhận quy đổi 1 kg.
  // Mix pack: plan = kg quy đổi; UI nhập khay vật lý từng loại.
  const plan = physicalPlanMode
    ? order.packLocked
      ? plannedPhysicalQty(order)
      : Math.round(Number(order.plannedQty) / lockedTrayKg)
    : Number(order.plannedQty);
  const packLabel = packLabelOf(order) ?? 'Khay 1 kg';
  const splitPrimary = packMode === 'SPLIT' || mixPlanMode;
  const nOne = qtyOneKg.trim() === '' ? NaN : Number(qtyOneKg);
  const nHalf = qtyHalfKg.trim() === '' ? NaN : Number(qtyHalfKg);
  const splitTyped = qtyOneKg.trim() !== '' || qtyHalfKg.trim() !== '';
  const splitNumsOk =
    Number.isInteger(nOne)
    && nOne >= 0
    && Number.isInteger(nHalf)
    && nHalf >= 0
    && nOne + nHalf > 0;
  const splitWeight = splitNumsOk ? nOne + nHalf * 0.5 : NaN;
  const ok = splitPrimary ? (splitNumsOk ? splitWeight : NaN) : Number(okQty);
  const bad = splitPrimary
    ? (splitNumsOk ? Math.max(0, plan - splitWeight) : NaN)
    : defectQty.trim() === ''
      ? 0
      : Number(defectQty);
  /** Đạt/hỏng theo kg quy đổi (mix) cho phép bội 0,5; khay vật lý một quy cách vẫn nguyên. */
  const okValid = splitPrimary
    ? Number.isFinite(ok) && ok > 0 && ok <= plan
    : Number.isInteger(ok) && ok > 0 && ok <= plan;
  const badValid = splitPrimary
    ? Number.isFinite(bad) && bad >= 0 && bad <= plan
    : Number.isInteger(bad) && bad >= 0 && bad <= plan;
  const sumOk = okValid && badValid && Math.abs(ok + bad - plan) < 1e-9;
  const overPlan =
    (Number.isInteger(ok) && ok > plan)
    || (okValid && badValid && ok + bad > plan);
  const okError = splitPrimary
    ? undefined
    : !okQty.trim()
      ? undefined
      : !Number.isInteger(ok) || ok <= 0
        ? 'Nhập số khay nguyên > 0'
        : ok > plan
          ? `Không vượt kế hoạch ${num(plan)} khay`
          : badValid && ok + bad !== plan
            ? `Đạt + hỏng phải = kế hoạch ${num(plan)} (hiện ${num(ok + bad)})`
            : undefined;
  const badError = splitPrimary
    ? undefined
    : !badValid
      ? 'Số nguyên ≥ 0'
      : bad > plan
        ? `Không vượt kế hoạch ${num(plan)} khay`
        : okValid && ok + bad > plan
          ? `Đạt ${num(ok)} + hỏng ${num(bad)} vượt kế hoạch ${num(plan)}`
          : okValid && ok + bad !== plan
            ? `Đạt + hỏng phải = kế hoạch ${num(plan)} (hiện ${num(ok + bad)})`
            : undefined;
  const splitValid = !splitPrimary || (splitNumsOk && okValid && sumOk);
  const packError = mixPlanMode || (packUiLocked && !splitPrimary)
    ? !okValid && splitPrimary && splitTyped
      ? !splitNumsOk
        ? 'Nhập số khay 1 kg và/hoặc 0,5 kg đạt (số nguyên ≥ 0)'
        : ok > plan
          ? `Đạt ${num(ok)} kg quy đổi vượt kế hoạch ${num(plan)}`
          : !sumOk
            ? `Đạt ${num(ok)} + hỏng ${num(bad)} phải = kế hoạch ${num(plan)} kg quy đổi`
            : undefined
      : physicalPlanMode && !(order.finishedVariantId ?? plannedPacks[0]?.variantId)
        ? 'Lệnh thiếu quy cách đã khóa lúc kế hoạch'
        : undefined
    : packMode === 'SPLIT' && (touched || splitTyped) && !splitValid
      ? !splitNumsOk
        ? 'Nhập số khay 1 kg và/hoặc 0,5 kg đạt (số nguyên ≥ 0)'
        : ok > plan
          ? `Đạt ${num(ok)} kg quy đổi vượt kế hoạch ${num(plan)}`
          : `Đạt ${num(ok)} + hỏng ${num(bad)} phải = kế hoạch ${num(plan)} kg quy đổi`
      : !okValid
        ? undefined
        : packMode === 'ONE_KG' && !oneKgVariant && !halfKgVariant
          ? 'Sản phẩm chưa có quy cách đang bán'
          : packMode === 'ONE_KG' && !oneKgVariant
            ? 'Chưa có quy cách khay 1 kg'
            : packMode === 'HALF_KG' && !halfKgVariant
              ? 'Chưa có quy cách khay 0,5 kg'
              : packMode === 'SPLIT' && !canSplit
                ? 'Cần cả quy cách 1 kg và 0,5 kg để chia'
                : undefined;

  /** Mix / SPLIT: nhập khay vật lý độc lập; kg quy đổi + hỏng tự tính. */
  const setSplitOne = (raw: string) => {
    setQtyOneKg(raw);
    const one = Math.max(0, Math.floor(Number(raw)) || 0);
    const half = Number.isInteger(nHalf) && nHalf >= 0 ? nHalf : 0;
    if (Number.isInteger(one) && one + half > 0) {
      const okKg = one + half * 0.5;
      setOkQty(String(okKg));
      setDefectQty(String(Math.max(0, plan - okKg)));
    }
  };
  const setSplitHalf = (raw: string) => {
    setQtyHalfKg(raw);
    const half = Math.max(0, Math.floor(Number(raw)) || 0);
    const one = Number.isInteger(nOne) && nOne >= 0 ? nOne : 0;
    if (one + half > 0) {
      const okKg = one + half * 0.5;
      setOkQty(String(okKg));
      setDefectQty(String(Math.max(0, plan - okKg)));
    }
  };
  const issuedCost = order.actualMaterialCost ?? order.estimatedMaterialCost ?? 0;
  /** Ngày xuất NVL (theo giờ VN) — min của Ngày làm xong với lệnh tay. */
  const issueDateISO = issue.data?.completedAt
    ? new Date(issue.data.completedAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' })
    : '';
  const today = todayISO();
  const doneDateError = order.packLocked
    ? undefined
    : !doneDate
      ? 'Chọn ngày làm xong'
      : doneDate > today
        ? 'Không được sau hôm nay'
        : issueDateISO && doneDate < issueDateISO
          ? `Không trước ngày xuất NVL (${date(issueDateISO)})`
          : undefined;
  useEffect(() => {
    if (order.packLocked || !issueDateISO) return;
    setDoneDate((prev) => (prev && prev < issueDateISO ? issueDateISO : prev || todayISO()));
  }, [issueDateISO, order.packLocked]);
  const hasDefect = badValid && bad > 0;
  const defectReason = hasDefect ? (reason === 'Khác' ? otherReason.trim() || null : reason || null) : null;
  const reasonError = hasDefect && !defectReason ? (reason === 'Khác' ? 'Ghi lý do khác' : 'Chọn lý do hỏng') : undefined;

  /** Số khay vật lý → trừ VT đóng gói (xốp, túi…). */
  const physicalTrays = physicalPlanMode
    ? okValid
      ? ok
      : 0
    : splitPrimary
      ? splitNumsOk
        ? nOne + nHalf
        : 0
      : packMode === 'HALF_KG'
        ? okValid
          ? ok * 2
          : 0
        : okValid
          ? ok
          : 0;
  const packPreview = usePackagingPreview(order.productId, physicalTrays);
  const shortPack = (packPreview.data?.materials ?? []).filter((m) => !m.sufficient);
  const packStockError =
    physicalTrays > 0 && packPreview.data && !packPreview.data.allMaterialsSufficient
      ? 'Tồn vật tư đóng gói không đủ — kiểm tra bảng bên dưới'
      : undefined;
  const openPackReceipt = () => {
    const lines = shortPack
      .map((m) => {
        const need = Math.max(0, Math.ceil(m.requiredQty - m.onHandQty));
        return need > 0 ? `${m.rawMaterialId}:${need}` : null;
      })
      .filter(Boolean)
      .join(',');
    const q = new URLSearchParams({
      new: 'raw',
      // Nhà cung cấp để người dùng tự chọn; lệnh điền sẵn vào ô "Nhập cho lệnh sản xuất".
      forOrderId: String(order.id),
      forOrder: order.code,
      purpose: 'pack',
      returnTo: `/production-orders/${order.id}`,
    });
    if (lines) q.set('lines', lines);
    navigate(`/receipts?${q.toString()}`);
  };

  const valid =
    okValid
    && badValid
    && sumOk
    && !overPlan
    && !reasonError
    && !packError
    && !packStockError
    && !!doneDate
    && !doneDateError
    && splitValid;

  /** Đạt ↔ hỏng bổ sung nhau: đạt + hỏng = kế hoạch. */
  const setOkCapped = (raw: string) => {
    if (raw.trim() === '') {
      setOkQty('');
      return;
    }
    const v = Number(raw);
    if (!Number.isFinite(v)) {
      setOkQty(raw);
      return;
    }
    // Tối thiểu 1 khay đạt để còn báo làm xong; tối đa = kế hoạch.
    const capped = Math.max(1, Math.min(Math.floor(v), plan));
    setOkQty(String(capped));
    setDefectQty(String(Math.max(0, plan - capped)));
  };
  const setBadCapped = (raw: string) => {
    if (raw.trim() === '') {
      setDefectQty('');
      return;
    }
    const v = Number(raw);
    if (!Number.isFinite(v)) {
      setDefectQty(raw);
      return;
    }
    // Hỏng tối đa plan − 1 (còn ít nhất 1 khay đạt).
    const capped = Math.max(0, Math.min(Math.floor(v), Math.max(0, plan - 1)));
    setDefectQty(String(capped));
    setOkQty(String(Math.max(1, plan - capped)));
  };
  const made = (okValid ? ok : 0) + (badValid ? bad : 0);
  const okPct = made > 0 ? Math.round(((okValid ? ok : 0) / Math.max(made, plan)) * 100) : 0;
  const badPct = made > 0 ? Math.round(((badValid ? bad : 0) / Math.max(made, plan)) * 100) : 0;

  const buildPacks = () => {
    if (physicalPlanMode) {
      const variantId = order.finishedVariantId ?? plannedPacks[0]?.variantId;
      if (!variantId) return null;
      return [{ variantId, qty: ok }];
    }
    if (splitPrimary && oneKgVariant && halfKgVariant && splitNumsOk) {
      const packs = [];
      if (nOne > 0) packs.push({ variantId: oneKgVariant.id, qty: nOne });
      if (nHalf > 0) packs.push({ variantId: halfKgVariant.id, qty: nHalf });
      return packs;
    }
    // Đạt theo quy đổi 1 kg → tất cả 0,5 kg = gấp đôi số khay vật lý.
    if (packMode === 'HALF_KG' && halfKgVariant) {
      return [{ variantId: halfKgVariant.id, qty: ok * 2 }];
    }
    const v = oneKgVariant ?? halfKgVariant ?? (variantsQ.data ?? [])[0];
    if (!v) return null;
    if (!oneKgVariant && halfKgVariant) {
      return [{ variantId: halfKgVariant.id, qty: ok * 2 }];
    }
    return [{ variantId: v.id, qty: ok }];
  };

  const complete = useAction(
    () =>
      productionApi.complete(order.id, {
        // Một quy cách khóa: UI khay vật lý → API actualQty = quy đổi 1 kg.
        // Mix/SPLIT: ok đã là kg quy đổi từ số khay vật lý.
        actualQty: physicalPlanMode ? Number((ok * lockedTrayKg).toFixed(4)) : ok,
        actualProductionCost: null,
        variantId: physicalPlanMode ? (order.finishedVariantId ?? plannedPacks[0]?.variantId ?? null) : null,
        finishedDate: order.packLocked ? todayISO() : doneDate,
        defectQty: physicalPlanMode && bad > 0 ? Number((bad * lockedTrayKg).toFixed(4)) : bad || null,
        defectReason,
        leftovers: [],
        packs: buildPacks(),
      }),
    {
      success: (r) => `Đã báo làm xong - tạo phiếu nhập ${r.finishedReceiptCode ?? ''} chờ nhập kho`,
      onDone: (r) => {
        // Ghi cache ngay → UI đổi panel không chờ poll/SSE.
        queryClient.setQueryData(['production-order', order.id], r);
        void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
        void queryClient.invalidateQueries({ queryKey: ['production-order', order.id], refetchType: 'all' });
        void queryClient.invalidateQueries({ queryKey: ['receipt'], refetchType: 'all' });
      },
    },
  );

  const qtyParts = plannedQtyParts(order);
  const aside = (
    <>
      <OverviewCard
        items={[
          ['Trạng thái', 'Đang sản xuất'],
          ['Thành phẩm', order.productName],
          ['Số lượng', <Stacked main={qtyParts.primary} sub={qtyParts.secondary ?? undefined} />],
          ...(order.packLocked
            ? ([
                ['Cần xong', date(order.plannedDueDate)],
                ...(order.salesOrderCode
                  ? ([['Đơn đặt trước', order.salesOrderCode]] as [string, string][])
                  : []),
              ] as [string, string][])
            : []),
          ['Phiếu xuất', <><span className="font-mono">{order.materialIssueCode ?? '—'}</span> · đã xuất</>],
          ['Tiền nguyên liệu', money(issuedCost)],
        ]}
      />
      <HistoryCard events={orderHistory(order, issue.data)} />
    </>
  );
  if (issue.isLoading) return <PageLoading />;
  if (issue.error) return <ErrorState error={issue.error} onRetry={issue.refetch} />;

  return (
    <StepLayout aside={aside}>
      <Section
        flush
        title="Báo sản lượng"
        subtitle={
          splitPrimary
            ? 'Nhập số khay vật lý đạt từng quy cách — hệ thống tự ra kg quy đổi và phần hỏng còn lại'
            : 'Làm xong thì ghi số khay đạt và số khay hỏng'
        }
      >
        <div className="grid grid-cols-1 gap-px border-b border-line bg-line sm:grid-cols-3">
          <div className="bg-card px-4 py-3">
            <div className="text-small text-ink-muted">Kế hoạch</div>
            <div className="text-h1 tabular-nums">
              {mixPlanMode ? (
                <>
                  {num(planOneKg + planHalfKg)}{' '}
                  <span className="text-body font-normal text-ink-faint">
                    khay · {num(planOneKg)}×1 kg + {num(planHalfKg)}×0,5 kg
                  </span>
                  <div className="mt-0.5 text-small font-normal text-ink-muted">
                    = {num(plan)} kg quy đổi
                  </div>
                </>
              ) : (
                <>
                  {num(plan)}{' '}
                  <span className="text-body font-normal text-ink-faint">
                    khay{physicalPlanMode ? ` · ${packLabel}` : ' quy đổi 1 kg'}
                  </span>
                </>
              )}
            </div>
          </div>
          <div className="bg-card px-4 py-3"><div className="text-small text-ink-muted">Nguyên liệu đã xuất</div><div className="text-h1 tabular-nums">{money(issuedCost)}</div></div>
          <div className="bg-card px-4 py-3"><div className="text-small text-ink-muted">Bắt đầu làm</div><div className="text-h2 tabular-nums">{dateTimeFull(issue.data?.completedAt)}</div></div>
        </div>
        <div className="grid items-end gap-3 p-4 sm:grid-cols-2 lg:grid-cols-4">
          {splitPrimary ? (
            <>
              <Field
                label="Đạt · khay 1 kg"
                required
                tip={mixPlanMode ? `Kế hoạch ${num(planOneKg)} khay` : oneKgVariant?.sku}
                error={touched && packError && !Number.isInteger(nOne) ? packError : undefined}
              >
                <SuffixInput
                  suffix="khay"
                  type="number"
                  min={0}
                  step={1}
                  steppable
                  className="text-right"
                  value={qtyOneKg}
                  onChange={(e) => setSplitOne(e.target.value)}
                />
              </Field>
              <Field
                label="Đạt · khay 0,5 kg"
                required
                tip={mixPlanMode ? `Kế hoạch ${num(planHalfKg)} khay` : 'Số khay 0,5 kg vật lý'}
                error={
                  (touched || qtyHalfKg.trim() !== '')
                  && qtyHalfKg.trim() !== ''
                  && (!Number.isInteger(nHalf) || nHalf < 0)
                    ? 'Số nguyên ≥ 0'
                    : undefined
                }
              >
                <SuffixInput
                  suffix="khay"
                  type="number"
                  min={0}
                  step={1}
                  steppable
                  className="text-right"
                  value={qtyHalfKg}
                  onChange={(e) => setSplitHalf(e.target.value)}
                />
              </Field>
              <Field
                label="Hỏng (kg quy đổi)"
                tip="Tự = kế hoạch kg − đạt quy đổi. Chọn lý do nếu > 0."
              >
                <div className="flex h-10 items-center justify-end rounded-md border border-line bg-rowalt px-3 text-body tabular-nums text-ink">
                  {badValid ? num(bad) : '—'}
                </div>
              </Field>
            </>
          ) : (
            <>
              <Field
                label="Số khay đạt"
                required
                error={touched && okError ? okError : undefined}
                tip={
                  physicalPlanMode
                    ? `Theo quy cách khóa (${packLabel}). Tối đa = kế hoạch ${num(plan)} khay.`
                    : `Theo quy đổi khay 1 kg (BOM). Nhập đạt → hỏng tự = kế hoạch − đạt.`
                }
              >
                <SuffixInput
                  suffix="khay"
                  type="number"
                  min={1}
                  max={plan}
                  step={1}
                  steppable
                  className="text-right"
                  value={okQty}
                  onChange={(e) => setOkCapped(e.target.value)}
                />
              </Field>
              <Field
                label="Số khay hỏng (không bắt buộc)"
                error={touched && badError ? badError : undefined}
                tip={`Đạt + hỏng = kế hoạch ${num(plan)}.`}
              >
                <SuffixInput
                  suffix="khay"
                  type="number"
                  min={0}
                  max={okValid ? Math.max(0, plan - ok) : plan}
                  step={1}
                  steppable
                  className="text-right"
                  placeholder="0"
                  value={defectQty}
                  onChange={(e) => setBadCapped(e.target.value)}
                />
              </Field>
            </>
          )}
          <Field
            label="Ngày làm xong"
            required
            error={touched ? doneDateError : undefined}
            tip={
              order.packLocked
                ? 'Lệnh từ đơn đặt trước — lấy ngày hôm nay, không sửa / backdate.'
                : issueDateISO
                  ? `Từ ngày xuất NVL (${date(issueDateISO)}) đến hôm nay.`
                  : 'Không được sau hôm nay.'
            }
          >
            {order.packLocked ? (
              <div className="flex h-10 items-center rounded-md border border-line bg-rowalt px-3 text-body tabular-nums text-ink">
                {date(today)}
              </div>
            ) : (
              <DateInput
                min={issueDateISO || undefined}
                max={today}
                value={doneDate}
                onChange={setDoneDate}
              />
            )}
          </Field>
          {splitPrimary && splitNumsOk && (
            <div className="sm:col-span-2 lg:col-span-4 text-small text-ink-muted">
              Đạt = <b className="tabular-nums text-ink">{num(ok)}</b> kg quy đổi ·{' '}
              <b className="tabular-nums text-ink">{num(nOne + nHalf)}</b> khay vật lý
              {bad > 0 ? <> · hỏng còn <b className="tabular-nums text-ink">{num(bad)}</b> kg quy đổi</> : null}
            </div>
          )}
          {(touched || splitTyped) && splitPrimary && packError && (
            <p className="sm:col-span-2 lg:col-span-4 text-small text-red-fg">{packError}</p>
          )}
          {hasDefect && (
          <div className="sm:col-span-3">
            <div className="mb-1.5 text-small font-medium text-ink-muted">Lý do hỏng <span className="text-red-fg">*</span> <span className="font-normal text-ink-faint">(chọn nhanh hoặc tự ghi)</span></div>
            <div role="radiogroup" aria-label="Lý do hỏng" className="flex max-w-md flex-col gap-1.5">
              {[...DEFECT_REASONS, 'Khác'].map((r) => (
                <button
                  key={r}
                  type="button"
                  role="radio"
                  aria-checked={reason === r}
                  onClick={() => setReason(reason === r ? '' : r)}
                  className={`inline-flex h-9 w-full items-center gap-2 rounded-md border px-3 text-left text-small ${reason === r ? 'border-primary bg-primary/10 font-semibold text-primary' : 'border-line bg-card text-ink-muted hover:bg-rowalt'}`}
                >
                  {reason === r && <Check size={13} aria-hidden />}{r === 'Khác' ? 'Khác…' : r}
                </button>
              ))}
              {reason === 'Khác' && (
                <Input
                  aria-label="Lý do khác"
                  className="w-full"
                  placeholder="Ghi lý do"
                  value={otherReason}
                  onChange={(e) => setOtherReason(e.target.value)}
                />
              )}
            </div>
            {touched && reasonError && <p className="mt-1 text-small text-red-fg">{reasonError}</p>}
          </div>
          )}
          <div className="sm:col-span-3">
            <div className="flex justify-between text-small text-ink-muted">
              <span>So với kế hoạch</span>
              <b className="text-ink">
                {okValid
                  ? splitPrimary
                    ? `${num(nOne + nHalf)}/${num(planOneKg + planHalfKg || nOne + nHalf)} khay · ${num(ok)}/${num(plan)} kg · ${Math.round((ok / plan) * 100)}%`
                    : `${num(ok)}/${num(plan)} khay đạt · ${Math.round((ok / plan) * 100)}%`
                  : '—'}
              </b>
            </div>
            <div className="mt-1.5 flex h-2.5 overflow-hidden rounded-full bg-rowalt" aria-hidden>
              <div className="bg-green-fg" style={{ width: `${okPct}%` }} />
              <div className="bg-red-fg" style={{ width: `${badPct}%` }} />
            </div>
            <div className="mt-1.5 flex gap-4 text-small text-ink-muted">
              <span className="inline-flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-sm bg-green-fg" />Đạt {okValid ? num(ok) : 0}{splitPrimary ? ' kg' : ''}</span>
              <span className="inline-flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-sm bg-red-fg" />Hỏng {badValid ? num(bad) : 0}{splitPrimary ? ' kg' : ''}</span>
            </div>
          </div>
        </div>
      </Section>

      {mixPlanMode || packUiLocked ? (
        <>
          {shortPack.length > 0 && (
            <div className="flex flex-wrap items-center gap-2 rounded-md border border-red-fg/25 bg-red-bg/40 px-3 py-2.5">
              <CircleAlert size={16} className="shrink-0 text-red-fg" aria-hidden />
              <span className="min-w-0 flex-1 text-small font-medium text-red-fg">
                Thiếu {shortPack.length} VT đóng gói
                {physicalTrays > 0 ? ` cho ${num(physicalTrays)} khay` : ''} — nhập thêm trước khi báo làm xong
              </span>
              <Button className="!h-8 !px-3 text-small" icon={<PackagePlus size={14} />} onClick={openPackReceipt}>
                Nhập hàng thiếu
              </Button>
            </div>
          )}
          {mixPlanMode && physicalTrays > 0 && packPreview.data && packPreview.data.materials.length > 0 && (
            <Section flush title="VT đóng gói sẽ trừ" subtitle={`${num(physicalTrays)} khay vật lý`}>
              <div className="overflow-x-auto p-4">
                <table className="w-full min-w-[520px] border-collapse text-body">
                  <thead>
                    <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
                      <th className="px-3 py-2 font-semibold">Vật tư</th>
                      <th className="px-3 py-2 text-right font-semibold">Cần</th>
                      <th className="px-3 py-2 text-right font-semibold">Tồn</th>
                      <th className="px-3 py-2 text-right font-semibold">TT</th>
                    </tr>
                  </thead>
                  <tbody>
                    {packPreview.data.materials.map((m) => (
                      <tr key={m.rawMaterialId} className="border-t border-line">
                        <td className="px-3 py-2 font-medium">{m.rawMaterialName}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{num(m.requiredQty)}</td>
                        <td className="px-3 py-2 text-right tabular-nums text-ink-muted">{num(m.onHandQty)}</td>
                        <td className="px-3 py-2 text-right">
                          <Chip tone={m.sufficient ? 'green' : 'red'}>{m.stockStatus}</Chip>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </Section>
          )}
        </>
      ) : (
        <Section
          flush
          title="Đóng gói thành phẩm"
          subtitle="Lệnh cũ chưa khóa quy cách lúc kế hoạch — chọn khay 1 kg / 0,5 kg tại đây"
        >
          <div className="space-y-3 p-4">
            <div role="radiogroup" aria-label="Quy cách đóng gói" className="flex flex-wrap gap-2">
              {(
                [
                  ['ONE_KG', 'Tất cả khay 1 kg', !!oneKgVariant],
                  ['HALF_KG', 'Tất cả khay 0,5 kg', !!halfKgVariant],
                  ['SPLIT', 'Chia 1 kg và 0,5 kg', canSplit],
                ] as const
              ).map(([mode, label, enabled]) => (
                <button
                  key={mode}
                  type="button"
                  role="radio"
                  aria-checked={packMode === mode}
                  disabled={!enabled}
                  onClick={() => setPackMode(mode)}
                  className={`inline-flex h-8 items-center gap-1 rounded-full border px-3 text-small disabled:cursor-not-allowed disabled:opacity-40 ${
                    packMode === mode ? 'border-primary bg-primary/10 font-semibold text-primary' : 'border-line bg-card text-ink-muted hover:bg-rowalt'
                  }`}
                >
                  {packMode === mode && <Check size={13} aria-hidden />}
                  {label}
                </button>
              ))}
            </div>
            {packMode === 'SPLIT' && (
              <p className="text-small text-ink-muted">
                Nhập số đạt từng loại ở phần <b className="text-ink">Báo sản lượng</b> phía trên.
              </p>
            )}
            {packMode === 'ONE_KG' && oneKgVariant && (
              <p className="text-small text-ink-muted">
                {okValid ? num(ok) : '…'} khay 1 kg → <span className="font-mono text-ink">{oneKgVariant.sku}</span>
                {oneKgVariant.packLabel ? ` · ${oneKgVariant.packLabel}` : ''}
              </p>
            )}
            {packMode === 'HALF_KG' && halfKgVariant && (
              <p className="text-small text-ink-muted">
                Đạt {okValid ? num(ok) : '…'} → nhập <b className="text-ink">{okValid ? num(ok * 2) : '…'} khay 0,5 kg</b>{' '}
                (<span className="font-mono">{halfKgVariant.sku}</span>)
              </p>
            )}
            {!variantsQ.isLoading && !oneKgVariant && !halfKgVariant && (
              <Alert tone="warning">Sản phẩm chưa có quy cách 1 kg / 0,5 kg đang bán — kiểm tra danh mục sản phẩm.</Alert>
            )}
            {(touched || (packMode === 'SPLIT' && splitTyped)) && packError && (
              <p className="text-small text-red-fg">{packError}</p>
            )}
            {touched && packStockError && <p className="text-small text-red-fg">{packStockError}</p>}
            {physicalTrays > 0 && (
              <div className="space-y-2 border-t border-line pt-3">
                <p className="text-small font-semibold text-ink">
                  VT đóng gói sẽ trừ · {num(physicalTrays)} khay vật lý
                </p>
                {packPreview.data && packPreview.data.materials.length > 0 && (
                  <div className="overflow-x-auto rounded-md border border-line">
                    <table className="w-full min-w-[520px] border-collapse text-body">
                      <thead>
                        <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
                          <th className="px-3 py-2 font-semibold">Vật tư</th>
                          <th className="px-3 py-2 text-right font-semibold">Cần</th>
                          <th className="px-3 py-2 text-right font-semibold">Tồn</th>
                          <th className="px-3 py-2 text-right font-semibold">TT</th>
                        </tr>
                      </thead>
                      <tbody>
                        {packPreview.data.materials.map((m) => (
                          <tr key={m.rawMaterialId} className="border-t border-line">
                            <td className="px-3 py-2 font-medium">{m.rawMaterialName}</td>
                            <td className="px-3 py-2 text-right tabular-nums">{num(m.requiredQty)}</td>
                            <td className="px-3 py-2 text-right tabular-nums text-ink-muted">{num(m.onHandQty)}</td>
                            <td className="px-3 py-2 text-right">
                              <Chip tone={m.sufficient ? 'green' : 'red'}>{m.stockStatus}</Chip>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
                {shortPack.length > 0 && (
                  <div className="flex flex-wrap items-center gap-2 rounded-md border border-red-fg/25 bg-red-bg/40 px-3 py-2.5">
                    <CircleAlert size={16} className="shrink-0 text-red-fg" aria-hidden />
                    <span className="min-w-0 flex-1 text-small font-medium text-red-fg">
                      Thiếu {shortPack.length} VT đóng gói
                    </span>
                    <Button className="!h-8 !px-3 text-small" icon={<PackagePlus size={14} />} onClick={openPackReceipt}>
                      Nhập hàng thiếu
                    </Button>
                  </div>
                )}
              </div>
            )}
          </div>
        </Section>
      )}

      <ActionBar
        actions={
          canComplete ? (
            <Button
              variant="primary"
              icon={<Check size={15} strokeWidth={2.6} />}
              disabled={!!packStockError}
              loading={complete.isPending}
              onClick={() => {
                setTouched(true);
                if (valid) complete.mutate();
              }}
            >
              Báo làm xong
            </Button>
          ) : undefined
        }
      >
        {packStockError ? (
          <span>Nhập đủ vật tư đóng gói rồi F5 / quay lại lệnh mới báo làm xong.</span>
        ) : !canComplete ? (
          <span>Chỉ nhân viên kho / Chủ / Admin được báo làm xong.</span>
        ) : null}
      </ActionBar>
    </StepLayout>
  );
}
