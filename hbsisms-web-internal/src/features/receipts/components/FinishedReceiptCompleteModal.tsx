import { useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useFinishedWarehouses } from '@/features/warehouses';
import { useAction } from '@/shared/api/useAction';
import { date, money, num, todayISO } from '@/shared/lib/format';
import { Alert, Button, DateInput, Field, Input, Modal } from '@/shared/ui';
import { receiptsApi } from '../api';
import { locationMatchesPreferred, preferredFinishedZones } from '../preferredFinishedZones';
import type { ReceiptListItem } from '../types';
import { LocationPicker } from './LocationPicker';

/** YYYY-MM-DD + N tháng (HSD thành phẩm từ lệnh SX = NSX + 6 tháng). */
function plusMonthsISO(iso: string, months: number) {
  const d = new Date(`${iso.slice(0, 10)}T00:00:00`);
  d.setMonth(d.getMonth() + months);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export interface FinishedReceiptContext {
  /** Quy cách thành phẩm, ví dụ "Chả mực Hạ Long · khay 500g". */
  productLabel: string;
  /** Số khay xưởng báo đạt — điền sẵn. */
  reportedQty: number;
  /** Tổng chi phí của lệnh (NVL thật đã trừ phần dư + chi phí sản xuất) để xem trước giá vốn / khay. */
  totalCost: number | null;
  /** Ngày làm xong → điền sẵn ngày sản xuất. */
  mfgDate?: string | null;
  /** Ngày xuất NVL (yyyy-mm-dd, giờ VN) — min của NSX khi nhập từ lệnh SX. */
  issuedOn?: string | null;
  /** Mã / tên SP để gợi ý khu kho (CHA, CA…). */
  productCode?: string | null;
  productName?: string | null;
  /** LSX gắn phiếu — cập nhật cache status ngay sau nhập kho. */
  productionOrderId?: number | null;
}

/**
 * Trạng thái + kiểm tra + gửi của form nhập kho phiếu thành phẩm (dòng 52, đã chốt 24/11/2026):
 * vị trí, NSX / HSD; mã lô luôn máy tự sinh; số khay điền sẵn = số báo đạt và vẫn sửa được (một quy cách).
 * Nhiều quy cách (chia 1 kg / 0,5 kg): giữ đúng số từng dòng phiếu, giá vốn chia theo khối lượng.
 */
export function useFinishedReceiptForm(receipt: ReceiptListItem | null | undefined, context: FinishedReceiptContext | null, onDone?: () => void) {
  const queryClient = useQueryClient();
  const warehouses = useFinishedWarehouses().data ?? [];
  const [mfgDate, setMfgDate] = useState('');
  const [expDate, setExpDate] = useState('');
  const [qty, setQty] = useState('');
  const [locationId, setLocationId] = useState('');
  const [touched, setTouched] = useState(false);

  const packItems = useMemo(() => receipt?.items ?? [], [receipt?.items]);
  const multiPack = packItems.length > 1;
  /** Phiếu từ lệnh SX: số khay trên dòng = khay vật lý (đã quy đổi lúc báo xong). */
  const fromProduction = packItems.length >= 1;
  const packTotal = packItems.reduce((s, i) => s + (i.qty ?? 0), 0);
  /** Số đạt quy đổi 1 kg (đối chiếu) — không dùng làm số khay xếp kho khi đóng 0,5 kg. */
  const reported = context?.reportedQty ?? 0;
  const preferredZones = useMemo(
    () => preferredFinishedZones(context?.productCode, context?.productName ?? context?.productLabel),
    [context?.productCode, context?.productName, context?.productLabel],
  );

  function trayWeightFromName(name: string | null | undefined) {
    const n = (name ?? '').toLowerCase().replace(/\s+/g, '');
    const half =
      /0[,.]5|500g|1\/2|half|\/2kg/.test(n)
      || /(?:^|[-_])05(?:$|[-_])/.test(n)
      || /(?:^|[-_])500(?:g)?(?:$|[-_])/.test(n);
    return half ? 0.5 : 1;
  }

  const today = todayISO();
  const issuedOn = context?.issuedOn?.slice(0, 10) || '';

  useEffect(() => {
    if (!receipt) return;
    let mfg = context?.mfgDate ?? todayISO();
    if (issuedOn && mfg < issuedOn) mfg = issuedOn;
    if (mfg > todayISO()) mfg = todayISO();
    setMfgDate(mfg);
    // Phiếu từ lệnh SX: HSD cố định NSX + 6 tháng; phiếu tay vẫn mặc định +14 ngày.
    setExpDate(fromProduction ? plusMonthsISO(mfg, 6) : todayISO(14));
    // Luôn ưu tiên SL vật lý trên phiếu (vd. 6 khay 0,5 kg), không lấy actualQty quy đổi 1 kg.
    setQty(packTotal > 0 ? String(packTotal) : reported > 0 ? String(reported) : '');
    setLocationId('');
    setTouched(false);
  }, [receipt?.id]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!fromProduction || !issuedOn) return;
    setMfgDate((prev) => {
      if (!prev || prev >= issuedOn) return prev;
      setExpDate(plusMonthsISO(issuedOn, 6));
      return issuedOn;
    });
  }, [fromProduction, issuedOn]);

  const setMfgDateLocked = (next: string) => {
    setMfgDate(next);
    if (fromProduction && next) setExpDate(plusMonthsISO(next, 6));
  };

  const roomOf = new Map<number, number>();
  for (const w of warehouses) {
    const whRoom = w.capacity - w.totalQty;
    for (const l of w.locations) roomOf.set(Number(l.id), Math.max(0, Math.min(l.capacity - l.usedQty, whRoom)));
  }
  const locationLabel = new Map(warehouses.flatMap((w) => w.locations.map((l) => [String(l.id), `${l.code} (${w.code})`] as const)));
  const n = Number(qty);
  const qtyValid = Number.isInteger(n) && n > 0 && (!fromProduction || n === packTotal);
  const room = Number(locationId) > 0 ? roomOf.get(Number(locationId)) ?? 0 : null;
  const errors = {
    qty: !qtyValid
      ? fromProduction
        ? `Giữ đúng ${num(packTotal)} khay vật lý trên phiếu`
        : 'Nhập số khay nguyên > 0'
      : undefined,
    mfgDate: !mfgDate
      ? 'Chọn ngày sản xuất'
      : mfgDate > today
        ? 'Không được sau hôm nay'
        : fromProduction && issuedOn && mfgDate < issuedOn
          ? `Không trước ngày xuất NVL (${date(issuedOn)})`
          : undefined,
    expDate: !expDate ? 'Chọn hạn sử dụng' : mfgDate && expDate < mfgDate ? 'Hạn sử dụng trước ngày sản xuất' : undefined,
    location: !(Number(locationId) > 0) ? 'Chọn vị trí cất hàng' : room !== null && qtyValid && n > room ? `Vị trí chỉ còn ${num(room)} khay` : undefined,
  };
  const valid = !errors.qty && !errors.mfgDate && !errors.expDate && !errors.location;
  /** Quy đổi khay 1 kg (0,5 kg = nửa). Vốn lệnh = /kg; đ/khay lô = × cân nặng khay. */
  const packWeightKg = packItems.length > 0
    ? packItems.reduce((s, i) => s + (i.qty ?? 0) * trayWeightFromName(i.name), 0)
    : n * trayWeightFromName(context?.productLabel);
  const unitCost =
    context?.totalCost != null && qtyValid && packWeightKg > 0
      ? Math.round(context.totalCost / packWeightKg)
      : null;
  const trayKgPreview = n > 0 ? packWeightKg / n : 1;
  const unitCostPerTray =
    unitCost != null && !multiPack ? Math.round(unitCost * trayKgPreview) : unitCost;

  const mutation = useAction(
    () => receiptsApi.completeFinished(receipt!.id, { lotCode: null, mfgDate: mfgDate || null, expDate, locationId: Number(locationId), qty: n, note: null }),
    {
      success: (r) => `Đã nhập kho ${r.code} - lệnh sản xuất chuyển Hoàn thành`,
      onDone: () => {
        const productionOrderId = context?.productionOrderId;
        if (productionOrderId != null) {
          queryClient.setQueryData(['production-order', productionOrderId], (prev: { status?: string } | undefined) =>
            prev ? { ...prev, status: 'completed' } : prev,
          );
        }
        void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
        void queryClient.invalidateQueries({ queryKey: ['production-order'], refetchType: 'all' });
        void queryClient.invalidateQueries({ queryKey: ['receipt'], refetchType: 'all' });
        onDone?.();
      },
    },
  );
  const submit = () => {
    setTouched(true);
    if (valid) mutation.mutate();
  };

  const selectedLoc = useMemo(() => {
    if (!(Number(locationId) > 0)) return null;
    for (const w of warehouses) {
      const l = w.locations.find((x) => String(x.id) === locationId);
      if (l) return l;
    }
    return null;
  }, [warehouses, locationId]);
  const locationOffPrefer =
    preferredZones.length > 0
    && selectedLoc != null
    && !locationMatchesPreferred(selectedLoc, preferredZones);

  return {
    warehouses, roomOf, reported, n, qtyValid, room, errors, touched, unitCost, unitCostPerTray, mutation, submit,
    multiPack, fromProduction, packItems, packTotal, packWeightKg, preferredZones, locationOffPrefer,
    issuedOn, today,
    locationText: locationLabel.get(locationId) ?? null,
    values: { mfgDate, expDate, qty, locationId },
    set: {
      mfgDate: setMfgDateLocked,
      expDate: setExpDate,
      qty: setQty,
      locationId: setLocationId,
    },
  };
}
export type FinishedReceiptForm = ReturnType<typeof useFinishedReceiptForm>;

