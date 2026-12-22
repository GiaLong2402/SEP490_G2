import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, money, num } from '@/shared/lib/format';
import { Button, Card, Chip, Field, Modal, Textarea } from '@/shared/ui';
import { receiptsApi } from '../api';
import { useCompletionRequest, useUnitLabel } from '../hooks';
import { compensationUrl } from '../variance';
import type { RawReceiptCompleteLineInput, RawReceiptReviewInput, ReceiptLineView, ReceiptListItem } from '../types';

type ExcessAction = NonNullable<RawReceiptReviewInput['excessAction']>;
type ShortAction = NonNullable<RawReceiptReviewInput['shortAction']>;

/** Lệch so với số đặt; over = vượt mức cho phép của dòng (giống API). */
function varianceOf(line: ReceiptLineView, received: number) {
  if (!(line.qtyExpected > 0)) return null;
  const diff = Math.round((received - line.qtyExpected) * 1000) / 1000;
  if (diff === 0) return null;
  const over = (Math.abs(diff) / line.qtyExpected) * 100 > line.qtyTolerancePercent + 1e-9;
  return { diff, over };
}

/** HSD hiển thị: tách lô thì liệt kê từng lô. */
function expText(input: RawReceiptCompleteLineInput) {
  if (input.lots?.length) return input.lots.map((l) => `${num(l.qty)}: ${l.expDate ? date(l.expDate) : 'không HSD'}`).join('; ');
  return input.expDate ? date(input.expDate) : '-';
}

/**
 * Thẻ trên trang chi tiết khi phiếu chờ Chủ duyệt nhập kho: tóm tắt nhân viên kho đã khai gì, món nào dư / thiếu.
 * Chỉ để xem; quyết định xử lý nằm trong hộp thoại Duyệt nhập kho.
 */
