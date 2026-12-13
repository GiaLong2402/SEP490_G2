import { useEffect, useState } from 'react';
import { CalendarClock, Plus, Truck, UserRound, X } from 'lucide-react';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, formatThousands, money, num, parseThousands, todayISO } from '@/shared/lib/format';
import { isPieceUnit } from '@/shared/lib/units';
import { Button, Chip, DateInput, Field, IconButton, InfoTip, Input, Modal } from '@/shared/ui';
import { receiptsApi } from '../api';
import { judgeDelivery } from './DeliveryInfo';
import { useUnitLabel } from '../hooks';
import type { ReceiptListItem } from '../types';

interface LotRow {
  key: number;
  qty: string;
  /** Số lượng do người dùng gõ; false = máy tự điền phần còn lại. */
  typed: boolean;
  mfgDate: string;
  expDate: string;
}
interface Row {
  lineId: number;
  qtyReceived: string;
  mfgDate: string;
  expDate: string;
  unitPrice: string;
  /** Rỗng = cả dòng là một lô (dùng mfgDate / expDate của dòng); tách lô thì có từ 2 lô trở lên. */
  lots: LotRow[];
}
type DateErrors = Partial<Record<'mfgDate' | 'expDate', string>>;
type RowErrors = DateErrors & Partial<Record<'qtyReceived' | 'unitPrice' | 'lots', string>>;

let lotSeq = 1;
const newLot = (lot: Partial<LotRow> = {}): LotRow => ({ key: lotSeq++, qty: '', typed: false, mfgDate: '', expDate: '', ...lot });
/** Cộng số lượng các lô, làm tròn 3 số lẻ để 0,1 + 0,2 không lệch 0,3. */
const round3 = (n: number) => Math.round(n * 1000) / 1000;
const lotSum = (lots: LotRow[]) => round3(lots.reduce((sum, l) => sum + (Number(l.qty) || 0), 0));

const priceOf = (r: Row) => Number(parseThousands(r.unitPrice));
/** Ngày (yyyy-mm-dd) theo giờ Việt Nam của một mốc thời gian. */
const vnDay = (iso: string) => new Date(iso).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
/** Lọc ô số lượng: đồ đếm cái chỉ chữ số; còn lại số thập phân (phẩy → chấm, một dấu chấm). */
const cleanQty = (raw: string, piece: boolean) =>
  piece
    ? raw.replace(/[.,].*$/, '').replace(/\D/g, '')
    : raw.replace(/,/g, '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1');

/**
 * Tự điền phần còn lại (thực nhận trừ các lô khác) vào một lô: chỉ có 2 lô thì là lô kia, từ 3 lô thì là lô cuối
 * chưa gõ tay. editedKey: lô đang gõ, giữ nguyên. Chưa có gì để trừ hoặc không còn dư thì để trống.
 */
function balanceLots(lots: LotRow[], qtyReceived: string, editedKey?: number): LotRow[] {
  const others = lots.filter((l) => l.key !== editedKey);
  const target = others.filter((l) => !l.typed).at(-1) ?? (lots.length === 2 ? others.at(-1) : undefined);
  if (!target) return lots;
  const rest = lots.filter((l) => l.key !== target.key);
  const left = round3(Number(qtyReceived) - lotSum(rest));
  const ready = rest.every((l) => Number(l.qty) > 0) && left > 0;
  return lots.map((l) => (l.key === target.key ? { ...l, qty: ready ? String(left) : '', typed: false } : l));
}
/** Số lượng từng lô: như ô số lượng, tối đa 3 số lẻ. */
const cleanLotQty = (raw: string, piece: boolean) => cleanQty(raw, piece).replace(/(\.\d{3}).+$/, '$1');

function dateErrorsOf(r: Pick<LotRow, 'mfgDate' | 'expDate'>, today: string, deliveredOn: string): DateErrors {
  const errors: DateErrors = {};
  if (r.mfgDate && deliveredOn && r.mfgDate > deliveredOn) errors.mfgDate = `Ngày sản xuất sau ngày hàng về (${date(deliveredOn)})`;
  if (r.mfgDate && r.expDate && r.expDate < r.mfgDate) errors.expDate = 'Hạn sử dụng trước ngày sản xuất';
  else if (r.expDate && r.expDate < today) errors.expDate = 'Đã quá hạn sử dụng';
  return errors;
}

