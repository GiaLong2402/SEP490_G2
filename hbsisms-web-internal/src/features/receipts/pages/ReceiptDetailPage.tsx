import { useState, type ReactNode } from 'react';
import { PackageCheck, PackagePlus, Plus, XCircle } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { useAuth } from '@/features/auth';
import { receiptStatusMeta, receiptTypeLabels } from '@/shared/domain/enums';
import { date, dateTimeFull, money, num } from '@/shared/lib/format';
import { Button, Card, Chip, ErrorState, LinkButton, PageHeader, PageLoading } from '@/shared/ui';
import { AcceptShortDialog } from '../components/AcceptShortDialog';
import { CancelReceiptModal } from '../components/CancelReceiptModal';
import { deliveryBadge } from '../components/DeliveryInfo';
import { FinishedReceiptCompleteModal } from '../components/FinishedReceiptCompleteModal';
import { RawReceiptCompleteModal } from '../components/RawReceiptCompleteModal';
import { PendingCompletionCard, RawReceiptReviewModal } from '../components/RawReceiptReviewModal';
import { ReceiptExcessModal } from '../components/ReceiptExcessModal';
import { RejectExcessDialog } from '../components/RejectExcessDialog';
import { compensationUrl, deliveredOf, excessLines, overLabel, shortLines } from '../variance';
import { useReceiptDetail, useUnitLabel } from '../hooks';
import { useCanCancelReceipt, useCanCompensate, useCanDecideExcess } from '../permissions';
import { severityClass, shelfLifeOf, varianceSeverity } from '../severity';
import type { ReceiptDetail, ReceiptEventType, ReceiptLineView, ReceiptLink, ReceiptListItem } from '../types';

const EVENT_LABELS: Record<ReceiptEventType, string> = {
  created: 'Lập phiếu',
  completion_requested: 'Gửi Chủ duyệt nhập kho',
  completion_approved: 'Chủ duyệt nhập kho',
  completion_rejected: 'Chủ từ chối nhập kho',
  completed: 'Nhập kho',
  excess: 'Nhập thêm phần dư',
  excess_rejected: 'Không lấy phần dư, trả nhà cung cấp',
  compensated: 'Lập phiếu bù',
  compensation_completed: 'Phiếu bù đã nhập kho',
  short_accepted: 'Chấp nhận thiếu, không nhập bù',
  cancelled: 'Hủy phiếu',
};

/** Các bước mà ghi chú là lý do (từ chối, không lấy dư, chấp nhận thiếu, hủy phiếu) nên hiện kèm chữ "Lý do:". */
const REASON_EVENTS = new Set<ReceiptEventType>(['completion_rejected', 'excess_rejected', 'short_accepted', 'cancelled']);

const round3 = (n: number) => Math.round(n * 1000) / 1000;

function Info({ label, value, sub, subTone = 'text-ink-faint' }: { label: string; value: ReactNode; sub?: ReactNode; subTone?: string }) {
  return (
    <div className="min-w-0">
      <dt className="text-small text-ink-muted">{label}</dt>
      <dd className="mt-0.5 break-words font-medium text-ink">{value}</dd>
      {sub && <dd className={`text-small ${subTone}`}>{sub}</dd>}
    </div>
  );
}

/** Mã các phiếu liên quan, bấm mở chi tiết; phiếu đã hủy thì ghi rõ. */
function ReceiptLinks({ links }: { links: ReceiptLink[] }) {
  return links.map((l) => (
    <div key={l.id}>
      <Link to={`/receipts/${l.id}`} className="num text-primary hover:underline">{l.code}</Link>
      {l.status === 'cancelled' && <span className="font-normal text-ink-faint"> (đã hủy)</span>}
    </div>
  ));
}