export function PendingCompletionCard({ receipt }: { receipt: ReceiptListItem }) {
  const request = useCompletionRequest(receipt.id);
  const unitLabel = useUnitLabel();
  const declared = request.data?.declared;
  const rows = receipt.lines.map((line) => {
    const input = declared?.lines.find((l) => l.lineId === line.id);
    const received = input?.qtyReceived ?? 0;
    return { line, received, price: input?.unitPrice ?? 0, variance: varianceOf(line, received) };
  });
  const overCount = rows.filter((r) => r.variance?.over).length;
  // Dư vượt mức mà Chủ không lấy thì chỉ số đặt vào kho → tổng tiền thấp hơn.
  const excessAmount = rows.reduce(
    (sum, r) => sum + (r.variance?.over && r.variance.diff > 0 ? r.variance.diff * r.price : 0),
    0,
  );
  const total = request.data?.totalAmount ?? 0;

  return (
    <Card
      title={
        <span className="flex items-center gap-2">
          Nhân viên kho đã khai nhập kho
          <Chip tone="amber">Chờ Chủ duyệt</Chip>
        </span>
      }
      actions={declared && (overCount > 0 ? <Chip tone="red">{overCount} món lệch vượt mức</Chip> : <Chip tone="green">Không lệch vượt mức</Chip>)}
      flush
    >
      {request.isLoading && <p className="px-4 py-3 text-small text-ink-muted">Đang tải dữ liệu nhân viên đã khai…</p>}
      {request.isError && <p className="px-4 py-3 text-small text-red-fg">Không tải được dữ liệu nhân viên đã khai.</p>}
      {declared && (
        <>
          <dl className="grid grid-cols-2 gap-px border-b border-line bg-line sm:grid-cols-4">
            {[
              { label: 'Người khai', value: request.data?.requestedByName ?? 'Nhân viên kho' },
              { label: 'Khai lúc', value: dateTimeFull(request.data!.requestedAt) },
              { label: 'Ngày hàng về', value: declared.deliveredOn ? date(declared.deliveredOn) : '-' },
              {
                label: 'Tổng tiền theo thực nhận',
                value: <span className="tabular-nums">{money(total)}</span>,
                sub: excessAmount > 0 ? `Không lấy phần dư: ${money(total - excessAmount)}` : null,
              },
            ].map((item) => (
              <div key={item.label} className="bg-card px-4 py-2.5">
                <dt className="text-small text-ink-muted">{item.label}</dt>
                <dd className="font-semibold text-ink">{item.value}</dd>
                {item.sub && <dd className="text-small text-ink-faint">{item.sub}</dd>}
              </div>
            ))}
          </dl>

          <table className="w-full text-body">
            <thead className="bg-rowalt text-small text-ink-muted">
              <tr>
                <th className="px-4 py-2 text-left font-medium">Nguyên liệu</th>
                <th className="px-4 py-2 text-right font-medium">Đặt</th>
                <th className="px-4 py-2 text-right font-medium">Thực nhận</th>
                <th className="px-4 py-2 text-right font-medium">So với đặt</th>
              </tr>
            </thead>
            <tbody>
              {rows.map(({ line, received, variance }) => (
                <tr key={line.id} className="border-t border-line">
                  <td className="px-4 py-2 font-medium text-ink">{line.rawMaterialName}</td>
                  <td className="px-4 py-2 text-right tabular-nums text-ink-muted">{num(line.qtyExpected)} {unitLabel(line.unit)}</td>
                  <td className={`px-4 py-2 text-right font-semibold tabular-nums ${variance?.over ? 'text-red-fg' : 'text-ink'}`}>
                    {num(received)} {unitLabel(line.unit)}
                  </td>
                  <td className="px-4 py-2 text-right">
                    {!variance ? (
                      <Chip tone="green">Đủ</Chip>
                    ) : (
                      <Chip tone={variance.over ? 'red' : 'amber'}>
                        {variance.diff < 0 ? 'Thiếu' : 'Dư'} {num(Math.abs(variance.diff))} · {variance.over ? 'vượt mức' : 'trong mức'}
                      </Chip>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>

          {declared.note && (
            <div className="border-t border-line px-4 py-3">
              <p className="rounded-md bg-amber-bg px-3 py-2 text-small text-amber-fg">
                <span className="font-semibold">Ghi chú của kho:</span> {declared.note}
              </p>
            </div>
          )}
        </>
      )}
    </Card>
  );
}

function Choice<T extends string>({ name, value, options, onChange }: { name: string; value: T | ''; options: { value: T; label: string }[]; onChange: (v: T) => void }) {
  return (
    <div className="flex flex-wrap gap-2">
      {options.map((o) => (
        <label
          key={o.value}
          className={`flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2 transition-colors ${value === o.value ? 'border-primary bg-primary-soft' : 'border-line hover:bg-rowalt'}`}
        >
          <input type="radio" name={name} className="h-4 w-4 shrink-0 accent-[var(--primary)]" checked={value === o.value} onChange={() => onChange(o.value)} />
          <span className="font-medium text-ink">{o.label}</span>
        </label>
      ))}
    </div>
  );
}

/**
 * Chủ duyệt nhập kho phiếu NVL do nhân viên kho khai: xem số thực nhận so với số đặt, món dư / thiếu vượt mức thì
 * chọn luôn cách xử lý, bấm Duyệt một lần là nhập kho xong. Từ chối thì phiếu về Chờ nhập để nhân viên khai lại.
 */
export function RawReceiptReviewModal({ receipt, onClose }: { receipt: ReceiptListItem | null; onClose: () => void }) {
  const request = useCompletionRequest(receipt?.id ?? 0);
  const unitLabel = useUnitLabel();
  const navigate = useNavigate();
  const [excessAction, setExcessAction] = useState<ExcessAction | ''>('');
  const [shortAction, setShortAction] = useState<ShortAction | ''>('');
  const [note, setNote] = useState('');
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    setExcessAction('');
    setShortAction('');
    setNote('');
    setTouched(false);
  }, [receipt]);

  const declared = request.data?.declared;
  const rows = (receipt?.lines ?? []).map((line) => {
    const input = declared?.lines.find((l) => l.lineId === line.id);
    const received = input?.qtyReceived ?? 0;
    return { line, input, received, variance: varianceOf(line, received) };
  });
  const excessRows = rows.filter((r) => r.variance?.over && r.variance.diff > 0);
  const shortRows = rows.filter((r) => r.variance?.over && r.variance.diff < 0);
  const items = (list: typeof rows) =>
    list.map((r) => `${r.line.rawMaterialName} ${num(Math.abs(r.variance!.diff))} ${unitLabel(r.line.unit)}`).join(', ');
  const excessError = touched && excessRows.length > 0 && !excessAction ? 'Vui lòng chọn cách xử lý phần dư' : undefined;
  const shortError = touched && shortRows.length > 0 && !shortAction ? 'Vui lòng chọn cách xử lý phần thiếu' : undefined;

  const review = useAction(
    async (approved: boolean) => {
      const saved = await receiptsApi.reviewCompletion(receipt!.id, {
        approved,
        note: note.trim() || null,
        excessAction: approved && excessRows.length ? (excessAction as ExcessAction) : null,
        shortAction: approved && shortRows.length ? (shortAction as ShortAction) : null,
      });
      return { saved, code: saved.code, approved, compensate: approved && shortRows.length > 0 && shortAction === 'compensate' };
    },
    {
      success: (r) =>
        !r.approved
          ? `Đã từ chối nhập kho ${r.code}. Phiếu quay về Chờ nhập`
          : r.compensate
            ? `Đã nhập kho ${r.code}. Điền ngày hẹn giao để lập phiếu bù phần thiếu`
            : `Đã nhập kho ${r.code}`,
      onDone: (r) => {
        onClose();
        // Chọn lập phiếu bù: mở luôn form phiếu bù (điền sẵn món thiếu). Đóng form giữa chừng thì phiếu vẫn còn nút "Lập phiếu bù".
        if (r.compensate) navigate(compensationUrl(r.saved));
      },
    },
  );

  return (
    <Modal
      open={!!receipt}
      title={receipt ? `Duyệt nhập kho · ${receipt.code}` : ''}
      width="xl"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if ((excessRows.length && !excessAction) || (shortRows.length && !shortAction)) return;
        review.mutate(true);
      }}
      footer={
        <>
          <span className="mr-auto self-center text-small text-ink-muted">
            Tổng tiền nhập <span className="ml-1 text-h1 tabular-nums text-ink">{money(request.data?.totalAmount ?? 0)}</span>
          </span>
          <Button onClick={onClose}>Đóng</Button>
          <Button variant="danger" loading={review.isPending && review.variables === false} disabled={!declared} onClick={() => review.mutate(false)}>
            Từ chối
          </Button>
          <Button type="submit" variant="primary" loading={review.isPending && review.variables === true} disabled={!declared}>
            Duyệt nhập kho
          </Button>
        </>
      }
    >
      {receipt && (
        <div className="space-y-4">
          {request.isLoading && <p className="text-small text-ink-muted">Đang tải dữ liệu nhân viên đã khai…</p>}
          {request.isError && <p className="text-small text-red-fg">Không tải được yêu cầu nhập kho. Có thể yêu cầu đã được xử lý.</p>}
          {declared && (
            <>
              <p className="text-small text-ink-muted">
                {request.data?.requestedByName ?? 'Nhân viên kho'} khai lúc {dateTimeFull(request.data!.requestedAt)}
                {declared.deliveredOn && <> · Hàng về {date(declared.deliveredOn)}</>}
                {declared.note && <> · Ghi chú: {declared.note}</>}
              </p>
              <div className="overflow-x-auto rounded-md border border-line">
                <table className="w-full text-small">
                  <thead className="bg-rowalt text-ink-muted">
                    <tr>
                      <th className="px-3 py-2 text-left font-medium">Nguyên liệu</th>
                      <th className="px-3 py-2 text-right font-medium">Đặt</th>
                      <th className="px-3 py-2 text-right font-medium">Thực nhận</th>
                      <th className="px-3 py-2 text-left font-medium">Lệch</th>
                      <th className="px-3 py-2 text-right font-medium">Đơn giá</th>
                      <th className="px-3 py-2 text-left font-medium">Hạn sử dụng</th>
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map(({ line, input, received, variance }) => (
                      <tr key={line.id} className="border-t border-line">
                        <td className="px-3 py-2 font-medium text-ink">{line.rawMaterialName}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{num(line.qtyExpected)} {unitLabel(line.unit)}</td>
                        <td className="px-3 py-2 text-right tabular-nums text-ink">{num(received)} {unitLabel(line.unit)}</td>
                        <td className={`px-3 py-2 ${variance?.over ? 'font-medium text-red-fg' : 'text-ink-muted'}`}>
                          {variance ? `${variance.diff < 0 ? 'Thiếu' : 'Dư'} ${num(Math.abs(variance.diff))}${variance.over ? ', vượt mức' : ''}` : 'Đủ'}
                        </td>
                        <td className="px-3 py-2 text-right tabular-nums">{input?.unitPrice ? money(input.unitPrice) : '-'}</td>
                        <td className="px-3 py-2">{input && received > 0 ? expText(input) : '-'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

              {excessRows.length > 0 && (
                <fieldset>
                  <legend className="mb-1.5 text-small font-medium text-ink">
                    Giao dư vượt mức: {items(excessRows)} <span className="text-red-fg">*</span>
                  </legend>
                  <Choice
                    name="excess-action"
                    value={excessAction}
                    onChange={setExcessAction}
                    options={[
                      { value: 'receive', label: 'Nhận phần dư' },
                      { value: 'reject', label: 'Không lấy, trả nhà cung cấp' },
                    ]}
                  />
                  <p className="mt-1 text-small text-ink-faint">Nhận thì phần dư vào kho cùng hạn sử dụng và đơn giá đã khai.</p>
                  {excessError && <p className="mt-1 text-small text-red-fg">{excessError}</p>}
                </fieldset>
              )}

              {shortRows.length > 0 && (
                <fieldset>
                  <legend className="mb-1.5 text-small font-medium text-ink">
                    Giao thiếu vượt mức: {items(shortRows)} <span className="text-red-fg">*</span>
                  </legend>
                  <Choice
                    name="short-action"
                    value={shortAction}
                    onChange={setShortAction}
                    options={[
                      { value: 'accept', label: 'Chấp nhận thiếu' },
                      { value: 'compensate', label: 'Lập phiếu bù' },
                    ]}
                  />
                  {shortAction === 'compensate' && (
                    <p className="mt-1 text-small text-ink-faint">Duyệt xong sẽ mở form lập phiếu bù, điền sẵn món thiếu để bạn chọn ngày hẹn giao.</p>
                  )}
                  {shortError && <p className="mt-1 text-small text-red-fg">{shortError}</p>}
                </fieldset>
              )}

              <Field label="Ghi chú" tip="Không bắt buộc. Từ chối thì nên ghi lý do để nhân viên kho khai lại cho đúng.">
                <Textarea rows={2} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
              </Field>
            </>
          )}
        </div>
      )}
    </Modal>
  );
}