/** deliveredOn: ngày hàng về; NSX phải bằng hoặc trước ngày này (hàng chưa sản xuất thì không thể về kho). */
function errorsOf(r: Row, today: string, unit: string, deliveredOn: string): RowErrors {
  const qty = Number(r.qtyReceived);
  if (r.qtyReceived.trim() === '' || !(qty >= 0)) return { qtyReceived: 'Nhập số ≥ 0' };
  if (qty === 0) return {};
  const errors: RowErrors = {};
  if (isPieceUnit(unit) && !Number.isInteger(qty)) {
    errors.qtyReceived = 'Đơn vị đếm cái — nhập số nguyên (không thập phân)';
  }
  if (!(priceOf(r) > 0)) errors.unitPrice = 'Nhập đơn giá > 0';
  if (r.lots.length === 0) return { ...errors, ...dateErrorsOf(r, today, deliveredOn) };
  if (r.lots.some((l) => !(Number(l.qty) > 0) || Object.keys(dateErrorsOf(l, today, deliveredOn)).length > 0) || lotSum(r.lots) !== qty) {
    errors.lots = 'Các lô chưa hợp lệ';
  }
  return errors;
}

/**
 * Xác nhận nhập kho phiếu NVL đang chờ (Inter 1 dòng 47): mỗi dòng nhập SL thực nhận (có thể khác dự kiến,
 * 0 = không về), mã lô (trống = tự sinh), NSX / HSD (nếu có), đơn giá nhập → cộng tồn theo lô.
 * Hàng về gồm nhiều bao khác NSX / HSD thì tách dòng thành nhiều lô; tổng các lô phải bằng số thực nhận.
 */
