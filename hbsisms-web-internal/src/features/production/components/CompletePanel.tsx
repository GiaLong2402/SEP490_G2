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
import { formatPlannedQty, packLabelOf, plannedPhysicalQty } from '../qtyDisplay';
import type { ProductionOrder } from '../types';
import { ActionBar, HistoryCard, OverviewCard, Section, StepLayout, SuffixInput, orderHistory } from './OrderShell';

const DEFECT_REASONS = ['Rách màng', 'Sai định lượng', 'Hỏng khi đóng gói'] as const;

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
  /** UI đếm khay vật lý khi một quy cách (không phải SPLIT nhiều dòng). */
  const physicalPlanMode =
    !!order.packLocked
    || plannedPacks.length === 1
    || (!!order.finishedVariantId && plannedPacks.length < 2);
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
        setQtyOneKg(one ? String(one.qty) : '0');
        setQtyHalfKg(half ? String(half.qty) : '0');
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

  /** Đổi số đạt → giữ khớp 1kg + 0,5kg (0,5 kg chỉ số chẵn: 2 khay 0,5 = 1 đạt). */
  useEffect(() => {
    if (packMode !== 'SPLIT') return;
    const target = Number(okQty);
    if (!Number.isInteger(target) || target <= 0) return;
    const oneRaw = qtyOneKg.trim();
    const halfRaw = qtyHalfKg.trim();
    if (oneRaw === '' && halfRaw === '') return;
    if (oneRaw !== '') {
      const one = Math.max(0, Math.min(Math.floor(Number(oneRaw)) || 0, target));
      const half = (target - one) * 2;
      if (String(one) !== qtyOneKg) setQtyOneKg(String(one));
      if (String(half) !== qtyHalfKg) setQtyHalfKg(String(half));
      return;
    }
    let half = Math.max(0, Math.floor(Number(halfRaw)) || 0);
    if (half % 2 !== 0) half -= 1;
    half = Math.min(half, target * 2);
    const one = target - half / 2;
    if (String(one) !== qtyOneKg) setQtyOneKg(String(one));
    if (String(half) !== qtyHalfKg) setQtyHalfKg(String(half));
  }, [okQty, packMode]); // eslint-disable-line react-hooks/exhaustive-deps

  // Đặt trước / 1 quy cách khóa: UI theo khay vật lý; API vẫn nhận quy đổi 1 kg.
  const plan = physicalPlanMode
    ? order.packLocked
      ? plannedPhysicalQty(order)
      : Math.round(Number(order.plannedQty) / lockedTrayKg)
    : order.plannedQty;
  const packLabel = packLabelOf(order) ?? 'Khay 1 kg';
  const ok = Number(okQty);
  const bad = defectQty.trim() === '' ? 0 : Number(defectQty);
  const okValid = Number.isInteger(ok) && ok > 0 && ok <= plan;
  const badValid = Number.isInteger(bad) && bad >= 0 && bad <= plan;
  const sumOk = okValid && badValid && ok + bad === plan;
  const overPlan =
    (Number.isInteger(ok) && ok > plan)
    || (okValid && badValid && ok + bad > plan);
  const okError = !okQty.trim()
    ? undefined
    : !Number.isInteger(ok) || ok <= 0
      ? 'Nhập số khay nguyên > 0'
      : ok > plan
        ? `Không vượt kế hoạch ${num(plan)} khay`
        : badValid && ok + bad !== plan
          ? `Đạt + hỏng phải = kế hoạch ${num(plan)} (hiện ${num(ok + bad)})`
          : undefined;
  const badError = !badValid
    ? 'Số nguyên ≥ 0'
    : bad > plan
      ? `Không vượt kế hoạch ${num(plan)} khay`
      : okValid && ok + bad > plan
        ? `Đạt ${num(ok)} + hỏng ${num(bad)} vượt kế hoạch ${num(plan)}`
        : okValid && ok + bad !== plan
          ? `Đạt + hỏng phải = kế hoạch ${num(plan)} (hiện ${num(ok + bad)})`
          : undefined;
  const nOne = qtyOneKg.trim() === '' ? 0 : Number(qtyOneKg);
  const nHalf = qtyHalfKg.trim() === '' ? 0 : Number(qtyHalfKg);
  /** Quy đổi khay 1 kg: 1×1kg + 2×0,5kg = 2 (so sánh bằng số nguyên ×2 tránh lỗi float). */
  const splitWeight2 = Number.isInteger(nOne) && Number.isInteger(nHalf) ? nOne * 2 + nHalf : NaN;
  const splitWeight = Number.isFinite(splitWeight2) ? splitWeight2 / 2 : NaN;
  const splitWeightOk = okValid && splitWeight2 === ok * 2;
  const splitTyped = qtyOneKg.trim() !== '' || qtyHalfKg.trim() !== '';
  const splitValid =
    packMode !== 'SPLIT'
    || (okValid
      && Number.isInteger(nOne)
      && nOne >= 0
      && Number.isInteger(nHalf)
      && nHalf >= 0
      && nHalf % 2 === 0
      && splitWeightOk
      && (nOne > 0 || nHalf > 0));
  const packError = packUiLocked
    ? !okValid
      ? undefined
      : physicalPlanMode && !(order.finishedVariantId ?? plannedPacks[0]?.variantId)
        ? 'Lệnh thiếu quy cách đã khóa lúc kế hoạch'
        : undefined
    : packMode === 'SPLIT' && !okValid
      ? 'Nhập số khay đạt trước, rồi mới chia khay 1 kg / 0,5 kg'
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
                : packMode === 'SPLIT' && Number.isFinite(splitWeight) && splitWeight > ok
                  ? `Đang chia ${num(splitWeight)} (quy đổi 1 kg), vượt số đạt ${num(ok)}`
                  : packMode === 'SPLIT' && Number.isInteger(nHalf) && nHalf % 2 !== 0
                    ? 'Khay 0,5 kg phải số chẵn (2 khay 0,5 kg = 1 khay quy đổi 1 kg)'
                    : packMode === 'SPLIT' && !splitValid
                      ? Number.isFinite(splitWeight)
                        ? `Chia khay chưa khớp: cần đủ ${num(ok)} (quy đổi 1 kg), hiện mới ${num(splitWeight)}`
                        : `Chia khay chưa khớp số đạt ${num(ok)}`
                      : undefined;

  /** Nhập khay 1 kg → tự điền khay 0,5 kg cho đủ số đạt. */
  const setSplitOne = (raw: string) => {
    if (!okValid) {
      setQtyOneKg(raw);
      return;
    }
    if (raw.trim() === '') {
      setQtyOneKg('');
      setQtyHalfKg('');
      return;
    }
    const v = Number(raw);
    if (!Number.isFinite(v)) {
      setQtyOneKg(raw);
      return;
    }
    const one = Math.max(0, Math.min(Math.floor(v), ok));
    setQtyOneKg(String(one));
    setQtyHalfKg(String((ok - one) * 2));
  };
  /** Nhập khay 0,5 kg (chỉ số chẵn) → tự điền khay 1 kg cho đủ số đạt. */
  const setSplitHalf = (raw: string) => {
    if (!okValid) {
      setQtyHalfKg(raw);
      return;
    }
    if (raw.trim() === '') {
      setQtyOneKg('');
      setQtyHalfKg('');
      return;
    }
    const v = Number(raw);
    if (!Number.isFinite(v)) {
      setQtyHalfKg(raw);
      return;
    }
    let half = Math.max(0, Math.min(Math.floor(v), ok * 2));
    if (half % 2 !== 0) half -= 1; // không cho khay 0,5 kg lẻ
    setQtyHalfKg(String(half));
    setQtyOneKg(String(ok - half / 2));
  };
  const issuedCost = order.actualMaterialCost ?? order.estimatedMaterialCost ?? 0;
  const hasDefect = badValid && bad > 0;
  const defectReason = hasDefect ? (reason === 'Khác' ? otherReason.trim() || null : reason || null) : null;
  const reasonError = hasDefect && !defectReason ? (reason === 'Khác' ? 'Ghi lý do khác' : 'Chọn lý do hỏng') : undefined;

  /** Số khay vật lý → trừ VT đóng gói (xốp, túi…). */
  const physicalTrays = physicalPlanMode
    ? okValid
      ? ok
      : 0
    : packMode === 'SPLIT'
      ? splitValid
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
    && !!doneDate;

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
    if (packMode === 'SPLIT' && oneKgVariant && halfKgVariant) {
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
        // Đặt trước / 1 quy cách khóa: UI khay vật lý → API actualQty = quy đổi 1 kg.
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

  const aside = (
    <>
      <OverviewCard
        items={[
          ['Trạng thái', 'Đang sản xuất'],
          ['Thành phẩm', order.productName],
          ['Số lượng', formatPlannedQty(order)],
          ['Cần xong', date(order.plannedDueDate)],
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
      <Section flush title="Báo sản lượng" subtitle="Làm xong thì ghi số khay đạt và số khay hỏng">
        <div className="grid grid-cols-1 gap-px border-b border-line bg-line sm:grid-cols-3">
          <div className="bg-card px-4 py-3">
            <div className="text-small text-ink-muted">Kế hoạch</div>
            <div className="text-h1 tabular-nums">
              {num(plan)}{' '}
              <span className="text-body font-normal text-ink-faint">
                khay{physicalPlanMode ? ` · ${packLabel}` : ''}
              </span>
            </div>
          </div>
          <div className="bg-card px-4 py-3"><div className="text-small text-ink-muted">Nguyên liệu đã xuất</div><div className="text-h1 tabular-nums">{money(issuedCost)}</div></div>
          <div className="bg-card px-4 py-3"><div className="text-small text-ink-muted">Bắt đầu làm</div><div className="text-h2 tabular-nums">{dateTimeFull(issue.data?.completedAt)}</div></div>
        </div>
        <div className="grid items-end gap-3 p-4 sm:grid-cols-2 lg:grid-cols-4">
          <Field
            label="Số khay đạt"
            required
            error={touched && okError ? okError : undefined}
            tip={
              physicalPlanMode
                ? `Theo quy cách khóa (${packLabel}). Tối đa = kế hoạch ${num(plan)} khay.`
                : `Theo quy đổi khay 1 kg (BOM). Nhập đạt → hỏng tự = kế hoạch − đạt. Ví dụ đạt 8 / KH 10 → hỏng 2.`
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
            tip={`Khay hỏng lúc đang làm, chưa vào kho. Nhập đạt hoặc hỏng → ô kia tự điền cho đủ kế hoạch ${num(plan)}.`}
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
          <Field
            label="Ngày làm xong"
            required
            tip={order.packLocked ? 'Lệnh từ đơn đặt trước — lấy ngày hôm nay, không sửa.' : undefined}
          >
            {order.packLocked ? (
              <div className="flex h-10 items-center rounded-md border border-line bg-rowalt px-3 text-body tabular-nums text-ink">
                {date(todayISO())}
              </div>
            ) : (
              <DateInput max={todayISO()} value={doneDate} onChange={setDoneDate} />
            )}
          </Field>
          {hasDefect && (
          <div className="sm:col-span-3">
            <div className="mb-1.5 text-small font-medium text-ink-muted">Lý do hỏng <span className="text-red-fg">*</span> <span className="font-normal text-ink-faint">(chọn nhanh hoặc tự ghi)</span></div>
            <div role="radiogroup" aria-label="Lý do hỏng" className="flex flex-wrap items-center gap-2">
              {[...DEFECT_REASONS, 'Khác'].map((r) => (
                <button
                  key={r}
                  type="button"
                  role="radio"
                  aria-checked={reason === r}
                  onClick={() => setReason(reason === r ? '' : r)}
                  className={`inline-flex h-8 items-center gap-1 rounded-full border px-3 text-small ${reason === r ? 'border-primary bg-primary/10 font-semibold text-primary' : 'border-line bg-card text-ink-muted hover:bg-rowalt'}`}
                >
                  {reason === r && <Check size={13} aria-hidden />}{r === 'Khác' ? 'Khác…' : r}
                </button>
              ))}
              {reason === 'Khác' && <Input aria-label="Lý do khác" className="!w-64" placeholder="Ghi lý do" value={otherReason} onChange={(e) => setOtherReason(e.target.value)} />}
            </div>
            {touched && reasonError && <p className="mt-1 text-small text-red-fg">{reasonError}</p>}
          </div>
          )}
          <div className="sm:col-span-3">
            <div className="flex justify-between text-small text-ink-muted">
              <span>So với kế hoạch</span>
              <b className="text-ink">{okValid ? `${num(ok)}/${num(plan)} khay đạt · ${Math.round((ok / plan) * 100)}%` : '—'}</b>
            </div>
            <div className="mt-1.5 flex h-2.5 overflow-hidden rounded-full bg-rowalt" aria-hidden>
              <div className="bg-green-fg" style={{ width: `${okPct}%` }} />
              <div className="bg-red-fg" style={{ width: `${badPct}%` }} />
            </div>
            <div className="mt-1.5 flex gap-4 text-small text-ink-muted">
              <span className="inline-flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-sm bg-green-fg" />Đạt {okValid ? num(ok) : 0}</span>
              <span className="inline-flex items-center gap-1.5"><span className="h-2.5 w-2.5 rounded-sm bg-red-fg" />Hỏng {badValid ? num(bad) : 0}</span>
            </div>
          </div>
        </div>
      </Section>

      {packUiLocked ? (
        <Section
          title="Quy cách & VT đóng gói"
          subtitle="Đã khóa lúc kế hoạch — bước này chỉ báo đạt/hỏng; VT trừ khi báo làm xong"
        >
          <div className="space-y-3">
            <div className="rounded-md border border-line bg-rowalt/50 px-3 py-2.5 text-body">
              <div className="font-medium text-ink">
                {plannedPacks.length >= 2
                  ? `Chia ${plannedPacks.map((p) => `${num(p.qty)}×${p.packLabel || p.sku}`).join(' + ')}`
                  : `${order.finishedVariantSku ?? plannedPacks[0]?.sku ?? 'Quy cách đã khóa'} · ${packLabel || plannedPacks[0]?.packLabel || ''}`}
              </div>
              <p className="mt-1 text-small text-ink-muted">
                {physicalTrays > 0
                  ? packStockError
                    ? `VT đóng gói chưa đủ cho ${num(physicalTrays)} khay — nhập thêm trước khi báo xong`
                    : `VT đóng gói đủ · sẽ trừ theo ${num(physicalTrays)} khay vật lý khi báo làm xong`
                  : 'Nhập số khay đạt để xác nhận trừ VT đóng gói'}
              </p>
            </div>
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
        </Section>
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
              <div className="grid gap-3 sm:grid-cols-2">
                <Field
                  label="Khay 1 kg (vật lý)"
                  tip={
                    oneKgVariant
                      ? `${oneKgVariant.sku} · nhập một ô, ô kia tự đủ số đạt`
                      : 'Nhập một ô, ô kia tự đủ số đạt'
                  }
                  error={touched && packMode === 'SPLIT' && packError && !splitWeightOk ? packError : undefined}
                >
                  <SuffixInput
                    suffix="khay"
                    type="number"
                    min={0}
                    max={okValid ? ok : undefined}
                    step={1}
                    steppable
                    disabled={!okValid}
                    className="text-right"
                    placeholder={okValid ? `0–${ok}` : '…'}
                    value={qtyOneKg}
                    onChange={(e) => setSplitOne(e.target.value)}
                  />
                </Field>
                <Field
                  label="Khay 0,5 kg (vật lý)"
                  tip={
                    halfKgVariant
                      ? `${halfKgVariant.sku} · chỉ số chẵn (0, 2, 4…), tối đa ${okValid ? ok * 2 : '…'}`
                      : 'Chỉ số chẵn (0, 2, 4…)'
                  }
                  error={
                    touched && packMode === 'SPLIT' && Number.isInteger(nHalf) && nHalf % 2 !== 0
                      ? 'Phải số chẵn'
                      : undefined
                  }
                >
                  <SuffixInput
                    suffix="khay"
                    type="number"
                    min={0}
                    max={okValid ? ok * 2 : undefined}
                    step={2}
                    steppable
                    disabled={!okValid}
                    className="text-right"
                    placeholder={okValid ? `0, 2, … ${ok * 2}` : '…'}
                    value={qtyHalfKg}
                    onChange={(e) => setSplitHalf(e.target.value)}
                  />
                </Field>
              </div>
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
