import { useEffect, useState } from 'react';
import { CalendarClock, Plus, Truck, UserRound, X } from 'lucide-react';
import { useAuth } from '@/features/auth';
import { ALLOW_DELIVERED_BEFORE_CREATED, qtyToleranceRules } from '@/features/suppliers/policy';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, formatThousands, money, num, parseThousands, todayISO } from '@/shared/lib/format';
import { isPieceUnit } from '@/shared/lib/units';
import { Button, DateInput, Field, IconButton, InfoTip, Input, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import { judgeDelivery } from './DeliveryInfo';
import { useNextLotCodes, useReceiptDetail, useReceivingRules, useUnitLabel } from '../hooks';
import { severityClass, shelfLifeOf, varianceSeverity } from '../severity';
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

/** Thực nhận lệch bao nhiêu so với số đặt; over = quá mức cho phép (giống API). null = chưa gõ số / không lệch. */
function varianceOf(qtyReceived: string, expected: number, tolerance: number) {
  if (qtyReceived.trim() === '' || !(expected > 0)) return null;
  const diff = round3(Number(qtyReceived) - expected);
  if (!Number.isFinite(diff) || diff === 0) return null;
  const percent = (Math.abs(diff) / expected) * 100;
  return { diff, percent, over: percent > tolerance + 1e-9 };
}

/** Số vào kho: dư quá mức cho phép thì chỉ đúng số đặt, phần dư chờ Chủ quyết (giống API). */
function stockOf(line: Pick<ReceiptListItem['lines'][number], 'qtyExpected' | 'qtyTolerancePercent'>, qtyReceived: string) {
  const v = varianceOf(qtyReceived, line.qtyExpected, line.qtyTolerancePercent);
  return v?.over && v.diff > 0 ? line.qtyExpected : Number(qtyReceived);
}

const priceOf = (r: Row) => Number(parseThousands(r.unitPrice));
/** Ngày (yyyy-mm-dd) theo giờ Việt Nam của một mốc thời gian. */
const vnDay = (iso: string) => new Date(iso).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' });
const expTip = (minDays: number | null) => (
  <>
    <span className="block">• Hạn sử dụng ghi theo bao bì hoặc theo nhà cung cấp báo.</span>
    <span className="block">• Để trống vẫn lưu được.</span>
    {!!minDays && <span className="block">• Tính từ ngày hàng về phải còn ít nhất {minDays} ngày. Lô còn ít hơn thì không nhập kho được.</span>}
    <span className="block">• Lô không có hạn sử dụng sẽ được xuất sau cùng.</span>
  </>
);
/** Món có lô (hoặc cả dòng là một lô) còn hạn dưới mức tối thiểu của nhóm hàng. */
const lifeTooShort = (r: Row, minDays: number | null, deliveredOn: string) =>
  Number(r.qtyReceived) > 0 && (r.lots.length ? r.lots : [r]).some((l) => shelfLifeOf(l.expDate, deliveredOn, minDays)?.severity === 'danger');
/** Lọc ô số lượng: đồ đếm cái chỉ chữ số; còn lại số thập phân (phẩy → chấm, một dấu chấm). */
const cleanQty = (raw: string, piece: boolean) =>
  piece
    ? raw.replace(/[.,].*$/, '').replace(/\D/g, '')
    : raw.replace(/,/g, '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1');

/**
 * Tự điền phần còn lại (số vào kho trừ các lô khác) vào một lô: chỉ có 2 lô thì là lô kia, từ 3 lô thì là lô cuối
 * chưa gõ tay. editedKey: lô đang gõ, giữ nguyên. Chưa có gì để trừ hoặc không còn dư thì để trống.
 */
function balanceLots(lots: LotRow[], stockQty: number, editedKey?: number): LotRow[] {
  const others = lots.filter((l) => l.key !== editedKey);
  const target = others.filter((l) => !l.typed).at(-1) ?? (lots.length === 2 ? others.at(-1) : undefined);
  if (!target) return lots;
  const rest = lots.filter((l) => l.key !== target.key);
  const left = round3(stockQty - lotSum(rest));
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

/** stockQty: số vào kho, tổng các lô phải bằng số này. deliveredOn: ngày hàng về; NSX phải bằng hoặc trước ngày này (hàng chưa sản xuất thì không thể về kho). */
function errorsOf(r: Row, stockQty: number, today: string, unit: string, deliveredOn: string): RowErrors {
  const qty = Number(r.qtyReceived);
  if (r.qtyReceived.trim() === '' || !(qty >= 0)) return { qtyReceived: 'Nhập số ≥ 0' };
  if (qty === 0) return {};
  const errors: RowErrors = {};
  if (isPieceUnit(unit) && !Number.isInteger(qty)) {
    errors.qtyReceived = 'Đơn vị đếm cái — nhập số nguyên (không thập phân)';
  }
  if (!(priceOf(r) > 0)) errors.unitPrice = 'Nhập đơn giá > 0';
  if (r.lots.length === 0) return { ...errors, ...dateErrorsOf(r, today, deliveredOn) };
  if (r.lots.some((l) => !(Number(l.qty) > 0) || Object.keys(dateErrorsOf(l, today, deliveredOn)).length > 0) || lotSum(r.lots) !== stockQty) {
    errors.lots = 'Các lô chưa hợp lệ';
  }
  return errors;
}

/** Ô mã lô bị khóa. Không lấy được mã xem trước thì nói rõ là máy sẽ đặt khi lưu. */
function LotCodeBox({ code, loading, ...field }: { code: string | undefined; loading: boolean; id?: string }) {
  return (
    <div {...field} aria-readonly className={`field-control flex cursor-not-allowed items-center whitespace-nowrap bg-rowalt ${code ? 'text-ink' : 'text-ink-faint'}`}>
      {code ?? (loading ? '' : 'Tự sinh khi lưu')}
    </div>
  );
}

/** Cột của hàng lô khi tách lô, dùng chung cho hàng ô và dòng "Lần trước" để thẳng cột. */
const LOT_COLS = 'lg:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_minmax(0,1.2fr)_minmax(0,1.2fr)_2rem]';
/** Cột của hàng ô khi chưa tách lô; hai cột ngày rộng hơn một chút để dòng "Lần trước" phía trên vừa chỗ. */
const ROW_COLS = 'lg:grid-cols-[minmax(0,1.05fr)_minmax(0,0.95fr)_minmax(0,0.95fr)_minmax(0,1.1fr)_minmax(0,1.1fr)]';
/** Dòng "Lần trước" của phiếu bù: màn rộng thì chia cột, màn hẹp thì nối nhau trên một dòng. */
const LAST_ROW = 'flex flex-wrap gap-x-4 gap-y-0.5 whitespace-nowrap text-small text-ink-muted lg:grid lg:gap-x-3';

/**
 * Xác nhận nhập kho phiếu NVL đang chờ (Inter 1 dòng 47): mỗi dòng nhập SL thực nhận (có thể khác dự kiến,
 * 0 = không nhận), mã lô (máy tự đặt, hiện trước mã sẽ lưu), NSX / HSD (nếu có), đơn giá nhập → cộng tồn theo lô.
 * Hàng về gồm nhiều bao khác NSX / HSD thì tách dòng thành nhiều lô; tổng các lô phải bằng số vào kho.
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
  const rules = useReceivingRules();
  const canApprove = useAuth().can('approve');
  // Phiếu bù phần thiếu: tra giá, NSX, HSD đã nhập ở phiếu gốc để so với hàng lần này. Chưa tải xong hoặc lỗi thì chỉ không hiện.
  const originalId = useReceiptDetail(receipt?.id ?? 0).data?.compensates?.id ?? 0;
  const originalLines = useReceiptDetail(receipt ? originalId : 0).data?.receipt.lines ?? [];

  const nextCodes = useNextLotCodes(receipt?.id ?? 0);
  /** Mã lô sẽ lưu của từng dòng phiếu (tách lô thì nhiều mã), cấp lần lượt theo nguyên liệu giống lúc API lưu. */
  const lotCodes: (string | undefined)[][] = [];
  const taken = new Map<number, number>();
  receipt?.lines.forEach((line, i) => {
    const row = rows[i];
    const count = !row || (row.qtyReceived.trim() !== '' && Number(row.qtyReceived) === 0) ? 0 : row.lots.length || 1;
    const start = taken.get(line.rawMaterialId ?? 0) ?? 0;
    const codes = nextCodes.data?.find((m) => m.rawMaterialId === line.rawMaterialId)?.lotCodes ?? [];
    lotCodes.push(Array.from({ length: count }, (_, k) => codes[start + k]));
    taken.set(line.rawMaterialId ?? 0, start + count);
  });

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
      : !ALLOW_DELIVERED_BEFORE_CREATED && deliveredOn < createdOn
        ? `Không được trước ngày lập phiếu (${date(createdOn)})`
        : undefined;
  const dueDate = receipt?.delivery?.dueDate ?? receipt?.expectedDate ?? null;
  const preview = !deliveredError && dueDate ? judgeDelivery(deliveredOn, dueDate) : null;
  // Nhập kho muộn (hàng về trước hôm nay): bắt buộc ghi lý do để quản lý đối chiếu.
  const lateEntry = !deliveredError && deliveredOn < today;
  const noteError = lateEntry && !note.trim() ? 'Hàng về trước hôm nay, vui lòng ghi lý do nhập muộn' : undefined;
  /** Có lô còn hạn dưới mức tối thiểu → khóa nút xác nhận, lý do hiện ngay dưới ô Hạn sử dụng. */
  const blocked = !!receipt?.lines.some((line, i) => !!rows[i] && lifeTooShort(rows[i], line.minShelfLifeDays, deliveredOn));
  const receivedCount = rows.filter((r) => Number(r.qtyReceived) > 0).length;
  /** Mọi món đều ghi 0 → báo ngay cạnh tổng tiền và khóa nút xác nhận. */
  const nothingReceived = rows.length > 0 && rows.every((r) => r.qtyReceived.trim() !== '' && Number(r.qtyReceived) === 0);
  const valid =
    rows.length > 0 &&
    !!receipt &&
    !deliveredError &&
    !noteError &&
    !blocked &&
    receipt.lines.every((line, i) => !!rows[i] && Object.keys(errorsOf(rows[i], stockOf(line, rows[i].qtyReceived), today, line.unit, deliveredOn)).length === 0) &&
    receivedCount > 0;
  const total = rows.reduce((sum, r, i) => {
    const line = receipt?.lines[i];
    return sum + (line && Number(r.qtyReceived) > 0 ? stockOf(line, r.qtyReceived) * priceOf(r) : 0);
  }, 0);

  const complete = useAction(
    async () => {
      const lines = receipt!.lines;
      const shown = lotCodes;
      const saved = await receiptsApi.complete(receipt!.id, {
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
      });
      if (saved.completionPending) return { code: saved.code, changed: [], pending: true };
      // Có người vừa nhập cùng nguyên liệu thì mã thật khác mã đã hiện → báo lại. Không tra được thì thôi, phiếu đã lưu xong.
      const lots = await receiptsApi.detail(saved.id).then((d) => d.lots, () => []);
      const changed = [...new Map(lines.map((l) => [l.rawMaterialId, l.rawMaterialName]))].flatMap(([id, name]) => {
        const before = shown.filter((_, i) => lines[i].rawMaterialId === id).flat();
        const after = lots.filter((l) => l.rawMaterialId === id).map((l) => l.lotCode);
        return after.length && before.every(Boolean) && before.join() !== after.join() ? [`${name}: ${after.join(', ')}`] : [];
      });
      return { code: saved.code, changed, pending: false };
    },
    {
      success: (r) =>
        r.pending
          ? `Đã gửi Chủ cửa hàng duyệt nhập kho ${r.code}. Tồn kho chỉ cộng sau khi được duyệt`
          : `Đã nhập kho ${r.code}${r.changed.length ? `. Có người vừa nhập cùng nguyên liệu nên mã lô đổi thành ${r.changed.join('; ')}` : ''}`,
      onDone: onClose,
    },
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
            <span className="block text-red-fg" aria-live="polite">{nothingReceived && 'Không có món nào được nhận. Hãy hủy phiếu.'}</span>
          </span>
          <Button onClick={onClose}>Hủy bỏ</Button>
          <Button type="submit" variant="primary" disabled={blocked || nothingReceived} loading={complete.isPending}>
            {canApprove ? 'Xác nhận nhập kho' : 'Gửi Chủ duyệt'}
          </Button>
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
              <DateInput value={deliveredOn} onChange={setDeliveredOn} min={ALLOW_DELIVERED_BEFORE_CREATED ? undefined : createdOn} max={today} />
            </Field>
            {preview && dueDate && (
              <p className="flex h-9 items-center gap-1.5 text-small text-ink-muted" aria-live="polite">
                So với ngày hẹn {date(dueDate)}: <span className={`font-medium ${preview.tone === 'red' ? 'text-red-fg' : 'text-ink'}`}>{preview.label}</span>
              </p>
            )}
          </div>

          <div className="mb-2 mt-4 flex items-center gap-1.5">
            <h3 className="text-h2 text-ink">Hàng thực nhận</h3>
            <span className="text-small text-ink-faint">({rows.length} dòng)</span>
            <InfoTip label="Hướng dẫn nhập kho">
              <span className="block font-semibold">Cách điền:</span>
              <span className="block">• Ghi số hàng <b>thực tế nhận được</b>.</span>
              <span className="block">• Món nào không nhận thì ghi số 0.</span>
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
              const qty = Number(r.qtyReceived);
              const stock = stockOf(line, r.qtyReceived);
              const excess = round3(qty - stock);
              const allErrors = errorsOf(r, stock, today, line.unit, deliveredOn);
              const errors: RowErrors = {
                qtyReceived: showErr(`qty-${r.lineId}`) ? allErrors.qtyReceived : undefined,
                unitPrice: showErr(`price-${r.lineId}`) ? allErrors.unitPrice : undefined,
                // Lỗi NSX hiện ngay cả khi chỉ đổi ngày hàng về (NSX đã nhập trước đó trở thành sai).
                mfgDate: r.mfgDate ? allErrors.mfgDate : undefined,
                expDate: showErr(`exp-${r.lineId}`) || showErr(`mfg-${r.lineId}`) ? allErrors.expDate : undefined,
              };
              const split = r.lots.length > 0 && qty > 0;
              const patchLot = (key: number, p: Partial<LotRow>) => patch({ lots: r.lots.map((l) => (l.key === key ? { ...l, ...p } : l)) });
              const left = round3(stock - lotSum(r.lots));
              // Chưa gõ xong số lượng các lô thì chưa báo; gõ đủ (hoặc đã bấm xác nhận) mà lệch mới báo đỏ.
              const sumError = split && left !== 0 && (touched || left < 0 || r.lots.every((l) => l.qty.trim() !== ''));
              const lotQtyError = (l: LotRow) => (showErr(`lot-${l.key}`) && !(Number(l.qty) > 0) ? 'Nhập số > 0' : undefined);
              const hasError =
                Object.values(errors).some(Boolean) ||
                lifeTooShort(r, line.minShelfLifeDays, deliveredOn) ||
                sumError ||
                (split && r.lots.some((l) => !!lotQtyError(l) || Object.keys(dateErrorsOf(l, today, deliveredOn)).length > 0));
              const skipped = r.qtyReceived.trim() !== '' && qty === 0;
              const piece = isPieceUnit(line.unit);
              const variance = varianceOf(r.qtyReceived, line.qtyExpected, line.qtyTolerancePercent);
              /** Dòng nhỏ dưới ô Hạn sử dụng: xanh lá khi đủ số ngày tối thiểu, đỏ khi thiếu. */
              const lifeHint = (lot: Pick<LotRow, 'expDate'>) => {
                if (skipped || (lot.expDate && lot.expDate < today)) return undefined;
                const life = shelfLifeOf(lot.expDate, deliveredOn, line.minShelfLifeDays);
                return life && (
                  <span className={`block ${severityClass[life.severity]}`} aria-live="polite">
                    Còn {life.left} ngày
                    {life.severity === 'danger' && `, cần tối thiểu ${line.minShelfLifeDays} ngày. Không nhận lô này.`}
                  </span>
                );
              };
              // Phiếu gốc tách nhiều lô thì ngày là của lô gần hết hạn nhất.
              const last = skipped ? undefined : originalLines.find((l) => l.rawMaterialId === line.rawMaterialId);
              const lastPrice = last?.unitPrice ? `Giá ${money(last.unitPrice)}` : '';
              const lastMfg = last?.mfgDate ? `Sản xuất ${date(last.mfgDate)}` : '';
              const lastExp = last?.expDate ? `Hạn dùng ${date(last.expDate)}` : '';
              const lineTotal = qty > 0 ? stock * priceOf(r) : 0;
              return (
                <li key={line.id} className={`rounded-md border ${hasError ? 'border-red-fg/60' : 'border-line'} ${skipped ? 'bg-rowalt/60' : 'bg-card'}`}>
                  <div className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-t-md border-b border-line bg-rowalt/60 px-3 py-2">
                    <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-primary text-micro font-semibold text-card">{i + 1}</span>
                    <span className="font-semibold text-ink">{line.rawMaterialName}</span>
                    <span className="text-small text-ink-faint">{line.rawMaterialCode}</span>
                    <span className="ml-auto text-small text-ink-muted">
                      Thành tiền <span className="ml-1 text-body font-semibold tabular-nums text-ink">{lineTotal > 0 ? money(lineTotal) : '-'}</span>
                    </span>
                  </div>
                  {/* Phía trên hàng ô, cùng lưới cột với các ô bên dưới nên mỗi giá trị thẳng với ô của nó. Đã tách lô thì ngày nằm trên hàng lô. */}
                  {(lastPrice || (!split && (lastMfg || lastExp))) && (
                    <p className={`${LAST_ROW} px-3 pt-2.5 ${ROW_COLS}`}>
                      <span>Lần trước:</span>
                      {lastPrice && <span className="lg:col-start-2">{lastPrice}</span>}
                      {!split && lastMfg && <span className="lg:col-start-4">{lastMfg}</span>}
                      {!split && lastExp && <span className="lg:col-start-5">{lastExp}</span>}
                    </p>
                  )}
                  <div className={`grid gap-3 px-3 pt-3 sm:grid-cols-2 ${ROW_COLS} ${skipped ? 'pb-3' : 'pb-2'}`}>
                    <Field label={`Thực nhận (${unitLabel(line.unit)})`} required error={errors.qtyReceived} tip={
                      <>
                        {rules.data && <span className="block">Mức lệch cho phép so với số lượng đặt:</span>}
                        {rules.data && qtyToleranceRules(rules.data.qtyTolerance).map((rule) => <span key={rule} className="block">• {rule}</span>)}
                        <span className="block">Thiếu quá mức thì phiếu ghi giao thiếu. Dư quá mức thì chỉ số đặt vào kho, phần dư chờ Chủ cửa hàng quyết định.</span>
                      </>
                    } hint={
                      // Không xuống dòng: chữ dài thì lấn sang chỗ trống dưới ô bên cạnh, không bị gò trong cột hẹp.
                      <span className="flex flex-col gap-0.5 whitespace-nowrap" aria-live="polite">
                        <span>Đặt {num(line.qtyExpected)} {unitLabel(line.unit)}</span>
                        {variance ? (
                          <span className={severityClass[varianceSeverity(variance.percent, line.qtyTolerancePercent)]}>
                            {variance.diff < 0 ? 'Thiếu' : 'Dư'} {num(Math.abs(variance.diff))} {unitLabel(line.unit)} ({variance.percent.toLocaleString('vi-VN', { maximumFractionDigits: 2 })}%)
                            {line.qtyTolerancePercent > 0
                              ? `, ${variance.over ? 'vượt' : 'trong'} mức cho phép ${num(line.qtyTolerancePercent)}%`
                              : ', không cho phép lệch'}
                          </span>
                        ) : (
                          <span className={qty === line.qtyExpected ? severityClass.ok : undefined}>
                            {qty === line.qtyExpected ? 'Đủ số lượng, ' : ''}
                            {qty === line.qtyExpected ? (line.qtyTolerancePercent > 0 ? 'cho' : 'không cho') : line.qtyTolerancePercent > 0 ? 'Cho' : 'Không cho'} phép lệch
                            {line.qtyTolerancePercent > 0 && ` ${num(line.qtyTolerancePercent)}%`}
                          </span>
                        )}
                        {excess > 0 && (
                          <span className="font-medium text-ink">
                            Vào kho {num(stock)} {unitLabel(line.unit)}, {num(excess)} {unitLabel(line.unit)} chờ Chủ cửa hàng quyết định
                          </span>
                        )}
                      </span>
                    }>
                      <Input
                        inputMode={piece ? 'numeric' : 'decimal'}
                        className="text-right"
                        value={r.qtyReceived}
                        onChange={(e) => {
                          const next = cleanQty(e.target.value, piece);
                          patch({ qtyReceived: next, lots: balanceLots(r.lots, stockOf(line, next)) });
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
                        {/* Mã lô nguyên liệu luôn do máy tự đặt, ô này chỉ hiện trước mã sẽ lưu. */}
                        <Field
                          label="Mã lô"
                          tip={<><span className="block">Máy tự đặt, không sửa được.</span><span className="block">Ví dụ: <b>NVL-261123-01</b> = lô thứ 1 của nguyên liệu này trong ngày 23/11/2026.</span></>}
                        >
                          <LotCodeBox code={lotCodes[i]?.[0]} loading={nextCodes.isLoading} />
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
                        <Field label="Hạn sử dụng" error={errors.expDate} tip={expTip(line.minShelfLifeDays)} hint={lifeHint(r)}>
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
                      {(lastMfg || lastExp) && (
                        <li className={`${LAST_ROW} ${LOT_COLS}`}>
                          <span>Lần trước:</span>
                          {lastMfg && <span className="lg:col-start-3">{lastMfg}</span>}
                          {lastExp && <span className="lg:col-start-4">{lastExp}</span>}
                        </li>
                      )}
                      {r.lots.map((l, li) => {
                        const lotErr = dateErrorsOf(l, today, deliveredOn);
                        // Từ lô 2 trở đi ẩn nhãn trên màn rộng (vẫn đọc được bằng trình đọc màn hình) cho gọn.
                        const hideLabel = li > 0 ? 'lg:[&>label]:sr-only' : '';
                        return (
                          <li key={l.key} className={`grid gap-3 sm:grid-cols-2 ${LOT_COLS}`}>
                            <Field label="Mã lô" className={hideLabel}>
                              <LotCodeBox code={lotCodes[i]?.[li]} loading={nextCodes.isLoading} />
                            </Field>
                            <Field label={`Số lượng (${unitLabel(line.unit)})`} required className={hideLabel} error={lotQtyError(l)}>
                              <Input
                                inputMode={piece ? 'numeric' : 'decimal'}
                                className="text-right"
                                value={l.qty}
                                onChange={(e) => {
                                  const next = cleanLotQty(e.target.value, piece);
                                  const lots = r.lots.map((x) => (x.key === l.key ? { ...x, qty: next, typed: next !== '' } : x));
                                  patch({ lots: balanceLots(lots, stock, l.key) });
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
                            <Field label="Hạn sử dụng" className={hideLabel} error={lotErr.expDate} tip={li === 0 ? expTip(line.minShelfLifeDays) : undefined} hint={lifeHint(l)}>
                              <DateInput min={today} value={l.expDate} onChange={(v) => patchLot(l.key, { expDate: v })} />
                            </Field>
                            <span className={`flex items-start justify-end ${li === 0 ? 'lg:pt-[26px]' : ''}`}>
                              <IconButton
                                label={`Xóa lô ${li + 1} của ${line.rawMaterialName}`}
                                onClick={() => {
                                  const rest = r.lots.filter((x) => x.key !== l.key);
                                  // Còn một lô = không tách nữa: trả ngày của lô đó về dòng.
                                  patch(rest.length > 1 ? { lots: balanceLots(rest, stock) } : { lots: [], mfgDate: rest[0].mfgDate, expDate: rest[0].expDate });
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
                              ? [...r.lots, newLot({ qty: left > 0 && left < stock ? String(left) : '' })]
                              : [newLot({ mfgDate: r.mfgDate, expDate: r.expDate }), newLot()],
                          })
                        }
                      >
                        <Plus size={13} aria-hidden /> {split ? 'Thêm lô' : 'Tách lô'}
                      </button>
                      {sumError && (
                        <span className="ml-auto tabular-nums text-red-fg" aria-live="polite">
                          Tổng các lô {left > 0 ? 'còn thiếu' : 'đang thừa'} {num(Math.abs(left))} {unitLabel(line.unit)} so với {excess > 0 ? 'số vào kho' : 'thực nhận'}
                        </span>
                      )}
                    </div>
                  )}
                </li>
              );
            })}
          </ul>

          <Field
            label="Ghi chú"
            className="mt-4"
            required={lateEntry}
            error={showErr('note') ? noteError : undefined}
            tip={lateEntry && (
              <>
                <span className="block">• Bắt buộc khi ngày hàng về trước hôm nay (nhập muộn).</span>
                <span className="block">• Ghi rõ vì sao hàng về hôm trước mà hôm nay mới nhập, ví dụ hàng về ngoài giờ làm.</span>
              </>
            )}
          >
            <Textarea rows={2} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} onBlur={() => see('note')} />
          </Field>
        </>
      )}
    </Modal>
  );
}
