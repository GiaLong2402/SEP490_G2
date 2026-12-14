import { useEffect, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import { date, formatThousands, money, num, parseThousands, todayISO } from '@/shared/lib/format';
import { isPieceUnit } from '@/shared/lib/units';
import { Button, DateInput, Field, Input, Modal } from '@/shared/ui';
import { receiptsApi } from '../api';
import { excessLines } from '../variance';
import { useNextLotCodes, useUnitLabel } from '../hooks';
import type { ReceiptListItem } from '../types';

interface Row { lineId: number; qty: string; unitPrice: string; mfgDate: string; expDate: string }
type RowErrors = Partial<Record<'qty' | 'unitPrice' | 'mfgDate' | 'expDate', string>>;

const priceOf = (r: Row) => Number(parseThousands(r.unitPrice));
const round3 = (n: number) => Math.round(n * 1000) / 1000;

/** Chủ / Admin nhập thêm phần giao dư đang chờ: mỗi món một lô mới. Phần không nhập trong lượt này coi như không lấy. */
export function ReceiptExcessModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const [rows, setRows] = useState<Row[]>([]);
  const [touched, setTouched] = useState(false);
  const unitLabel = useUnitLabel();
  const nextCodes = useNextLotCodes(receipt?.id ?? 0);
  const lines = receipt ? excessLines(receipt) : [];
  useEffect(() => {
    if (!receipt) return;
    // Cùng một chuyến hàng nên điền sẵn giá và ngày của phần đã nhập.
    setRows(excessLines(receipt).map((l) => ({
      lineId: l.id,
      qty: String(l.qtyExcessPending),
      unitPrice: formatThousands(String(Math.round(l.unitPrice ?? 0))),
      mfgDate: l.mfgDate ?? '',
      expDate: l.expDate ?? '',
    })));
    setTouched(false);
  }, [receipt]);

  const today = todayISO();
  const deliveredOn = receipt?.delivery?.deliveredOn ?? today;
  const pendingOf = (r: Row) => lines.find((l) => l.id === r.lineId)?.qtyExcessPending ?? 0;
  const errorsOf = (r: Row): RowErrors => {
    const qty = Number(r.qty);
    if (!(qty >= 0)) return { qty: 'Nhập số ≥ 0' };
    if (qty > pendingOf(r)) return { qty: `Chỉ dư ${num(pendingOf(r))}` };
    if (qty === 0) return {};
    return {
      unitPrice: priceOf(r) > 0 ? undefined : 'Nhập đơn giá > 0',
      mfgDate: r.mfgDate > deliveredOn ? `Sau ngày hàng về (${date(deliveredOn)})` : undefined,
      expDate: !r.expDate ? undefined : r.expDate < today ? 'Đã quá hạn sử dụng' : r.mfgDate && r.expDate < r.mfgDate ? 'Trước ngày sản xuất' : undefined,
    };
  };
  const filled = rows.filter((r) => Number(r.qty) > 0);
  const valid = filled.length > 0 && rows.every((r) => !Object.values(errorsOf(r)).some(Boolean));
  const total = filled.reduce((sum, r) => sum + Number(r.qty) * priceOf(r), 0);

  const save = useAction(
    () =>
      receiptsApi.receiveExcess(receipt!.id, {
        lines: filled.map((r) => ({ lineId: r.lineId, qty: Number(r.qty), unitPrice: priceOf(r), mfgDate: r.mfgDate || null, expDate: r.expDate || null })),
        note: null,
      }),
    { success: (r) => `Đã nhập thêm phần dư của phiếu ${r.code}`, onDone: onClose },
  );

  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Nhập thêm phần dư · ${receipt.code}` : ''}
      width="lg"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (valid) save.mutate();
      }}
      footer={
        <>
          <span className="mr-auto self-center text-small text-ink-muted">
            Tiền nhập thêm <span className="ml-1 text-h2 tabular-nums text-ink">{money(total)}</span>
          </span>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" loading={save.isPending}>Nhập thêm</Button>
        </>
      }
    >
      <ul className="divide-y divide-line">
        {lines.map((line) => {
          const r = rows.find((x) => x.lineId === line.id);
          if (!r) return null;
          const patch = (p: Partial<Row>) => setRows(rows.map((x) => (x.lineId === r.lineId ? { ...x, ...p } : x)));
          const piece = isPieceUnit(line.unit);
          const unit = unitLabel(line.unit);
          const off = !(Number(r.qty) > 0);
          const errors = errorsOf(r);
          const left = round3(pendingOf(r) - Number(r.qty));
          const lotCode = nextCodes.data?.find((m) => m.rawMaterialId === line.rawMaterialId)?.lotCodes[0];
          return (
            <li key={line.id} className="py-3 first:pt-0 last:pb-0">
              <div className="mb-2 flex flex-wrap items-baseline justify-between gap-x-3">
                <span className="font-semibold text-ink">{line.rawMaterialName}</span>
                <span className="text-small tabular-nums text-ink-muted">
                  Đặt {num(line.qtyExpected)} {unit}, giao {num(line.qtyDelivered)} {unit}, đã vào kho {num(line.qtyReceived)} {unit}
                </span>
              </div>
              <div className="grid gap-3 sm:grid-cols-4">
                <Field label={`Nhập thêm (${unit})`} required error={errors.qty}>
                  <Input
                    inputMode={piece ? 'numeric' : 'decimal'}
                    className="text-right"
                    value={r.qty}
                    onChange={(e) =>
                      patch({
                        qty: piece
                          ? e.target.value.replace(/[.,].*$/, '').replace(/\D/g, '')
                          : e.target.value.replace(/,/g, '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1').replace(/(\.\d{3}).+$/, '$1'),
                      })
                    }
                  />
                </Field>
                <Field label="Đơn giá (₫)" required={!off} error={errors.unitPrice}>
                  <Input
                    inputMode="numeric"
                    className="text-right"
                    disabled={off}
                    value={r.unitPrice}
                    onChange={(e) => patch({ unitPrice: formatThousands(e.target.value.replace(/\D/g, '')) })}
                  />
                </Field>
                <Field label="Ngày sản xuất" error={errors.mfgDate}>
                  <DateInput max={deliveredOn} disabled={off} value={r.mfgDate} onChange={(v) => patch({ mfgDate: v })} />
                </Field>
                <Field label="Hạn sử dụng" error={errors.expDate}>
                  <DateInput min={today} disabled={off} value={r.expDate} onChange={(v) => patch({ expDate: v })} />
                </Field>
              </div>
              <div className="mt-2 flex flex-wrap justify-between gap-x-4 text-small tabular-nums text-ink-muted" aria-live="polite">
                <span>{off ? '' : `Mã lô ${lotCode ?? (nextCodes.isLoading ? '' : 'tự sinh khi lưu')}`}</span>
                {left > 0 && <span className="font-medium text-ink">Không lấy {num(left)} {unit}, trả nhà cung cấp</span>}
              </div>
            </li>
          );
        })}
      </ul>
      {touched && filled.length === 0 && <p className="mt-3 text-small text-red-fg">Nhập số lượng cho ít nhất một món. Nếu trả hết thì dùng nút Không lấy.</p>}
    </Modal>
  );
}