/** Nhà cung cấp, ngày hẹn, ngày hàng về kèm sớm / trễ. Chữ đỏ chỉ khi giao trễ hoặc quá hẹn. */
function GeneralInfo({ detail }: { detail: ReceiptDetail }) {
  const { receipt: r, compensates, compensations = [] } = detail;
  const d = r.delivery;
  const badge = d?.status ? deliveryBadge(d.status, d.days) : null;
  const late = d?.status === 'late' || d?.status === 'overdue' || (d?.status === 'waiting' && (d.days ?? 0) < 0);
  const badgeText = badge && { sub: badge.label, subTone: late ? 'font-medium text-red-fg' : 'text-ink-faint' };
  const due = d?.dueDate ?? r.expectedDate;
  return (
    <Card title="Thông tin chung">
      <dl className="grid grid-cols-2 gap-x-6 gap-y-4 sm:grid-cols-3">
        <Info
          label={r.receiptType === 'raw' ? 'Nhà cung cấp' : 'Nguồn hàng'}
          value={r.supplierId ? <Link to={`/suppliers/${r.supplierId}`} className="text-primary hover:underline">{r.supplierName}</Link> : r.supplierName || r.source || '-'}
        />
        {(due || r.receiptType === 'raw') && (
          <Info label={r.receiptType === 'raw' ? 'Ngày hẹn giao' : 'Ngày dự kiến về'} value={due ? date(due) : 'Không hẹn'} {...(d?.deliveredOn ? {} : badgeText)} />
        )}
        {d?.deliveredOn && <Info label="Ngày hàng về" value={date(d.deliveredOn)} {...badgeText} />}
        {r.forProductionOrderId && (
          <Info
            label="Mua cho lệnh sản xuất"
            value={<Link to={`/production-orders/${r.forProductionOrderId}`} className="num text-primary hover:underline">{r.forProductionOrderCode}</Link>}
          />
        )}
        {compensates && <Info label="Bù phần thiếu của phiếu" value={<ReceiptLinks links={[compensates]} />} />}
        {compensations.length > 0 && <Info label="Đã lập phiếu bù" value={<ReceiptLinks links={compensations} />} />}
      </dl>
    </Card>
  );
}

const TH = 'h-[34px] whitespace-nowrap px-3 text-micro font-semibold uppercase tracking-wide first:pl-4 last:pr-4';
const TD = 'whitespace-nowrap px-3 py-2.5 align-top tabular-nums first:pl-4 last:pr-4';

/** Số giao lệch bao nhiêu so với số đặt; over = quá mức cho phép của món. null = chưa nhập kho. */
function varianceOf(line: ReceiptLineView) {
  const delivered = deliveredOf(line);
  if (delivered === null) return null;
  const diff = round3(delivered - line.qtyExpected);
  const percent = line.qtyExpected > 0 ? (Math.abs(diff) / line.qtyExpected) * 100 : 0;
  return { diff, percent, over: percent > line.qtyTolerancePercent + 1e-9 };
}
const percentText = (n: number) => `${n.toLocaleString('vi-VN', { maximumFractionDigits: 2 })}%`;

/** Dòng trên: thiếu / dư bao nhiêu và mấy %. Dòng dưới: so với mức cho phép. Dòng trên xanh lá khi trong mức, đỏ khi vượt. */
function Variance({ line, unit }: { line: ReceiptLineView; unit: string }) {
  const v = varianceOf(line);
  if (!v) return <span className="text-ink-faint">-</span>;
  const allowed = line.qtyTolerancePercent;
  return (
    <>
      <div className={severityClass[varianceSeverity(v.percent, allowed)]}>
        {v.diff === 0 ? 'Đủ' : `${v.diff < 0 ? 'Thiếu' : 'Dư'} ${num(Math.abs(v.diff))} ${unit} (${percentText(v.percent)})`}
      </div>
      <div className="text-ink-faint">
        {allowed > 0 ? (v.diff === 0 ? `Cho phép lệch ${num(allowed)}%` : `${v.over ? 'Vượt' : 'Trong'} mức cho phép ${num(allowed)}%`) : 'Không cho phép lệch'}
      </div>
    </>
  );
}

/** Phần giao dư đang ở đâu: còn chờ Chủ, đã nhập thêm hay đã trả. Phiếu cũ không có số giao riêng thì phần dư đã vào kho hết. */
function excessAdvice(line: ReceiptLineView, unit: string, canDecide: boolean) {
  const received = line.qtyReceived ?? 0;
  const taken = round3(received - line.qtyExpected);
  if (line.qtyExcessPending) {
    return `${num(line.qtyExcessPending)} ${unit} chưa vào kho, chưa tính tiền${canDecide ? '.' : ', chờ Chủ cửa hàng quyết định.'}`;
  }
  const returned = round3((deliveredOf(line) ?? 0) - received);
  if (returned <= 0) return 'Phần dư đã vào kho và đã tính tiền.';
  return `${taken > 0 ? `Đã nhập thêm ${num(taken)} ${unit}. ` : ''}Không lấy ${num(returned)} ${unit}, trả nhà cung cấp.`;
}

/** Phần thiếu đang xử lý tới đâu, và còn chờ Chủ chọn không (phiếu cũ chưa có cờ chờ thì xét theo phiếu bù và lịch sử). */
function shortState({ receipt: r, compensations = [], history }: ReceiptDetail) {
  /** Phiếu bù đã hủy thì coi như chưa lập. */
  const active = compensations.filter((c) => c.status !== 'cancelled');
  const accepted = active.length === 0 && history.some((e) => e.type === 'short_accepted');
  return { active, accepted, waiting: shortLines(r).length > 0 && active.length === 0 && (!accepted || !!r.delivery?.shortPending) };
}

