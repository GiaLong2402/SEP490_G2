import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Check, CircleAlert, PackagePlus } from 'lucide-react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, money, num, todayISO } from '@/shared/lib/format';
import { Button, Chip, DateInput, Field, InfoTip, Textarea } from '@/shared/ui';
import { useUnitLabel } from '@/features/receipts';
import { productionApi } from '../api';
import { useBomProducts, useMaterialPreview, usePackagingPreview } from '../hooks';
import type { FinishedPackInput, ProductionOrder, ProductionTrayOption } from '../types';
import { CancelBlockedHint, CancelOrderButton, CancelOrderModal } from './CancelOrderModal';
import { ProductPicker } from './ProductPicker';
import { ActionBar, HistoryCard, OverviewCard, Section, Stacked, StepLayout, SuffixInput, orderHistory, type OverviewItem } from './OrderShell';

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

interface PlanRow {
  key: string;
  rawId: number;
  name: string;
  code: string;
  unit: string;
  per: number;
  waste: number;
  need: number;
  stock: number;
  expired: number;
  cost: number | null;
  sufficient: boolean;
}

const round3 = (n: number) => Math.round(n * 1000) / 1000;

/** "Khay 0,5 kg" theo cân nặng; chưa nhập cân nặng thì dùng nhãn quy cách. */
export const trayName = (v: Pick<ProductionTrayOption, 'sku' | 'packLabel' | 'unitWeightG'>) =>
  v.unitWeightG ? `Khay ${num(v.unitWeightG / 1000)} kg` : (v.packLabel?.trim() || v.sku);

/**
 * Bước 01: thành phẩm + SL khay vật lý (đúng quy cách đã chọn) + check NVL kg và VT đóng gói.
 * API plannedQty vẫn là kg quy đổi (= SL × 1 hoặc × 0,5).
 */