/** Các ô của form nhập kho thành phẩm (theo bản thiết kế bước 04). */
export function FinishedReceiptFields({ form, productLabel }: { form: FinishedReceiptForm; productLabel: string }) {
  const {
    values: v,
    set,
    errors,
    touched,
    reported,
    qtyValid,
    n,
    multiPack,
    fromProduction,
    packItems,
    preferredZones,
    locationOffPrefer,
    issuedOn,
    today,
  } = form;
  /** Cùng format BE: LOT-yyMMdd-NN — số thực tế chốt lúc lưu (nếu -01 đã dùng thì +1). */
  const previewLotCode = `LOT-${today.slice(2).replace(/-/g, '')}-01`;
  return (
    <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-12">
      <Field label="Quy cách" className="lg:col-span-7">
        {multiPack ? (
          <ul className="rounded-md border border-line bg-rowalt/40 px-3 py-2 space-y-1.5">
            {packItems.map((item, idx) => (
              <li key={`${item.name}-${idx}`} className="flex items-baseline justify-between gap-3 text-body">
                <span className="min-w-0 break-all font-mono text-ink">{item.name}</span>
                <span className="shrink-0 tabular-nums text-ink-muted">× {num(item.qty)}</span>
              </li>
            ))}
          </ul>
        ) : (
          <Input value={productLabel} disabled />
        )}
      </Field>
      <Field
        label="Mã lô"
        className="lg:col-span-5"
        tip="Máy tự gán khi xác nhận nhập kho — không nhập tay. Nếu mã đã có sẽ lấy số tiếp theo trong ngày."
      >
        <div aria-readonly className="field-control flex cursor-not-allowed select-none items-center bg-rowalt font-mono text-ink">
          {previewLotCode}
        </div>
      </Field>
      <Field
        label="Ngày sản xuất"
        required
        className="lg:col-span-3"
        error={touched ? errors.mfgDate : undefined}
        tip={
          fromProduction && issuedOn
            ? `Từ ngày xuất NVL (${date(issuedOn)}) đến hôm nay. Mặc định = ngày làm xong.`
            : 'Không được sau hôm nay.'
        }
      >
        <DateInput
          min={fromProduction && issuedOn ? issuedOn : undefined}
          max={today}
          value={v.mfgDate}
          onChange={set.mfgDate}
        />
      </Field>
      <Field
        label="Hạn sử dụng"
        required
        className="lg:col-span-3"
        error={touched ? errors.expDate : undefined}
        tip={fromProduction ? 'NSX + 6 tháng' : undefined}
      >
        <DateInput value={v.expDate} onChange={set.expDate} disabled={fromProduction} />
      </Field>
      <Field
        label="Số khay vật lý"
        required
        className="lg:col-span-2"
        error={touched ? errors.qty : undefined}
        tip={
          fromProduction && form.packTotal !== form.packWeightKg
            ? `Quy đổi 1 kg: ${num(form.packWeightKg)}`
            : undefined
        }
      >
        <Input
          type="number"
          min={1}
          className="text-right"
          value={v.qty}
          disabled={fromProduction}
          onChange={(e) => set.qty(e.target.value)}
        />
      </Field>
      <Field
        label="Vị trí"
        required
        className="sm:col-span-2 lg:col-span-4"
        error={touched ? errors.location : undefined}
        tip={preferredZones.length ? `Ưu tiên khu ${preferredZones.join('/')}` : undefined}
      >
        <div className="w-full min-w-0">
          <LocationPicker
            warehouses={form.warehouses}
            value={v.locationId}
            need={qtyValid ? n : 1}
            roomFor={(id) => form.roomOf.get(id) ?? 0}
            onChange={set.locationId}
            preferredZones={preferredZones}
          />
        </div>
      </Field>
      {locationOffPrefer && (
        <div className="sm:col-span-2 lg:col-span-12">
          <Alert tone="warning">
            Ngoài khu gợi ý ({preferredZones.join('/')}) — vẫn nhập được.
          </Alert>
        </div>
      )}
      {!fromProduction && qtyValid && reported > 0 && n !== reported && (
        <div className="sm:col-span-2 lg:col-span-12">
          <Alert tone="warning">Báo đạt {num(reported)} · nhập {num(n)} khay.</Alert>
        </div>
      )}
    </div>
  );
}