/** Món lệch quá mức cho phép và các lựa chọn của Chủ; không có món nào thì không hiện thẻ. */
function VarianceAdvice({ detail, onAccept, onTake, onReject }: { detail: ReceiptDetail; onAccept: () => void; onTake: () => void; onReject: () => void }) {
  const { receipt: r } = detail;
  const unitLabel = useUnitLabel();
  const canCompensate = useCanCompensate();
  const canDecideExcess = useCanDecideExcess();
  const short = shortLines(r);
  const over = r.status === 'completed' ? r.lines.filter((line) => { const v = varianceOf(line); return !!v?.over && v.diff > 0; }) : [];
  const { active, accepted, waiting } = shortState(detail);
  if (short.length === 0 && over.length === 0) return null;
  const shortAdvice = active.length > 0
    ? `Đã lập phiếu bù ${active.map((c) => c.code).join(', ')}.`
    : waiting
      ? canCompensate ? '' : 'Chờ Chủ cửa hàng quyết định.'
      : accepted ? 'Đã chấp nhận thiếu, không nhập bù.' : '';
  return (
    <Card title="Hướng xử lý">
      <div className="divide-y divide-line [&>*+*]:pt-4 [&>*:not(:last-child)]:pb-4">
        {short.length > 0 && (
          <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
            <ul className="min-w-0 space-y-3">
              {short.map(({ line, qty }) => (
                <li key={line.id}>
                  <div className="font-medium text-ink">{line.rawMaterialName} giao thiếu {num(qty)} {unitLabel(line.unit)}</div>
                  <div className="text-small text-ink-muted">{`${line.qtyReceived ? 'Tiền chỉ tính trên số thực nhận. ' : ''}${shortAdvice}`}</div>
                </li>
              ))}
            </ul>
            {waiting && canCompensate && (
              <div className="ml-auto flex gap-2">
                <Button onClick={onAccept}>Chấp nhận thiếu</Button>
                <LinkButton to={compensationUrl(r)} variant="primary" icon={<Plus size={15} aria-hidden />}>Lập phiếu bù</LinkButton>
              </div>
            )}
          </div>
        )}
        {over.length > 0 && (
          <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
            <ul className="min-w-0 space-y-3">
              {over.map((line) => (
                <li key={line.id}>
                  <div className="font-medium text-ink">{line.rawMaterialName} giao dư {num(varianceOf(line)?.diff)} {unitLabel(line.unit)}</div>
                  <div className="text-small text-ink-muted">{excessAdvice(line, unitLabel(line.unit), canDecideExcess)}</div>
                </li>
              ))}
            </ul>
            {canDecideExcess && excessLines(r).length > 0 && (
              <div className="ml-auto flex gap-2">
                <Button onClick={onReject}>Không lấy</Button>
                <Button variant="primary" icon={<PackagePlus size={15} aria-hidden />} onClick={onTake}>Nhập thêm</Button>
              </div>
            )}
          </div>
        )}
      </div>
    </Card>
  );
}

/** Hạn của lô lúc hàng về, cùng mức màu với form nhập kho. */
function LotLife({ expDate, line, r }: { expDate: string | null; line: ReceiptLineView; r: ReceiptListItem }) {
  const life = shelfLifeOf(expDate, r.delivery?.deliveredOn, line.minShelfLifeDays);
  return life && (
    <div className={severityClass[life.severity]}>
      Lúc hàng về còn {life.left} ngày{life.severity === 'danger' && `, cần tối thiểu ${line.minShelfLifeDays} ngày`}
    </div>
  );
}