export function PlanEditor({ order }: { order: ProductionOrder | null }) {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const queryClient = useQueryClient();
  const bumpProductionLists = () => {
    void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
    void queryClient.invalidateQueries({ queryKey: ['production-order'], refetchType: 'all' });
  };
  const { user } = useAuth();
  const canApprove = isOwnerOrAdmin(user?.roleCode);
  const unitLabel = useUnitLabel();
  const bomProducts = useBomProducts();
  const packLocked = !!order?.packLocked;
  const trayKg = order?.finishedTrayKg && order.finishedTrayKg > 0 ? order.finishedTrayKg : 1;
  const lockedPhysical =
    packLocked && order ? Math.round(Number(order.plannedQty) / trayKg) : null;
  const lockedTrayLabel =
    packLocked && order
      ? trayName({
          sku: order.finishedVariantSku ?? '',
          packLabel: order.finishedVariantPackLabel ?? order.finishedVariantSku,
          unitWeightG: Math.round(trayKg * 1000),
        })
      : null;
  /** Prefill từ Tồn kho (?productId=) khi tạo lệnh mới; vẫn sửa được. */
  const prefillProductId = !order ? (searchParams.get('productId') ?? '').trim() : '';
  const [productId, setProductId] = useState(order ? String(order.productId) : prefillProductId);
  const [qty, setQty] = useState(order ? String(order.plannedQty) : '');
  const [qtyBadInput, setQtyBadInput] = useState(false);
  /** Chỉ dùng cho lệnh đặt trước (packLocked); lệnh tay không nhập ngày. */
  const [due, setDue] = useState(order?.plannedDueDate ?? order?.suggestedDueDate ?? '');
  const [note, setNote] = useState(order?.note ?? '');
  const [touched, setTouched] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [packMode, setPackMode] = useState<PackMode>('ONE_KG');
  const [qtyOneKg, setQtyOneKg] = useState('');
  const [qtyHalfKg, setQtyHalfKg] = useState('');

  useEffect(() => {
    if (!order) return;
    setProductId(String(order.productId));
    setDue(order.plannedDueDate ?? order.suggestedDueDate ?? '');
    setNote(order.note ?? '');
    const packs = order.plannedPacks ?? [];
    if (packs.length === 1) {
      const p = packs[0];
      const half = p.trayKg === 0.5 || isHalfKgPack(p.packLabel, Math.round(p.trayKg * 1000));
      setPackMode(half ? 'HALF_KG' : 'ONE_KG');
      setQty(String(p.qty)); // khay vật lý
      setQtyOneKg(half ? '' : String(p.qty));
      setQtyHalfKg(half ? String(p.qty) : '');
    } else if (packs.length >= 2) {
      setPackMode('SPLIT');
      const one = packs.find((p) => p.trayKg === 1 || isOneKgPack(p.packLabel, Math.round(p.trayKg * 1000)));
      const half = packs.find((p) => p.trayKg === 0.5 || isHalfKgPack(p.packLabel, Math.round(p.trayKg * 1000)));
      setQtyOneKg(one ? String(one.qty) : '0');
      setQtyHalfKg(half ? String(half.qty) : '0');
      setQty(String(order.plannedQty));
    } else {
      setQty(String(order.plannedQty));
    }
  }, [order]);

  useEffect(() => {
    if (order || !prefillProductId) return;
    setProductId(prefillProductId);
  }, [order, prefillProductId]);

  /**
   * Chỉ số tự nhiên 1, 2, 3… — "1,5" / "1.5" / "0" báo sai ngay khi gõ.
   * Ô kiểu number trả value rỗng khi gõ "1,5" → đọc thêm validity.badInput để vẫn báo lỗi.
   */
  const qtyText = qty.trim();
  const qtyWhole = !qtyBadInput && /^[1-9]\d*$/.test(qtyText);
  const showQtyError = touched || qtyText !== '' || qtyBadInput;
  const promised = order?.customerPromisedDate ?? null;
  /** Đã quá ngày hẹn khách → không chặn theo ngày hẹn nữa, chọn từ hôm nay trở đi. */
  const promisedPassed = !!promised && promised < todayISO();
  /** Ngày muộn nhất được chọn: trước ngày hẹn 1 ngày; hẹn đúng hôm nay thì là hôm nay. */
  const latestDue = promisedPassed ? null : (order?.suggestedDueDate ?? promised);
  const dueTooLate = !!latestDue && !!due && due > latestDue;
  const product = bomProducts.items.find((p) => String(p.id) === productId);
  const pid = Number(productId) || 0;
  const variants = product?.variants ?? [];
  const oneKgVariant = variants.find((v) => isOneKgPack(v.packLabel, v.unitWeightG)) ?? null;
  const halfKgVariant = variants.find((v) => isHalfKgPack(v.packLabel, v.unitWeightG)) ?? null;
  const canSplit = !!oneKgVariant && !!halfKgVariant;

  useEffect(() => {
    if (packLocked) return;
    if (oneKgVariant) setPackMode((m) => (m === 'HALF_KG' && !halfKgVariant ? 'ONE_KG' : m));
    else if (halfKgVariant) setPackMode('HALF_KG');
  }, [packLocked, oneKgVariant?.id, halfKgVariant?.id]); // eslint-disable-line react-hooks/exhaustive-deps

  const nOne = qtyOneKg.trim() === '' ? NaN : Number(qtyOneKg);
  const nHalf = qtyHalfKg.trim() === '' ? NaN : Number(qtyHalfKg);
  /** Chia pack: nhập khay vật lý; kg quy đổi = 1×khay1kg + 0,5×khay0,5kg. */
  const splitOk =
    Number.isInteger(nOne)
    && nOne >= 0
    && Number.isInteger(nHalf)
    && nHalf >= 0
    && nOne + nHalf > 0;
  const splitKg = splitOk ? nOne + nHalf * 0.5 : 0;
  /** Số khay vật lý ô SL (mode một quy cách). */
  const physicalInput = qtyWhole ? Number(qtyText) : 0;
  /** Kg quy đổi gửi API / nổ BOM. */
  const n = packLocked && order
    ? Number(order.plannedQty)
    : packMode === 'SPLIT'
      ? splitKg
      : packMode === 'HALF_KG'
        ? (physicalInput > 0 ? round3(physicalInput * 0.5) : 0)
        : physicalInput;

  const buildPacks = (): FinishedPackInput[] | null => {
    if (packLocked && order?.finishedVariantId != null && lockedPhysical != null) {
      return [{ variantId: order.finishedVariantId, qty: lockedPhysical }];
    }
    if (packMode === 'SPLIT' && oneKgVariant && halfKgVariant && splitOk) {
      const packs: FinishedPackInput[] = [];
      if (nOne > 0) packs.push({ variantId: oneKgVariant.id, qty: nOne });
      if (nHalf > 0) packs.push({ variantId: halfKgVariant.id, qty: nHalf });
      return packs;
    }
    if (!(physicalInput > 0)) return null;
    if (packMode === 'HALF_KG' && halfKgVariant) {
      return [{ variantId: halfKgVariant.id, qty: physicalInput }];
    }
    if (packMode === 'ONE_KG' && oneKgVariant) {
      return [{ variantId: oneKgVariant.id, qty: physicalInput }];
    }
    if (oneKgVariant) return [{ variantId: oneKgVariant.id, qty: physicalInput }];
    if (halfKgVariant) return [{ variantId: halfKgVariant.id, qty: physicalInput }];
    return null;
  };
  const packs = buildPacks();
  const physicalTrays = packs?.reduce((s, p) => s + p.qty, 0) ?? 0;
  const packsFingerprint = (list: { variantId: number; qty: number }[] | null | undefined) =>
    (list ?? [])
      .map((p) => `${p.variantId}:${p.qty}`)
      .sort()
      .join('|');
  const dirty =
    !order ||
    (!packLocked && n !== order.plannedQty) ||
    (packLocked && (due || null) !== order.plannedDueDate) ||
    (note.trim() || null) !== (order.note ?? null) ||
    (!packLocked
      && packsFingerprint(packs)
        !== packsFingerprint(
          (order.plannedPacks ?? []).map((p) => ({ variantId: p.variantId, qty: p.qty })),
        ));
  const packPreview = usePackagingPreview(pid > 0 ? pid : null, physicalTrays);
  const shortPack = (packPreview.data?.materials ?? []).filter((m) => !m.sufficient);
  const packStockOk =
    physicalTrays <= 0 || !packPreview.data || packPreview.data.allMaterialsSufficient;
  const splitTyped = qtyOneKg.trim() !== '' || qtyHalfKg.trim() !== '';
  const halfOdd =
    qtyHalfKg.trim() !== '' && (!Number.isInteger(nHalf) || nHalf < 0);
  const packError =
    !packLocked && packMode !== 'SPLIT' && physicalInput > 0 && !packs
      ? 'Chọn quy cách khay (1 kg / 0,5 kg)'
      : physicalTrays > 0 && packPreview.data && !packPreview.data.allMaterialsSufficient
        ? 'Tồn vật tư đóng gói không đủ — kiểm tra bảng bên dưới'
        : undefined;

  const preview = useMaterialPreview(
    pid > 0 ? pid : null,
    n > 0 ? n : 0,
    packLocked ? (order?.finishedVariantId ?? null) : null,
  );
  const previewRows: PlanRow[] = (preview.data?.materials ?? []).map((m) => ({
    key: String(m.rawMaterialId),
    rawId: Number(m.rawMaterialId),
    name: m.rawMaterialName,
    code: m.rawMaterialCode,
    unit: m.unit,
    per: m.bomQtyPerUnit,
    waste: Number(m.wastePercent ?? 0),
    need: m.requiredQty,
    stock: m.onHandQty,
    expired: Number(m.expiredQty ?? 0),
    cost: m.lineEstimatedCost,
    sufficient: m.sufficient,
  }));
  const snapshotRows: PlanRow[] = (order?.materials ?? []).map((m) => ({
    key: String(m.id),
    rawId: Number(m.rawMaterialId),
    name: m.rawMaterialName,
    code: m.rawMaterialCode,
    unit: m.unit,
    per: m.bomQtyPerUnit,
    waste: Number(m.wastePercent ?? 0),
    need: m.requiredQty,
    stock: m.onHandQty,
    expired: 0,
    cost: m.lineEstimatedCost,
    sufficient: m.sufficient,
  }));
  const live = preview.isSuccess && previewRows.length > 0;
  const rows: PlanRow[] = live || dirty ? previewRows : snapshotRows;
  const enough = rows.filter((r) => r.sufficient).length;
  const allEnough = rows.length > 0 && enough === rows.length && packStockOk && !!packs;
  const materialTotal = rows.reduce((s, r) => s + (r.cost ?? 0), 0);
  const packMaterials = packPreview.data?.materials ?? [];
  const packTotal = packMaterials.reduce((s, m) => s + (m.lineEstimatedCost ?? 0), 0);
  const noBom = !!productId && bomProducts.items.length > 0 && !product;
  /**
   * Giá vốn tạm / khay vật lý đã chọn:
   * (NVL ÷ kg quy đổi) × cân nặng khay + (VT ÷ số khay vật lý).
   * Mode một quy cách 0,5 kg ≡ (NVL + VT) ÷ số khay.
   */
  const costPerKgMat = n > 0 ? materialTotal / n : 0;
  const costPerPhysPack = physicalTrays > 0 ? packTotal / physicalTrays : 0;
  const unitForTray = (trayKg: number) =>
    n > 0 ? Math.round(costPerKgMat * trayKg + costPerPhysPack) : null;
  const unitOneKg = unitForTray(1);
  const unitHalfKg = unitForTray(0.5);
  const showUnitOneKg = packLocked
    ? trayKg >= 0.999
    : packMode === 'ONE_KG' || (packMode === 'SPLIT' && splitOk && nOne > 0);
  const showUnitHalfKg = packLocked
    ? trayKg > 0 && trayKg <= 0.501
    : packMode === 'HALF_KG' || (packMode === 'SPLIT' && splitOk && nHalf > 0);

  const errors = {
    product: !(pid > 0) ? 'Chọn thành phẩm' : noBom ? 'Sản phẩm chưa có định mức nguyên liệu (BOM)' : undefined,
    qty: packLocked || packMode === 'SPLIT'
      ? undefined
      : qtyWhole
        ? undefined
        : qtyText === '' && !qtyBadInput
          ? packMode === 'HALF_KG'
            ? 'Nhập số khay 0,5 kg'
            : 'Nhập số khay 1 kg'
          : 'Chỉ nhập số nguyên: 1, 2, 3…',
    pack: packError,
    due: !due
      ? packLocked
        ? 'Nhập ngày cần hoàn thành'
        : undefined
      : dueTooLate
        ? promised === todayISO()
          ? 'Khách hẹn giao hôm nay, cần hoàn thành trong hôm nay'
          : `Phải trước ngày hẹn giao cho khách (${date(promised)})`
        : promisedPassed && due < todayISO()
          ? 'Không chọn ngày quá khứ'
          : undefined,
  };
  const valid =
    !errors.product
    && !errors.qty
    && !errors.due
    && !errors.pack
    && !halfOdd
    && (packLocked || !!packs);
  /** Một quy cách → gửi variantId (API cũ cũng gắn finishedVariant); chia → chỉ packs. */
  const singleVariantId =
    packLocked
      ? (order?.finishedVariantId ?? null)
      : packs?.length === 1
        ? packs[0].variantId
        : null;
  const body = {
    plannedQty: n,
    // Lệnh tay: không gửi ngày. Lệnh đặt trước: bắt buộc ngày ≤ hẹn khách.
    plannedDueDate: packLocked ? due || null : null,
    note: note.trim() || null,
    estimatedProductionCost: null as number | null,
    variantId: singleVariantId,
    packs,
  };
  const persist = () =>
    order ? productionApi.update(order.id, body) : productionApi.create({ productId: pid, ...body });

  const assertPackLocked = (r: { code: string; plannedPacks?: { variantId: number }[] | null; finishedVariantId?: number | null }) => {
    const locked = (r.plannedPacks?.length ?? 0) > 0 || r.finishedVariantId != null;
    if (!locked) {
      throw new Error(
        packs && packs.length > 1
          ? `Lệnh ${r.code}: chế độ chia khay cần API mới (plannedPacks). Restart backend rồi tạo lại.`
          : `Lệnh ${r.code} chưa gắn quy cách — mở lại lệnh, chọn khay rồi Lưu lại (hoặc restart API nếu vẫn lỗi).`,
      );
    }
  };
  const save = useAction(persist, {
    success: (r) => (order ? `Đã lưu lệnh ${r.code}` : `Đã tạo lệnh ${r.code} - đang ở trạng thái Nháp`),
    onDone: (r) => {
      assertPackLocked(r);
      bumpProductionLists();
      if (!order) navigate(`/production-orders/${r.id}`, { replace: true });
    },
  });
  const approve = useAction(
    async () => {
      const saved = dirty ? await persist() : order!;
      assertPackLocked(saved);
      return productionApi.approve(saved.id);
    },
    {
      success: (r) => `Đã duyệt lệnh ${r.code} - tạo phiếu xuất ${r.materialIssueCode ?? ''}`,
      onDone: (r) => {
        bumpProductionLists();
        if (!order) navigate(`/production-orders/${r.id}`, { replace: true });
      },
    },
  );
  const shortNvl = rows.filter((x) => !x.sufficient);
  /** Một nút → màn nhập kho, prefill cả NVL kg + VT đóng gói đang thiếu. */
  const openShortageReceipt = async () => {
    const nvlLines = shortNvl.map(
      (x) => `${x.rawId}:${Math.ceil((x.need - x.stock) * 1000) / 1000}`,
    );
    const packLines = shortPack
      .map((m) => {
        const need = Math.max(0, Math.ceil(m.requiredQty - m.onHandQty));
        return need > 0 ? `${m.rawMaterialId}:${need}` : null;
      })
      .filter(Boolean) as string[];
    const lines = [...nvlLines, ...packLines].join(',');
    let code = order?.code ?? 'LSX-moi';
    let returnId = order?.id;
    if (valid && (dirty || !order)) {
      const r = await persist();
      code = r.code;
      returnId = r.id;
      bumpProductionLists();
      if (!order) navigate(`/production-orders/${r.id}`, { replace: true });
    }
    const q = new URLSearchParams({
      new: 'raw',
      forOrder: code,
      returnTo: returnId ? `/production-orders/${returnId}` : '/production-orders/new',
    });
    if (lines) q.set('lines', lines);
    // Nhà cung cấp để người dùng tự chọn; lệnh điền sẵn vào ô "Nhập cho lệnh sản xuất".
    if (returnId) q.set('forOrderId', String(returnId));
    navigate(`/receipts?${q.toString()}`);
  };
  const toReceipt = useAction(openShortageReceipt, {
    success: valid && (dirty || !order) ? () => 'Đã lưu lệnh — mở phiếu nhập hàng thiếu' : undefined,
  });
  const hasShortage = shortNvl.length > 0 || shortPack.length > 0;
  const cancel = useAction((reason: string) => productionApi.cancel(order!.id, reason), {
    success: (r) => `Đã hủy lệnh ${r.code}`,
    onDone: () => {
      bumpProductionLists();
      setCancelling(false);
    },
  });
  const run = (fn: () => void) => {
    setTouched(true);
    if (valid) fn();
  };

  const emptyHint = !productId
    ? 'Chọn thành phẩm để xem nguyên liệu cần dùng'
    : preview.isLoading
      ? 'Đang tính...'
      : preview.isError
        ? 'Không xem trước được nguyên liệu — thử lại hoặc lưu lệnh'
            : n > 0
          ? 'Sản phẩm chưa có định mức nguyên liệu'
          : packMode === 'SPLIT'
            ? 'Nhập số khay 1 kg và 0,5 kg để tính nguyên liệu'
            : packMode === 'HALF_KG'
              ? 'Nhập số khay 0,5 kg'
              : 'Nhập số khay 1 kg';

  const aside = (
    <>
      <OverviewCard
        items={[
          ['Trạng thái', order ? 'Nháp' : 'Nháp (chưa lưu)'],
          ['Thành phẩm', product?.name ?? order?.productName ?? '—'],
          [
            'SL kế hoạch',
            packLocked && lockedPhysical != null
              ? <Stacked main={`${num(lockedPhysical)} khay`} sub={lockedTrayLabel ?? undefined} />
              : packMode === 'SPLIT' && splitOk
                ? <Stacked main={`${num(physicalTrays)} khay vật lý`} sub={`${num(nOne)}×1 kg + ${num(nHalf)}×0,5 kg · ${num(n)} kg quy đổi`} />
                : physicalInput > 0 && packMode === 'HALF_KG'
                  ? <Stacked main={`${num(physicalInput)} khay 0,5 kg`} sub={`${num(n)} kg quy đổi`} />
                  : physicalInput > 0
                    ? <Stacked main={`${num(physicalInput)} khay 1 kg`} sub={`${num(n)} kg quy đổi`} />
                    : '—',
          ],
          ...(packLocked && order?.salesOrderCode
            ? ([['Đơn đặt trước', order.salesOrderCode, <CancelBlockedHint order={order} />]] as OverviewItem[])
            : []),
          ...(packLocked
            ? ([
                ['Cần xong', date(due || null)],
                ...(promised ? ([['Hẹn khách', date(promised)]] as [string, string][]) : []),
              ] as [string, string][])
            : []),
          ['Tiền NVL theo kg (tạm)', money(materialTotal)],
          ...(physicalTrays > 0
            ? ([['Tiền VT đóng gói (tạm)', money(packTotal)]] as [string, string][])
            : []),
        ]}
        footer={[
          <>
            Giá vốn tạm
            <InfoTip label="Công thức giá vốn tạm">
              <p>
                Theo khay đã chọn: (tiền NVL ÷ kg quy đổi) × cân nặng khay + (tiền VT ÷ số khay vật lý).
              </p>
              <p>Ví dụ khay 0,5 kg: NVL cho 0,5 kg + 1 suất VT — hoặc (NVL + VT) ÷ số khay khi chỉ làm 0,5 kg.</p>
            </InfoTip>
          </>,
          n > 0 && (showUnitOneKg || showUnitHalfKg) ? (
            <span className="inline-flex flex-col items-end gap-1">
              {showUnitOneKg && (
                <span>
                  <b className="text-h1 tabular-nums text-ink">{money(unitOneKg)}</b>
                  <span className="text-ink-muted"> / khay 1 kg</span>
                </span>
              )}
              {showUnitHalfKg && (
                <span>
                  <b className="text-h1 tabular-nums text-ink">{money(unitHalfKg)}</b>
                  <span className="text-ink-muted"> / khay 0,5 kg</span>
                </span>
              )}
            </span>
          ) : (
            <b className="text-h1 tabular-nums text-ink">—</b>
          ),
        ]}
      />
      <HistoryCard events={orderHistory(order)} />
    </>
  );

  return (
    <StepLayout aside={aside}>
      <Section
        title="Thông tin lệnh"
        subtitle={
          packLocked
            ? 'Số lượng và quy cách lấy theo đơn đặt trước'
            : undefined
        }
      >
        <div className="grid items-start gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="sm:col-span-2 lg:col-span-4">
            <div className="mb-1 text-small font-medium text-ink-muted">
              Thành phẩm <span className="text-red-fg">*</span>
            </div>
            <ProductPicker
              value={productId}
              onChange={setProductId}
              items={bomProducts.items}
              loading={bomProducts.loading}
              forbidden={false}
              disabled={!!order}
              invalid={touched && !!errors.product}
              selectedSub={
                productId
                  ? packLocked && lockedTrayLabel
                    ? lockedTrayLabel
                    : noBom
                      ? 'chưa có định mức nguyên liệu'
                      : 'đã có định mức nguyên liệu'
                  : undefined
              }
              fallbackName={order?.productName}
              fallbackCode={order?.productCode}
            />
            {touched && errors.product && <p className="mt-1 text-small text-red-fg">{errors.product}</p>}
          </div>
          {packLocked ? (
            <Field
              className="lg:col-span-2"
              label="Số lượng / quy cách"
              tip="Khóa theo đơn đặt trước — không đổi sau khi tạo lệnh."
            >
              <div className="flex h-[34px] items-center rounded-sm border border-line bg-rowalt px-2.5 text-body tabular-nums text-ink">
                {num(lockedPhysical)} khay · {lockedTrayLabel}
              </div>
            </Field>
          ) : null}
          {!packLocked && !!productId && (
            <div className="sm:col-span-2 lg:col-span-4 space-y-2">
              <div className="text-small font-medium text-ink-muted">
                Quy cách khay <span className="text-red-fg">*</span>
              </div>
              <div role="radiogroup" aria-label="Quy cách đóng gói" className="flex flex-wrap gap-2">
                {(
                  [
                    ['ONE_KG', 'Tất cả khay 1 kg', !!oneKgVariant],
                    ['HALF_KG', 'Tất cả khay 0,5 kg', !!halfKgVariant],
                    ['SPLIT', 'Chia 1 kg + 0,5 kg', canSplit],
                  ] as const
                ).map(([mode, label, enabled]) => (
                  <button
                    key={mode}
                    type="button"
                    disabled={!enabled}
                    aria-pressed={packMode === mode}
                    className={`rounded-md border px-3 py-1.5 text-small font-medium transition ${
                      packMode === mode
                        ? 'border-primary bg-primary-soft text-primary'
                        : 'border-line bg-card text-ink-muted hover:border-primary/40'
                    } disabled:cursor-not-allowed disabled:opacity-40`}
                    onClick={() => {
                      setPackMode(mode);
                      if (mode === 'SPLIT' && splitOk) setQty(String(splitKg));
                    }}
                  >
                    {label}
                  </button>
                ))}
              </div>
              {(touched || splitTyped) && errors.pack && <p className="text-small text-red-fg">{errors.pack}</p>}
            </div>
          )}
          {!packLocked && !!productId && packMode !== 'SPLIT' ? (
            <Field
              label={packMode === 'HALF_KG' ? 'Số khay 0,5 kg' : 'Số khay 1 kg'}
              required
              error={showQtyError ? errors.qty : undefined}
              tip={
                packMode === 'HALF_KG'
                  ? 'Số khay vật lý 0,5 kg (vd. 5 khay → 2,5 kg quy đổi cho BOM).'
                  : 'Số khay vật lý 1 kg (trùng kg quy đổi BOM).'
              }
            >
              <SuffixInput
                suffix={packMode === 'HALF_KG' ? 'khay 0,5 kg' : 'khay 1 kg'}
                type="number"
                min={1}
                step={1}
                steppable
                aria-invalid={showQtyError && !!errors.qty ? true : undefined}
                className="text-right"
                value={qty}
                onInput={(e) => setQtyBadInput(e.currentTarget.validity.badInput)}
                onChange={(e) => setQty(e.target.value)}
              />
            </Field>
          ) : null}
          {!packLocked && !!productId && packMode === 'SPLIT' && canSplit ? (
            <div className="sm:col-span-2 lg:col-span-4 space-y-2">
              <div className="text-small font-medium text-ink-muted">
                Số lượng khay dự kiến <span className="text-red-fg">*</span>
              </div>
              <div className="grid gap-3 sm:grid-cols-2">
                <Field
                  label="Khay 1 kg (vật lý)"
                  required
                  tip={oneKgVariant ? oneKgVariant.sku : undefined}
                >
                  <SuffixInput
                    suffix="khay"
                    type="number"
                    min={0}
                    step={1}
                    steppable
                    className="text-right"
                    value={qtyOneKg}
                    onChange={(e) => {
                      const raw = e.target.value;
                      setQtyOneKg(raw);
                      const one = Math.max(0, Math.floor(Number(raw)) || 0);
                      const half = Number.isInteger(nHalf) && nHalf >= 0 ? nHalf : 0;
                      if (Number.isInteger(one) && one + half > 0) {
                        setQty(String(round3(one + half * 0.5)));
                      }
                    }}
                  />
                </Field>
                <Field
                  label="Khay 0,5 kg (vật lý)"
                  required
                  tip="Số khay 0,5 kg — 1 khay = 0,5 kg quy đổi BOM"
                  error={halfOdd ? 'Chỉ nhập số nguyên ≥ 0' : undefined}
                >
                  <SuffixInput
                    suffix="khay"
                    type="number"
                    min={0}
                    step={1}
                    steppable
                    className="text-right"
                    value={qtyHalfKg}
                    onChange={(e) => {
                      const raw = e.target.value;
                      setQtyHalfKg(raw);
                      const half = Math.max(0, Math.floor(Number(raw)) || 0);
                      const one = Number.isInteger(nOne) && nOne >= 0 ? nOne : 0;
                      if (one + half > 0) setQty(String(round3(one + half * 0.5)));
                    }}
                  />
                </Field>
              </div>
              {splitOk && (
                <p className="text-small text-ink-muted">
                  = <b className="tabular-nums text-ink">{num(n)}</b> kg quy đổi (BOM) ·{' '}
                  <b className="tabular-nums text-ink">{num(nOne + nHalf)}</b> khay vật lý (VT đóng gói)
                </p>
              )}
              {showQtyError && errors.qty ? (
                <p className="text-small text-red-fg">{errors.qty}</p>
              ) : null}
            </div>
          ) : null}
          {packLocked && (
            <Field
              className="lg:col-span-2"
              label="Ngày cần hoàn thành"
              required
              error={touched || due ? errors.due : undefined}
              hint={promisedPassed ? `Đã quá ngày hẹn khách ${date(promised)}, chọn từ hôm nay trở đi` : undefined}
              tip={
                !promised || promisedPassed ? (
                  'Ngày xưởng cần làm xong lệnh này'
                ) : promised === todayISO() ? (
                  'Khách hẹn giao hôm nay, cần hoàn thành trong hôm nay'
                ) : (
                  <>
                    <span className="block">Cần hoàn thành trước ngày hẹn giao cho khách ({date(promised)})</span>
                    <span className="block">Có thể đổi nhưng phải hoàn thành trước ngày hẹn giao cho khách</span>
                  </>
                )
              }
            >
              <DateInput
                min={todayISO()}
                max={latestDue ?? undefined}
                value={due}
                onChange={setDue}
              />
            </Field>
          )}
          <div className="sm:col-span-2 lg:col-span-4">
            <Field label="Ghi chú sản xuất (không bắt buộc)">
              <Textarea
                rows={2}
                value={note}
                onChange={(e) => setNote(e.target.value)}
                placeholder=""
              />
            </Field>
          </div>
        </div>
      </Section>

      <Section
        flush
        title="Nguyên liệu theo kg"
        subtitle={
          n > 0
            ? packMode === 'SPLIT'
              ? `Định mức cho ${num(n)} kg quy đổi (= ${num(nOne)}×1 kg + ${num(nHalf)}×0,5 kg). VT đóng gói theo ${num(nOne + nHalf)} khay vật lý.`
              : `Định mức cho ${num(n)} khay quy đổi 1 kg (đã cộng hao hụt). VT đóng gói kiểm tra bên dưới.`
            : packMode === 'SPLIT'
              ? 'Nhập số khay 1 kg / 0,5 kg để tính nguyên liệu'
              : 'Nhập số lượng để tính nguyên liệu theo kg'
        }
        right={
          productId ? (
            <Link to={`/products/${productId}`} className="text-small font-medium text-primary hover:underline">
              Xem định mức →
            </Link>
          ) : undefined
        }
      >
        <div className="overflow-x-auto">
          <table className="w-full min-w-[760px] border-collapse text-body">
            <thead>
              <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
                <th className="px-4 py-2.5 font-semibold">Nguyên liệu</th>
                <th className="px-3 py-2.5 text-right font-semibold">Định mức / kg</th>
                <th className="px-3 py-2.5 text-right font-semibold">Hao hụt</th>
                <th className="px-3 py-2.5 text-right font-semibold">Cần dùng</th>
                <th className="w-[230px] px-3 py-2.5 font-semibold">Tồn kho</th>
                <th className="px-3 py-2.5 text-right font-semibold">Tạm tính</th>
                <th className="px-4 py-2.5 font-semibold">Trạng thái</th>
              </tr>
            </thead>
            <tbody>
              {rows.length === 0 && (
                <tr>
                  <td colSpan={7} className="px-4 py-8 text-center text-ink-muted">
                    {emptyHint}
                  </td>
                </tr>
              )}
              {rows.map((r) => {
                const after = round3(r.stock - r.need);
                const pct = r.stock > 0 ? Math.min(100, (r.need / r.stock) * 100) : 100;
                return (
                  <tr key={r.key} className="border-t border-line align-middle">
                    <td className="px-4 py-3">
                      <div className="font-medium">{r.name}</div>
                      <div className="num text-small text-ink-faint">{r.code}</div>
                    </td>
                    <td className="px-3 py-3 text-right tabular-nums">
                      {num(r.per)} {unitLabel(r.unit)}
                    </td>
                    <td className="px-3 py-3 text-right tabular-nums">{num(r.waste ?? 0)}%</td>
                    <td className="px-3 py-3 text-right font-semibold tabular-nums">
                      {num(r.need)} {unitLabel(r.unit)}
                    </td>
                    <td className="px-3 py-3">
                      <div className="tabular-nums">
                        {num(r.stock)} {unitLabel(r.unit)}
                      </div>
                      <div className="mt-1 h-1.5 overflow-hidden rounded-full bg-rowalt">
                        <div
                          className={`h-full rounded-full ${r.sufficient ? 'bg-green-fg' : 'bg-red-fg'}`}
                          style={{ width: `${pct}%` }}
                        />
                      </div>
                      <div className={`mt-1 text-small ${after < 0 ? 'text-red-fg' : 'text-ink-faint'}`}>
                        {after < 0
                          ? `Thiếu ${num(-after)} ${unitLabel(r.unit)}`
                          : `Dùng xong còn ${num(after)} ${unitLabel(r.unit)}`}
                      </div>
                    </td>
                    <td className="px-3 py-3 text-right tabular-nums">{money(r.cost)}</td>
                    <td className="px-4 py-3">
                      {r.sufficient ? <Chip tone="green">Đủ</Chip> : <Chip tone="red">Thiếu</Chip>}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line px-4 py-2.5 text-small text-ink-muted">
          <span>
            {live
              ? 'Đối chiếu theo tồn dùng được hiện tại'
              : order
                ? `Đã đối chiếu tồn kho lúc ${dateTimeFull(order.createdAt)}`
                : 'Đang đối chiếu tồn kho...'}
          </span>
          <span className="inline-flex items-center gap-1">
            {rows.length} nguyên liệu · Tạm tính <b className="tabular-nums text-ink">{money(materialTotal)}</b>
            <InfoTip label="Ghi chú tạm tính">
              NVL theo kg (cá, mực…). VT đóng gói có bảng riêng bên dưới (định mức theo khay vật lý).
              Tiền tạm theo giá vốn bình quân / giá lô; xuất kho (bước 2): lô hạn gần trước + giá vốn bình quân.
            </InfoTip>
          </span>
        </div>
      </Section>

      {physicalTrays > 0 && (
        <Section
          flush
          title="Vật tư đóng gói"
          subtitle={`Theo ${num(physicalTrays)} khay vật lý đã khóa. Thiếu VT thì không lưu / duyệt được.`}
        >
          {packPreview.isLoading && <p className="px-4 py-3 text-small text-ink-faint">Đang tính định mức đóng gói…</p>}
          {packPreview.error && (
            <p className="px-4 py-3 text-small text-amber-fg">Không lấy được xem trước VT đóng gói — thử lại.</p>
          )}
          {packPreview.data && packPreview.data.materials.length === 0 && (
            <p className="px-4 py-3 text-small text-ink-faint">BOM không có dòng đếm (xốp, túi…) — không trừ thêm.</p>
          )}
          {packPreview.data && packPreview.data.materials.length > 0 && (
            <>
              <div className="overflow-x-auto">
                <table className="w-full min-w-[760px] border-collapse text-body">
                  <thead>
                    <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
                      <th className="px-4 py-2.5 font-semibold">Vật tư</th>
                      <th className="px-3 py-2.5 text-right font-semibold">Định mức / khay</th>
                      <th className="px-3 py-2.5 text-right font-semibold">Hao hụt</th>
                      <th className="px-3 py-2.5 text-right font-semibold">Cần dùng</th>
                      <th className="w-[230px] px-3 py-2.5 font-semibold">Tồn kho</th>
                      <th className="px-3 py-2.5 text-right font-semibold">Tạm tính</th>
                      <th className="px-4 py-2.5 font-semibold">Trạng thái</th>
                    </tr>
                  </thead>
                  <tbody>
                    {packMaterials.map((m) => {
                      const after = round3(m.onHandQty - m.requiredQty);
                      const pct = m.onHandQty > 0 ? Math.min(100, (m.requiredQty / m.onHandQty) * 100) : 100;
                      return (
                        <tr key={m.rawMaterialId} className="border-t border-line align-middle">
                          <td className="px-4 py-3">
                            <div className="font-medium text-ink">{m.rawMaterialName}</div>
                            <div className="font-mono text-small text-ink-faint">{m.rawMaterialCode}</div>
                          </td>
                          <td className="px-3 py-3 text-right tabular-nums">
                            {num(m.bomQtyPerUnit)} {unitLabel(m.unit)}
                          </td>
                          <td className="px-3 py-3 text-right tabular-nums">{num(m.wastePercent ?? 0)}%</td>
                          <td className="px-3 py-3 text-right font-semibold tabular-nums">
                            {num(m.requiredQty)} {unitLabel(m.unit)}
                          </td>
                          <td className="px-3 py-3">
                            <div className="tabular-nums">
                              {num(m.onHandQty)} {unitLabel(m.unit)}
                            </div>
                            <div className="mt-1 h-1.5 overflow-hidden rounded-full bg-rowalt">
                              <div
                                className={`h-full rounded-full ${m.sufficient ? 'bg-green-fg' : 'bg-red-fg'}`}
                                style={{ width: `${pct}%` }}
                              />
                            </div>
                            <div className={`mt-1 text-small ${after < 0 ? 'text-red-fg' : 'text-ink-faint'}`}>
                              {after < 0
                                ? `Thiếu ${num(-after)} ${unitLabel(m.unit)}`
                                : `Dùng xong còn ${num(after)} ${unitLabel(m.unit)}`}
                            </div>
                          </td>
                          <td className="px-3 py-3 text-right tabular-nums">{money(m.lineEstimatedCost)}</td>
                          <td className="px-4 py-3">
                            {m.sufficient ? <Chip tone="green">Đủ</Chip> : <Chip tone="red">Thiếu</Chip>}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-line px-4 py-2.5 text-small text-ink-muted">
                <span>Định mức theo số khay vật lý đã khóa (không theo kg quy đổi).</span>
                <span className="inline-flex items-center gap-1">
                  {packMaterials.length} vật tư · Tạm tính{' '}
                  <b className="tabular-nums text-ink">{money(packTotal)}</b>
                </span>
              </div>
            </>
          )}
        </Section>
      )}

      {hasShortage && (
        <div className="flex flex-wrap items-center gap-2 rounded-md border border-red-fg/25 bg-red-bg/40 px-4 py-3">
          <CircleAlert size={16} className="shrink-0 text-red-fg" aria-hidden />
          <span className="min-w-0 flex-1 text-small font-medium text-red-fg">
            {[
              shortNvl.length > 0 ? `${shortNvl.length} NVL theo kg` : null,
              shortPack.length > 0 ? `${shortPack.length} VT đóng gói` : null,
            ]
              .filter(Boolean)
              .join(' · ')}{' '}
            đang thiếu — mở nhập kho (điền sẵn số cần), nhập xong quay lại lệnh
          </span>
          <Button
            className="!h-8 !px-3 text-small"
            icon={<PackagePlus size={14} />}
            loading={toReceipt.isPending}
            onClick={() => toReceipt.mutate()}
          >
            Nhập hàng thiếu
          </Button>
        </div>
      )}

      <ActionBar
        stacked
        actions={
          <>
            {order && <CancelOrderButton order={order} onClick={() => setCancelling(true)} />}
            <Button
              loading={save.isPending}
              disabled={(!!order && !dirty) || !packStockOk || !packs}
              title={
                !packs
                  ? 'Chọn quy cách khay trước'
                  : !packStockOk
                    ? 'Nhập đủ VT đóng gói trước khi lưu'
                    : undefined
              }
              onClick={() => run(() => save.mutate())}
            >
              Lưu lệnh
            </Button>
            {canApprove && (
              <Button
                variant="primary"
                icon={<Check size={15} strokeWidth={2.6} />}
                disabled={!allEnough}
                title={
                  !allEnough
                    ? 'Cần đủ NVL theo kg và VT đóng gói mới duyệt được'
                    : undefined
                }
                loading={approve.isPending}
                onClick={() => run(() => approve.mutate())}
              >
                Duyệt lệnh sản xuất
              </Button>
            )}
          </>
        }
      >
        {rows.length > 0 && allEnough ? (
          <span className="inline-flex items-center gap-1.5 text-body font-semibold text-green-fg">
            <Check size={15} strokeWidth={2.6} aria-hidden />
            Đủ NVL theo kg và VT đóng gói — có thể duyệt
          </span>
        ) : rows.length > 0 ? (
          <span className="text-body text-red-fg">
            <span className="font-semibold">Chưa duyệt được</span>
            {!packs ? ' — chưa chọn quy cách khay' : ' — dùng «Nhập hàng thiếu» phía trên rồi quay lại'}
          </span>
        ) : null}
      </ActionBar>

      {order && (
        <CancelOrderModal
          order={order}
          open={cancelling}
          message="Lệnh chờ duyệt sẽ chuyển sang Đã hủy."
          loading={cancel.isPending}
          onConfirm={(reason) => cancel.mutate(reason)}
          onClose={() => setCancelling(false)}
        />
      )}
    </StepLayout>
  );
}