export function RawReceiptCompleteModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const [rows, setRows] = useState<Row[]>([]);
  const [note, setNote] = useState('');
  /** Ngày hàng thực tế về (mặc định hôm nay) → tính sớm / đúng hẹn / trễ. */
  const [deliveredOn, setDeliveredOn] = useState('');
  const [touched, setTouched] = useState(false);
  /** Ô đã gõ / rời khỏi → hiện lỗi ngay ô đó, không chờ bấm xác nhận. */
  const [seen, setSeen] = useState<Set<string>>(() => new Set());
  const see = (id: string) => setSeen((prev) => (prev.has(id) ? prev : new Set(prev).add(id)));
  const showErr = (id: string) => touched || seen.has(id);
  const unitLabel = useUnitLabel();

  useEffect(() => {
    if (!receipt) return;
    setRows(
      receipt.lines.map((l) => ({
        lineId: l.id,
        qtyReceived: String(l.qtyExpected),
        mfgDate: '',
        expDate: '',
        unitPrice: '',
        lots: [],
      })),
    );
    setNote('');
    setDeliveredOn(todayISO());
    setTouched(false);
    setSeen(new Set());
  }, [receipt]);

  const today = todayISO();
  const createdOn = receipt ? vnDay(receipt.receivedAt) : '';
  const deliveredError = !deliveredOn
    ? 'Vui lòng chọn ngày hàng về'
    : deliveredOn > today
      ? 'Không được sau hôm nay'
      : deliveredOn < createdOn
        ? `Không được trước ngày lập phiếu (${date(createdOn)})`
        : undefined;
  const dueDate = receipt?.delivery?.dueDate ?? receipt?.expectedDate ?? null;
  const preview = !deliveredError && dueDate ? judgeDelivery(deliveredOn, dueDate) : null;
  // Nhập kho muộn (hàng về trước hôm nay): bắt buộc ghi lý do vào ghi chú để quản lý đối chiếu.
  const lateEntry = !deliveredError && deliveredOn < today;
  const noteError = lateEntry && !note.trim() ? 'Hàng về trước hôm nay - ghi lý do nhập kho muộn' : undefined;
  const receivedCount = rows.filter((r) => Number(r.qtyReceived) > 0).length;
  const valid =
    rows.length > 0 &&
    !!receipt &&
    !deliveredError &&
    !noteError &&
    rows.every((r, i) => Object.keys(errorsOf(r, today, receipt.lines[i]?.unit ?? '', deliveredOn)).length === 0) &&
    receivedCount > 0;
  const total = rows.reduce((sum, r) => sum + (Number(r.qtyReceived) > 0 ? Number(r.qtyReceived) * priceOf(r) : 0), 0);

  const complete = useAction(
    () =>
      receiptsApi.complete(receipt!.id, {
        lines: rows.map((r) => ({
          lineId: r.lineId,
          qtyReceived: Number(r.qtyReceived),
          lotCode: null,
          mfgDate: r.lots.length ? null : r.mfgDate || null,
          expDate: r.lots.length ? null : r.expDate || null,
          unitPrice: Number(r.qtyReceived) > 0 ? priceOf(r) : null,
          lots:
            r.lots.length && Number(r.qtyReceived) > 0
              ? r.lots.map((l) => ({ qty: Number(l.qty), mfgDate: l.mfgDate || null, expDate: l.expDate || null }))
              : undefined,
        })),
        note: note.trim() || null,
        deliveredOn,
      }),
    { success: (r) => `Đã nhập kho ${r.code}`, onDone: onClose },
  );

  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Xác nhận nhập kho · ${receipt.code}` : ''}
      width="xl"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (valid) complete.mutate();
      }}
      footer={
        <>
          <span className="mr-auto self-center text-small text-ink-muted">
            Tổng tiền nhập <span className="ml-1 text-h1 tabular-nums text-ink">{money(total)}</span>
            <span className="ml-2 text-ink-faint">· {receivedCount}/{rows.length} dòng có hàng</span>
          </span>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" loading={complete.isPending}>Xác nhận nhập kho</Button>
        </>
      }
    >
      {receipt && (
        <>
          <dl className="grid gap-px overflow-hidden rounded-md border border-line bg-line sm:grid-cols-3">
            {[
              { icon: <Truck size={17} />, label: 'Nhà cung cấp', value: receipt.supplierName || receipt.source || '-', sub: receipt.supplierCode },
              {
                icon: <CalendarClock size={17} />,
                label: 'Hẹn giao',
                value: dueDate ? date(dueDate) : 'Chưa hẹn',
                sub: null,
              },
              { icon: <UserRound size={17} />, label: 'Người tạo phiếu', value: receipt.receiverName ?? '-', sub: `Lúc ${dateTimeFull(receipt.receivedAt)}` },
            ].map((item) => (
              <div key={item.label} className="flex items-center gap-3 bg-card px-3 py-3">
                <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-primary-soft text-primary" aria-hidden>{item.icon}</span>
                <div className="min-w-0">
                  <dt className="text-small text-ink-muted">{item.label}</dt>
                  <dd className="break-words text-h2 text-ink">{item.value}</dd>
                  {item.sub && <dd className="text-small text-ink-faint">{item.sub}</dd>}
                </div>
              </div>
            ))}
          </dl>

          <div className="mt-4 flex flex-wrap items-end gap-x-4 gap-y-2">
            <Field
              label="Ngày hàng về"
              required
              className="w-full sm:w-52"
              error={deliveredError}
              tip="Ngày nhà cung cấp giao hàng tới cửa hàng. Mặc định là hôm nay; hàng về từ hôm trước mà giờ mới nhập thì chọn lại ngày."
            >
              <DateInput value={deliveredOn} onChange={setDeliveredOn} min={createdOn} max={today} />
            </Field>
            {preview && dueDate && (
              <p className="flex h-9 items-center gap-1.5 text-small text-ink-muted" aria-live="polite">
                So với ngày hẹn {date(dueDate)}: <Chip tone={preview.tone}>{preview.label}</Chip>
              </p>
            )}
          </div>

          <div className="mb-2 mt-4 flex items-center gap-1.5">
            <h3 className="text-h2 text-ink">Hàng thực nhận</h3>
            <span className="text-small text-ink-faint">({rows.length} dòng)</span>
            <InfoTip label="Hướng dẫn nhập kho">
              <span className="block font-semibold">Cách điền:</span>
              <span className="block">• Ghi số hàng <b>thực tế nhận được</b>. Khác số dự kiến cũng được.</span>
              <span className="block">• Món nào không về thì ghi số 0.</span>
              <span className="block">• Có hàng thì phải ghi giá mua của 1 đơn vị.</span>
              <span className="block">• Hạn sử dụng phải sau ngày sản xuất và chưa hết hạn.</span>
              <span className="block">• Một món có nhiều bao khác ngày sản xuất hoặc hạn sử dụng thì bấm <b>Tách lô</b>.</span>
            </InfoTip>
          </div>

          <ul className="space-y-2.5">
            {receipt.lines.map((line, i) => {
              const r = rows[i];
              if (!r) return null;
              const patch = (p: Partial<Row>) => setRows(rows.map((x) => (x.lineId === r.lineId ? { ...x, ...p } : x)));
              const allErrors = errorsOf(r, today, line.unit, deliveredOn);
              const errors: RowErrors = {
                qtyReceived: showErr(`qty-${r.lineId}`) ? allErrors.qtyReceived : undefined,
                unitPrice: showErr(`price-${r.lineId}`) ? allErrors.unitPrice : undefined,
                // Lỗi NSX hiện ngay cả khi chỉ đổi ngày hàng về (NSX đã nhập trước đó trở thành sai).
                mfgDate: r.mfgDate ? allErrors.mfgDate : undefined,
                expDate: showErr(`exp-${r.lineId}`) || showErr(`mfg-${r.lineId}`) ? allErrors.expDate : undefined,
              };
              const qty = Number(r.qtyReceived);
              const split = r.lots.length > 0 && qty > 0;
              const patchLot = (key: number, p: Partial<LotRow>) => patch({ lots: r.lots.map((l) => (l.key === key ? { ...l, ...p } : l)) });
              const left = round3(qty - lotSum(r.lots));
              // Chưa gõ xong số lượng các lô thì chưa báo; gõ đủ (hoặc đã bấm xác nhận) mà lệch mới báo đỏ.
              const sumError = split && left !== 0 && (touched || left < 0 || r.lots.every((l) => l.qty.trim() !== ''));
              const lotQtyError = (l: LotRow) => (showErr(`lot-${l.key}`) && !(Number(l.qty) > 0) ? 'Nhập số > 0' : undefined);
              const hasError =
                Object.values(errors).some(Boolean) ||
                sumError ||
                (split && r.lots.some((l) => !!lotQtyError(l) || Object.keys(dateErrorsOf(l, today, deliveredOn)).length > 0));
              const skipped = r.qtyReceived.trim() !== '' && qty === 0;
              const piece = isPieceUnit(line.unit);
              const diff = qty - line.qtyExpected;
              const lineTotal = qty > 0 ? qty * priceOf(r) : 0;
              return (
                <li key={line.id} className={`rounded-md border ${hasError ? 'border-red-fg/60' : 'border-line'} ${skipped ? 'bg-rowalt/60' : 'bg-card'}`}>
                  <div className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-t-md border-b border-line bg-rowalt/60 px-3 py-2">
                    <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-primary text-micro font-semibold text-card">{i + 1}</span>
                    <span className="font-semibold text-ink">{line.rawMaterialName}</span>
                    <span className="text-small text-ink-faint">{line.rawMaterialCode}</span>
                    {r.qtyReceived.trim() !== '' && Number.isFinite(diff) && (
                      skipped ? <Chip>Không về</Chip>
                        : diff === 0 ? <Chip tone="green">Đủ số lượng</Chip>
                          : <Chip tone={diff < 0 ? 'amber' : 'blue'}>{diff < 0 ? 'Thiếu' : 'Dư'} {num(Math.abs(diff))} {unitLabel(line.unit)}</Chip>
                    )}
                    <span className="ml-auto text-small text-ink-muted">
                      Thành tiền <span className="ml-1 text-body font-semibold tabular-nums text-ink">{lineTotal > 0 ? money(lineTotal) : '-'}</span>
                    </span>
                  </div>
                  <div className={`grid gap-3 px-3 pt-3 sm:grid-cols-2 lg:grid-cols-5 ${skipped ? 'pb-3' : 'pb-2'}`}>
                    <Field label={`Thực nhận (${unitLabel(line.unit)})`} required error={errors.qtyReceived} hint={`Dự kiến ${num(line.qtyExpected)} ${unitLabel(line.unit)}`}>
                      <Input
                        inputMode={piece ? 'numeric' : 'decimal'}
                        className="text-right"
                        value={r.qtyReceived}
                        onChange={(e) => {
                          const next = cleanQty(e.target.value, piece);
                          patch({ qtyReceived: next, lots: balanceLots(r.lots, next) });
                          see(`qty-${r.lineId}`);
                        }}
                        onBlur={() => see(`qty-${r.lineId}`)}
                      />
                    </Field>
                    <Field label="Đơn giá (₫)" required={!skipped} error={errors.unitPrice}>
                      <Input
                        inputMode="numeric"
                        className="text-right"
                        placeholder="Theo hóa đơn"
                        disabled={skipped}
                        value={r.unitPrice}
                        onChange={(e) => {
                          patch({ unitPrice: formatThousands(e.target.value.replace(/\D/g, '')) });
                          see(`price-${r.lineId}`);
                        }}
                        onBlur={() => see(`price-${r.lineId}`)}
                      />
                    </Field>
                    {!split && (
                      <>
                        {/* Mã lô nguyên liệu luôn do máy tự đặt khi lưu, không nhập tay. */}
                        <Field
                          label="Mã lô"
                          tip={<><span className="block">Máy tự đặt khi xác nhận nhập kho.</span><span className="block">Ví dụ: <b>NVL-261123-01</b> = lô thứ 1 của ngày 23/11/2026.</span></>}
                        >
                          <div aria-readonly className="field-control flex cursor-not-allowed select-none items-center bg-rowalt text-ink-faint">Tự sinh khi lưu</div>
                        </Field>
                        <Field
                          label="Ngày sản xuất"
                          error={errors.mfgDate}
                          tip={
                          <>
                              <span className="block">Ngày sản xuất do nhà cung cấp ghi trên lô hàng giao cho cửa hàng.</span>
                              <span className="block">• Hải sản: ngày đánh bắt.</span>
                              <span className="block">• Hàng khô (khay, túi, gia vị): ngày in trên bao bì.</span>
                              <span className="block">Không được sau ngày hàng về.</span>
                          </>
                          }
                        >
                          <DateInput
                            max={deliveredOn && deliveredOn < today ? deliveredOn : today}
                            disabled={skipped}
                            value={r.mfgDate}
                            onChange={(v) => {
                              patch({ mfgDate: v });
                              see(`mfg-${r.lineId}`);
                            }}
                          />
                        </Field>
                        <Field label="Hạn sử dụng" error={errors.expDate}>
                          <DateInput
                            min={today}
                            disabled={skipped}
                            value={r.expDate}
                            onChange={(v) => {
                              patch({ expDate: v });
                              see(`exp-${r.lineId}`);
                            }}
                          />
                        </Field>
                      </>
                    )}
                  </div>
                  {split && (
                    <ul className="mx-3 space-y-2 border-t border-line pt-2.5">
                      {r.lots.map((l, li) => {
                        const lotErr = dateErrorsOf(l, today, deliveredOn);
                        // Từ lô 2 trở đi ẩn nhãn trên màn rộng (vẫn đọc được bằng trình đọc màn hình) cho gọn.
                        const hideLabel = li > 0 ? 'lg:[&>label]:sr-only' : '';
                        return (
                          <li key={l.key} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_minmax(0,1.2fr)_minmax(0,1.2fr)_2rem]">
                            <Field label="Mã lô" className={hideLabel}>
                              <div aria-readonly className="field-control flex cursor-not-allowed select-none items-center bg-rowalt text-ink-faint">Lô {li + 1} - tự sinh khi lưu</div>
                            </Field>
                            <Field label={`Số lượng (${unitLabel(line.unit)})`} required className={hideLabel} error={lotQtyError(l)}>
                              <Input
                                inputMode={piece ? 'numeric' : 'decimal'}
                                className="text-right"
                                value={l.qty}
                                onChange={(e) => {
                                  const next = cleanLotQty(e.target.value, piece);
                                  const lots = r.lots.map((x) => (x.key === l.key ? { ...x, qty: next, typed: next !== '' } : x));
                                  patch({ lots: balanceLots(lots, r.qtyReceived, l.key) });
                                  see(`lot-${l.key}`);
                                }}
                                onBlur={() => see(`lot-${l.key}`)}
                              />
                            </Field>
                            <Field label="Ngày sản xuất" className={hideLabel} error={lotErr.mfgDate}>
                              <DateInput
                                max={deliveredOn && deliveredOn < today ? deliveredOn : today}
                                value={l.mfgDate}
                                onChange={(v) => patchLot(l.key, { mfgDate: v })}
                              />
                            </Field>
                            <Field label="Hạn sử dụng" className={hideLabel} error={lotErr.expDate}>
                              <DateInput min={today} value={l.expDate} onChange={(v) => patchLot(l.key, { expDate: v })} />
                            </Field>
                            <span className={`flex items-start justify-end ${li === 0 ? 'lg:pt-[26px]' : ''}`}>
                              <IconButton
                                label={`Xóa lô ${li + 1} của ${line.rawMaterialName}`}
                                onClick={() => {
                                  const rest = r.lots.filter((x) => x.key !== l.key);
                                  // Còn một lô = không tách nữa: trả ngày của lô đó về dòng.
                                  patch(rest.length > 1 ? { lots: balanceLots(rest, r.qtyReceived) } : { lots: [], mfgDate: rest[0].mfgDate, expDate: rest[0].expDate });
                                }}
                              >
                                <X size={14} />
                              </IconButton>
                            </span>
                          </li>
                        );
                      })}
                    </ul>
                  )}
                  {!skipped && (
                    <div className="flex flex-wrap items-center gap-x-3 gap-y-1 px-3 pb-2.5 pt-1.5 text-small">
                      <button
                        type="button"
                        disabled={!(qty > 0)}
                        className="-ml-1 inline-flex items-center gap-1 rounded px-1 py-0.5 font-medium text-primary transition-colors hover:bg-primary-soft hover:text-primary-hover disabled:cursor-not-allowed disabled:opacity-50"
                        onClick={() =>
                          patch({
                            lots: split
                              ? [...r.lots, newLot({ qty: left > 0 && left < qty ? String(left) : '' })]
                              : [newLot({ mfgDate: r.mfgDate, expDate: r.expDate }), newLot()],
                          })
                        }
                      >
                        <Plus size={13} aria-hidden /> {split ? 'Thêm lô' : 'Tách lô'}
                      </button>
                      {sumError && (
                        <span className="ml-auto tabular-nums text-red-fg" aria-live="polite">
                          Tổng các lô {left > 0 ? 'còn thiếu' : 'đang thừa'} {num(Math.abs(left))} {unitLabel(line.unit)} so với thực nhận
                        </span>
                      )}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>

          {touched && receivedCount === 0 && (
            <p className="mt-2 text-small text-red-fg">Phải có ít nhất một dòng thực nhận lớn hơn 0 - nếu hàng không về, hãy hủy phiếu.</p>
          )}
          <Field
            label="Ghi chú nhập kho"
            className="mt-4"
            required={lateEntry}
            error={showErr('note') ? noteError : undefined}
            hint={lateEntry && !(showErr('note') && noteError) ? `Hàng về ${date(deliveredOn)} nhưng nhập kho hôm nay - ghi lý do nhập muộn` : undefined}
          >
            <Input
              value={note}
              onChange={(e) => {
                setNote(e.target.value);
                see('note');
              }}
              onBlur={() => see('note')}
            />
          </Field>
        </>
      )}
    </Modal>
  );
}