/** Từng món: đặt, thực nhận, chênh lệch, tiền; ngay dưới là các lô đã nhập của món đó. */
function LinesTable({ detail }: { detail: ReceiptDetail }) {
  const unitLabel = useUnitLabel();
  const { receipt: r, lots } = detail;
  const received = r.status === 'completed';
  if (r.lines.length === 0) {
    // Phiếu thành phẩm và phiếu nguyên liệu cũ chỉ có tên hàng và số lượng.
    return (
      <ul className="divide-y divide-line">
        {r.items.map((i, idx) => (
          <li key={idx} className="flex items-baseline justify-between gap-4 px-4 py-2.5">
            <span className="min-w-0 break-words text-ink">{i.name}</span>
            <span className="whitespace-nowrap tabular-nums text-ink">{num(i.qty)} {unitLabel(i.unit)}</span>
          </li>
        ))}
      </ul>
    );
  }
  return (
    <div className="overflow-x-auto">
      <table className="w-full border-collapse text-small">
        <thead>
          <tr className="bg-thead text-ink-muted">
            <th scope="col" className={`${TH} text-left`}>Nguyên liệu</th>
            <th scope="col" className={`${TH} text-right`}>Đặt</th>
            {received && (
              <>
                <th scope="col" className={`${TH} text-right`}>Thực nhận</th>
                <th scope="col" className={`${TH} text-right`}>Chênh lệch</th>
                <th scope="col" className={`${TH} text-right`}>Đơn giá</th>
                <th scope="col" className={`${TH} text-right`}>Thành tiền</th>
              </>
            )}
          </tr>
        </thead>
        <tbody>
          {r.lines.map((line) => {
            const unit = unitLabel(line.unit);
            const lineLots = lots.filter((l) => l.rawMaterialId === line.rawMaterialId);
            return (
              <tr key={line.id} className="border-t border-line">
                <td className="min-w-[160px] px-3 py-2.5 pl-4 align-top">
                  <div className="text-body font-medium text-ink">{line.rawMaterialName}</div>
                  {lineLots.map((l) => (
                    <div key={l.id} className="mt-1 text-small text-ink-muted">
                      <span className="num">{l.lotCode}</span>
                      {lineLots.length > 1 && <span className="tabular-nums"> · {num(l.qtyReceived)} {unit}</span>}
                      {(l.mfgDate || l.expDate) && (
                        <div className="flex flex-wrap gap-x-3 whitespace-nowrap tabular-nums text-ink-faint">
                          {l.mfgDate && <span>Sản xuất {date(l.mfgDate)}</span>}
                          {l.expDate && <span>Hạn dùng {date(l.expDate)}</span>}
                        </div>
                      )}
                      <LotLife expDate={l.expDate} line={line} r={r} />
                    </div>
                  ))}
                </td>
                <td className={`${TD} text-right text-ink`}>{num(line.qtyExpected)} {unit}</td>
                {received && (
                  <>
                    <td className={`${TD} text-right font-medium text-ink`}>
                      {line.qtyReceived === null ? '-' : `${num(line.qtyReceived)} ${unit}`}
                      {!!line.qtyDelivered && line.qtyDelivered !== line.qtyReceived && <div className="font-normal text-ink-faint">Giao {num(line.qtyDelivered)} {unit}</div>}
                    </td>
                    <td className={`${TD} text-right`}><Variance line={line} unit={unit} /></td>
                    <td className={`${TD} text-right text-ink`}>
                      {line.unitPrice === null ? '-' : money(line.unitPrice)}
                      {!!line.excessUnitPrice && <div className="text-ink-faint">Phần dư {money(line.excessUnitPrice)}</div>}
                    </td>
                    <td className={`${TD} text-right font-medium text-ink`}>{line.amount === null ? '-' : money(line.amount)}</td>
                  </>
                )}
              </tr>
            );
          })}
        </tbody>
      </table>
      {r.totalAmount !== null && (
        <div className="flex items-baseline justify-end gap-6 border-t border-line px-4 py-3">
          <span className="text-ink-muted">Tổng tiền nhập</span>
          <span className="text-h2 tabular-nums text-ink">{money(r.totalAmount)}</span>
        </div>
      )}
    </div>
  );
}

/** Ai lập, ai nhập, ai hủy: mới nhất trên cùng. */
function History({ events }: { events: ReceiptDetail['history'] }) {
  const shown = [...events].reverse();
  return (
    <Card title="Lịch sử">
      <ol>
        {shown.map((e, idx) => (
          <li key={`${e.type}-${idx}`} className="relative flex gap-3 pb-4 last:pb-0">
            {idx < shown.length - 1 && <span className="absolute bottom-0 left-[4px] top-4 w-px bg-line" aria-hidden />}
            <span className={`relative mt-1.5 h-2.5 w-2.5 shrink-0 rounded-full ${idx === 0 ? 'bg-primary' : 'bg-ink-faint/60'}`} aria-hidden />
            <div className="min-w-0">
              <div className="font-medium leading-5 text-ink">{EVENT_LABELS[e.type]}</div>
              {e.items && <div className="text-small text-ink-muted">{e.items}</div>}
              {e.note && (
                <div className="whitespace-pre-line break-words text-small text-ink-muted">
                  {REASON_EVENTS.has(e.type) ? `Lý do: ${e.note}` : e.note}
                </div>
              )}
              <div className="mt-0.5 text-small tabular-nums text-ink-faint">{[e.actorName, e.at && dateTimeFull(e.at)].filter(Boolean).join(' · ') || '-'}</div>
            </div>
          </li>
        ))}
      </ol>
    </Card>
  );
}