/** Popup nhập kho phiếu thành phẩm chờ — dùng ở màn Nhập kho. */
export function FinishedReceiptCompleteModal({ receipt, context, onClose }: { receipt: ReceiptListItem | null; context: FinishedReceiptContext | null; onClose: () => void }) {
  const form = useFinishedReceiptForm(receipt, context, onClose);
  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Nhập kho phiếu ${receipt.code}` : ''}
      width="xl"
      onClose={onClose}
      onSubmit={form.submit}
      footer={<><Button onClick={onClose}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={form.mutation.isPending}>Nhập kho</Button></>}
    >
      {receipt && (
        <div className="space-y-3">
          <p className="text-small text-ink-muted"><span className="num text-ink">{receipt.source ?? '—'}</span></p>
          <FinishedReceiptFields form={form} productLabel={context?.productLabel ?? receipt.items[0]?.name ?? '—'} />
          {form.unitCost !== null && (
            <div className="rounded-md bg-rowalt px-3 py-2 text-small text-ink-muted">
              {form.multiPack ? (
                <>
                  Giá vốn / kg: ≈ <b className="tabular-nums text-ink">{money(form.unitCost)}</b>
                  {context?.totalCost != null ? ` (tổng ${money(context.totalCost)})` : ''}
                  {' '}· từng lô = × cân nặng khay
                </>
              ) : (
                <>
                  Giá vốn / khay: ≈ <b className="tabular-nums text-ink">{money(form.unitCostPerTray)}</b>
                  {` · ${money(form.unitCost)}/kg`}
                  {context?.totalCost != null ? ` (tổng ${money(context.totalCost)})` : ''}
                </>
              )}
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