type Dialog = { kind: 'complete' | 'review' | 'cancel' | 'excess' | 'reject' | 'accept'; receipt: ReceiptListItem };

/** Chi tiết một phiếu nhập: mở từ danh sách Nhập kho và từ thông báo; các nút dùng chung hộp thoại với danh sách. */
export default function ReceiptDetailPage() {
  const id = Number(useParams().id);
  const { data, isLoading, error, refetch } = useReceiptDetail(id);
  const canCancel = useCanCancelReceipt();
  const canDecide = useCanDecideExcess();
  const canApprove = useAuth().can('approve');
  const unitLabel = useUnitLabel();
  /** Giữ phiếu lúc bấm nút: trang tự tải lại thì số đang gõ trong hộp thoại không bị xóa. */
  const [dialog, setDialog] = useState<Dialog | null>(null);

  if (isLoading) return <PageLoading />;
  if (error || !data) return <ErrorState error={error ?? new Error('Không tìm thấy phiếu nhập')} onRetry={refetch} />;
  const r = data.receipt;
  const raw = r.receiptType === 'raw';
  const opened = (kind: Dialog['kind']) => (dialog?.kind === kind ? dialog.receipt : null);
  const close = () => setDialog(null);
  // Còn việc chờ Chủ chọn thì thẻ này lên đầu trang, xong rồi thì nằm dưới bảng hàng.
  const needsDecision = canDecide && (excessLines(r).length > 0 || shortState(data).waiting);
  const advice = (
    <VarianceAdvice
      detail={data}
      onAccept={() => setDialog({ kind: 'accept', receipt: r })}
      onTake={() => setDialog({ kind: 'excess', receipt: r })}
      onReject={() => setDialog({ kind: 'reject', receipt: r })}
    />
  );

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/receipts" className="hover:underline">Nhập kho</Link> / <span className="num">{r.code}</span></>}
        title={<span className="tabular-nums">{r.code}</span>}
        subtitle={
          <>
            {receiptTypeLabels[r.receiptType]} · {receiptStatusMeta[r.status]?.label ?? receiptStatusMeta.completed.label}
            {r.delivery?.shortDelivered && <> · <span className="font-medium text-red-fg">Giao thiếu</span></>}
            {r.delivery?.overDelivered && <> · <span className="font-medium text-red-fg">{overLabel(r, unitLabel)}</span></>}
          </>
        }
        actions={
          <>
            {r.status === 'pending' && r.completionPending && (
              <span className="self-center">
                <Chip tone="amber">Chờ Chủ duyệt nhập kho</Chip>
              </span>
            )}
            {r.status === 'pending' && r.completionPending && canApprove && (
              <Button variant="primary" icon={<PackageCheck size={15} aria-hidden />} onClick={() => setDialog({ kind: 'review', receipt: r })}>
                Duyệt nhập kho
              </Button>
            )}
            {r.status === 'pending' && !r.completionPending && canCancel(r) && (
              <Button variant="danger" icon={<XCircle size={15} aria-hidden />} onClick={() => setDialog({ kind: 'cancel', receipt: r })}>Hủy phiếu</Button>
            )}
            {r.status === 'pending' && !r.completionPending && (
              <Button variant="primary" icon={<PackageCheck size={15} aria-hidden />} onClick={() => setDialog({ kind: 'complete', receipt: r })}>Nhập kho</Button>
            )}
          </>
        }
      />
      <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1fr)_320px]">
        <div className="min-w-0 space-y-4">
          {needsDecision && advice}
          <GeneralInfo detail={data} />
          {r.status === 'pending' && r.completionPending && <PendingCompletionCard receipt={r} />}
          <Card title="Hàng nhập" flush><LinesTable detail={data} /></Card>
          {!needsDecision && advice}
        </div>
        <History events={data.history} />
      </div>

      <RawReceiptCompleteModal receipt={raw ? opened('complete') : null} onClose={close} />
      <RawReceiptReviewModal receipt={opened('review')} onClose={close} />
      <FinishedReceiptCompleteModal receipt={raw ? null : opened('complete')} context={null} onClose={close} />
      <CancelReceiptModal receipt={opened('cancel')} onClose={close} />
      <ReceiptExcessModal receipt={opened('excess')} onClose={close} />
      <RejectExcessDialog receipt={opened('reject')} onClose={close} />
      <AcceptShortDialog receipt={opened('accept')} onClose={close} />
    </>
  );
}
