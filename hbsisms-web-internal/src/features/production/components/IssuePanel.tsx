import { useState } from 'react';
import { PackageMinus, Printer, TriangleAlert } from 'lucide-react';
import { useQueries, useQueryClient } from '@tanstack/react-query';
import { canWarehouseOps, isOwnerOrAdmin, useAuth } from '@/features/auth';
import { DiscardLotDialog, isLotExpired, RawMaterialLotsModal, receiptsApi, useUnitLabel, type LotsModalMaterial, type RawMaterialLot } from '@/features/receipts';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, daysUntil, money, num } from '@/shared/lib/format';
import { Button, Chip, ErrorState, Field, InfoTip, Input, PageLoading } from '@/shared/ui';
import { productionApi } from '../api';
import { useMaterialIssue } from '../hooks';
import { money2, plannedQtyParts, printIssueProductQty } from '../qtyDisplay';
import type { MaterialIssue, MaterialIssueLine, ProductionOrder } from '../types';
import {
  CancelBlockedHint,
  CancelBlockedShortageHint,
  CancelOrderButton,
  CancelOrderModal,
} from './CancelOrderModal';
import { ActionBar, HistoryCard, OverviewCard, Section, Stacked, StepLayout, orderHistory, type OverviewItem } from './OrderShell';

/** Dòng in phiếu xuất (pending = FEFO preview; completed = đã xuất). */
interface PrintRow {
  materialName: string;
  materialCode: string;
  lotCode: string;
  expDate: string | null;
  qty: number;
  unit: string;
}

interface Slice { lot: RawMaterialLot; take: number; amount: number; unitCost: number; costSource: 'WAC' | 'LOT' }
interface Plan {
  line: MaterialIssueLine;
  slices: Slice[];
  expired: RawMaterialLot[];
  short: number;
  total: number;
  wacUnitCost: number | null;
}

const round3 = (n: number) => Math.round(n * 1000) / 1000;
/** Khớp QTY_SCALE = 4 phía API (BOM / phiếu xuất) — tránh 0,2105 → 0,211 làm lệch tiền. */
const round4 = (n: number) => Math.round(n * 10000) / 10000;

/**
 * Chọn lô FEFO; định giá theo WAC liên hoàn NVL (fallback giá lô nếu chưa có WAC).
 * Thành tiền: scale 2 HALF_UP như BomExplosion / MaterialIssueService — khớp tạm tính bước 1.
 */
function allocate(line: MaterialIssueLine, lots: RawMaterialLot[], wacUnitCost: number | null): Plan {
  const usable = lots.filter((l) => l.qtyRemaining > 0 && !isLotExpired(l));
  const expired = lots.filter((l) => l.qtyRemaining > 0 && isLotExpired(l));
  const slices: Slice[] = [];
  let left = round4(line.qtyRequired);
  for (const lot of usable) {
    if (left <= 0) break;
    const take = round4(Math.min(left, lot.qtyRemaining));
    if (take <= 0) continue;
    const useWac = wacUnitCost != null && Number.isFinite(wacUnitCost);
    const unitCost = useWac ? wacUnitCost : (lot.unitPrice ?? 0);
    slices.push({
      lot,
      take,
      unitCost,
      costSource: useWac ? 'WAC' : 'LOT',
      amount: money2(take * unitCost),
    });
    left = round4(left - take);
  }
  return {
    line,
    slices,
    expired,
    short: Math.max(0, round4(left)),
    total: money2(slices.reduce((s, x) => s + x.amount, 0)),
    wacUnitCost,
  };
}

function MaterialBlock({
  plan,
  no,
  planEstCost,
}: {
  plan: Plan;
  no: number;
  /** Tạm tính NVL dòng này lúc lập/duyệt KH (null nếu không có snapshot). */
  planEstCost: number | null;
}) {
  const unit = useUnitLabel()(plan.line.unit);
  const pricedByWac = plan.wacUnitCost != null;
  const lineDelta =
    planEstCost != null ? money2(plan.total - planEstCost) : null;
  const showDelta = lineDelta != null && Math.abs(lineDelta) >= 0.01;
  return (
    <article className="rounded-md border border-line">
      <div className="flex flex-wrap items-center gap-2.5 rounded-t-md border-b border-line bg-rowalt/60 px-3 py-2">
        <span className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-primary text-micro font-semibold text-card">{no}</span>
        <span className="font-semibold">{plan.line.rawMaterialName}</span>
        <span className="font-mono text-small text-ink-faint">{plan.line.rawMaterialCode}</span>
        {plan.short > 0 ? <Chip tone="red">Thiếu {num(plan.short)} {unit}</Chip> : <Chip tone="green">Đã chọn đủ {num(plan.line.qtyRequired)} {unit}</Chip>}
        {pricedByWac ? <Chip tone="neutral">Giá vốn BQ {money(plan.wacUnitCost)}</Chip> : <Chip tone="amber">Chưa có giá BQ · dùng giá lô</Chip>}
        <span className="ml-auto text-small text-ink-muted">
          Thành tiền <b className="tabular-nums text-ink">{money(plan.total)}</b>
          {showDelta && (
            <span className="ml-1 tabular-nums text-amber-fg">
              ({lineDelta! > 0 ? '+' : '−'}{money(Math.abs(lineDelta!))} so với tạm)
            </span>
          )}
        </span>
      </div>
      <div className="overflow-x-auto">
        <table className="w-full min-w-[720px] border-collapse text-small">
          <thead>
            <tr className="text-left text-micro uppercase tracking-wide text-ink-muted">
              <th className="px-3 py-2 font-semibold">Mã lô (hạn gần trước)</th>
              <th className="px-3 py-2 font-semibold">Hạn sử dụng</th>
              <th className="px-3 py-2 text-right font-semibold">Giá nhập lô</th>
              <th className="px-3 py-2 text-right font-semibold">ĐG xuất</th>
              <th className="px-3 py-2 text-right font-semibold">Còn trong lô</th>
              <th className="px-3 py-2 text-right font-semibold">Lấy</th>
              <th className="px-3 py-2 text-right font-semibold">Thành tiền</th>
            </tr>
          </thead>
          <tbody>
            {plan.slices.map((s) => (
              <tr key={s.lot.id} className="border-t border-line">
                <td className="px-3 py-2 font-mono">{s.lot.lotCode}</td>
                <td className="px-3 py-2">
                  {s.lot.expDate ? <><div>{date(s.lot.expDate)}</div><div className="text-ink-faint">Còn {daysUntil(s.lot.expDate)} ngày</div></> : <><div>Không ghi</div><div className="text-ink-faint">Vật tư đóng gói</div></>}
                </td>
                <td className="px-3 py-2 text-right tabular-nums text-ink-muted">{money(s.lot.unitPrice)}</td>
                <td className="px-3 py-2 text-right tabular-nums">
                  <div>{money(s.unitCost)}</div>
                  <div className="text-micro text-ink-faint">{s.costSource === 'WAC' ? 'giá vốn BQ' : 'giá lô'}</div>
                </td>
                <td className="px-3 py-2 text-right tabular-nums text-ink-muted">{num(s.lot.qtyRemaining)} {unit}</td>
                <td className="px-3 py-2 text-right font-semibold tabular-nums">{num(s.take)} {unit}</td>
                <td className="px-3 py-2 text-right tabular-nums">{money(s.amount)}</td>
              </tr>
            ))}
            {plan.slices.length === 0 && <tr><td colSpan={7} className="px-3 py-4 text-center text-ink-muted">Không còn lô dùng được</td></tr>}
          </tbody>
        </table>
      </div>
    </article>
  );
}

/** Bước 02: xuất NVL — FEFO chọn lô + WAC liên hoàn định giá (fallback giá lô). */
export function IssuePanel({ order }: { order: ProductionOrder }) {
  const { user } = useAuth();
  const canConfirmExport = canWarehouseOps(user?.roleCode);
  const canCancel = isOwnerOrAdmin(user?.roleCode);
  const unitOf = useUnitLabel();
  const issue = useMaterialIssue(order.materialIssueId);
  const [note, setNote] = useState('');
  const [discarding, setDiscarding] = useState<{ lot: RawMaterialLot; plan: Plan } | null>(null);
  const [lotsOf, setLotsOf] = useState<LotsModalMaterial | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const lines = issue.data?.lines ?? [];
  const pending = issue.data?.status === 'pending';
  const lotQueries = useQueries({
    queries: pending
      ? lines.map((l) => ({
          queryKey: ['raw-material-lots', l.rawMaterialId],
          queryFn: ({ signal }: { signal: AbortSignal }) => receiptsApi.rawMaterialLots(l.rawMaterialId, false, signal),
        }))
      : [],
  });
  const wacQueries = useQueries({
    queries: pending
      ? lines.map((l) => ({
          queryKey: ['raw-material-avg-unit-cost', l.rawMaterialId],
          queryFn: ({ signal }: { signal: AbortSignal }) => receiptsApi.rawMaterialAvgUnitCost(l.rawMaterialId, signal),
        }))
      : [],
  });
  const queryClient = useQueryClient();
  const confirm = useAction(() => productionApi.confirmIssue(order.materialIssueId!, note.trim() || null), {
    success: (r) => `Đã xuất kho ${r.code} - lệnh chuyển Đang sản xuất`,
    onDone: (r) => {
      queryClient.setQueryData(['material-issue', order.materialIssueId], r);
      queryClient.setQueryData(['production-order', order.id], (prev: typeof order | undefined) =>
        prev ? { ...prev, status: 'in_progress' as const } : prev,
      );
      void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
      void queryClient.invalidateQueries({ queryKey: ['production-order', order.id], refetchType: 'all' });
      void queryClient.invalidateQueries({ queryKey: ['material-issue'], refetchType: 'all' });
    },
  });
  const cancel = useAction((reason: string) => productionApi.cancel(order.id, reason), {
    success: (r) => `Đã hủy lệnh ${r.code}`,
    onDone: (r) => {
      setCancelling(false);
      queryClient.setQueryData(['production-order', order.id], r);
      void queryClient.invalidateQueries({ queryKey: ['production-orders'], refetchType: 'all' });
      void queryClient.invalidateQueries({ queryKey: ['production-order', order.id], refetchType: 'all' });
      void queryClient.invalidateQueries({ queryKey: ['material-issue'], refetchType: 'all' });
    },
  });

  const qtyParts = plannedQtyParts(order);
  const aside = (
    <>
      <OverviewCard
        items={[
          ['Trạng thái', 'Đã duyệt'],
          ['Thành phẩm', order.productName],
          ['Số lượng', <Stacked main={qtyParts.primary} sub={qtyParts.secondary ?? undefined} />],
          ...(order.packLocked
            ? ([
                ['Cần xong', date(order.plannedDueDate)],
                ...(order.salesOrderCode
                  ? ([['Đơn đặt trước', order.salesOrderCode, <CancelBlockedHint order={order} />]] as OverviewItem[])
                  : []),
              ] as OverviewItem[])
            : []),
          ['Người duyệt', order.approverName ?? '—'],
          ['Phiếu xuất', <span className="font-mono">{order.materialIssueCode ?? '—'}</span>],
        ]}
      />
      <HistoryCard events={orderHistory(order, issue.data)} />
    </>
  );
  if (!order.materialIssueId) return <StepLayout aside={aside}><Section title="Phiếu xuất nguyên liệu"><p className="text-ink-muted">Lệnh chưa có phiếu xuất nguyên liệu.</p></Section></StepLayout>;
  if (issue.isLoading || lotQueries.some((q) => q.isLoading) || wacQueries.some((q) => q.isLoading)) return <PageLoading />;
  if (issue.error || !issue.data) return <ErrorState error={issue.error} onRetry={issue.refetch} />;

  const plans = pending
    ? lines.map((l, i) => {
        const wac = wacQueries[i]?.data;
        const avg = wac?.source === 'WAC' && wac.avgUnitCost != null ? Number(wac.avgUnitCost) : null;
        return allocate(l, lotQueries[i]?.data ?? [], avg);
      })
    : [];
  const expired = plans.flatMap((p) => p.expired.map((lot) => ({ lot, plan: p })));
  const total = plans.reduce((s, p) => s + p.total, 0);
  const anyShort = plans.some((p) => p.short > 0);
  /** So với tạm NVL bước 1 — không dùng estimatedMaterialCost (đã gồm VT đóng gói). */
  const estimateFromLines = (order.materials ?? []).reduce(
    (s, m) => s + (Number(m.lineEstimatedCost) || 0),
    0,
  );
  const estimate = money2(
    estimateFromLines > 0 ? estimateFromLines : Number(order.estimatedMaterialCost) || 0,
  );
  const estByRawId = new Map(
    (order.materials ?? []).map((m) => [
      Number(m.rawMaterialId),
      m.lineEstimatedCost != null ? Number(m.lineEstimatedCost) : null,
    ]),
  );
  const deltaDrivers = plans
    .map((p) => {
      const est = estByRawId.get(Number(p.line.rawMaterialId)) ?? null;
      if (est == null) return null;
      const d = money2(p.total - est);
      if (Math.abs(d) < 0.01) return null;
      return { name: p.line.rawMaterialName, delta: d, issue: p.total, est };
    })
    .filter((x): x is NonNullable<typeof x> => x != null);
  const costDelta = money2(total - estimate);

  const printRows: PrintRow[] = pending
    ? plans.flatMap((p) =>
        p.slices
          .filter((s) => s.take > 0)
          .map((s) => ({
            materialName: p.line.rawMaterialName,
            materialCode: p.line.rawMaterialCode,
            lotCode: s.lot.lotCode,
            expDate: s.lot.expDate,
            qty: s.take,
            unit: p.line.unit,
          })),
      )
    : lines
        .filter((l) => (l.qtyIssued ?? 0) > 0)
        .map((l) => ({
          materialName: l.rawMaterialName,
          materialCode: l.rawMaterialCode,
          lotCode: l.lotCode ?? '—',
          expDate: null,
          qty: l.qtyIssued ?? 0,
          unit: l.unit,
        }));
  const printExporter = pending
    ? (user ? `${user.fullName}${user.position ? ` · ${user.position}` : ''}` : '')
    : (issue.data.completerName ?? '');
  const printNote = pending ? note.trim() : (issue.data.note ?? '');

  return (
    <StepLayout aside={aside}>
      <Section
        flush={!pending}
        title={
          <span className="inline-flex flex-wrap items-center gap-2">
            Phiếu xuất nguyên liệu <span className="num text-primary">{issue.data.code}</span>
            <Chip tone={pending ? 'amber' : issue.data.status === 'completed' ? 'green' : 'neutral'}>{pending ? 'Chờ xuất' : issue.data.status === 'completed' ? 'Đã xuất' : 'Đã hủy'}</Chip>
          </span>
        }
        subtitle={
          pending ? (
            <span className="inline-flex items-center gap-1">
              Tự tạo lúc duyệt · lô hạn gần trước · giá vốn bình quân
              <InfoTip label="Chọn lô và đơn giá xuất">
                Lô hạn gần lấy trước (lô trả lại -TL ưu tiên). Đơn giá xuất = giá vốn bình quân tồn
                (giá trị tồn ÷ số lượng tồn), cập nhật mỗi lần nhập/xuất — không lấy giá từng lô.
                Chưa từng nhập thì tạm dùng giá lô.
              </InfoTip>
            </span>
          ) : (
            `Xuất bởi ${issue.data.completerName ?? '—'} · ${dateTimeFull(issue.data.completedAt)}`
          )
        }
      >
        {pending ? (
          <div className="space-y-3.5">
            {expired.map(({ lot, plan }) => (
              <div key={lot.id} role="alert" className="flex flex-wrap items-center gap-3 rounded-md border border-amber-fg/30 bg-amber-bg px-3 py-2.5">
                <TriangleAlert size={18} className="shrink-0 text-amber-fg" aria-hidden />
                <div className="min-w-[260px] flex-1 text-small text-ink">
                  <b>Đã bỏ qua 1 lô hết hạn:</b> <span className="font-mono">{lot.lotCode}</span> · {plan.line.rawMaterialName} · còn {num(lot.qtyRemaining)} {unitOf(plan.line.unit)} · hết hạn {date(lot.expDate)}
                  <div className="text-ink-muted">Máy không xuất lô này. Nếu nguyên liệu đã vứt thì bấm Bỏ lô để trừ khỏi tồn.</div>
                </div>
                <Button variant="danger" className="!h-8 !px-3 text-small" onClick={() => setDiscarding({ lot, plan })}>Bỏ lô</Button>
                <Button
                  className="!h-8 !px-3 text-small"
                  onClick={() => {
                    const lots = lotQueries[plans.indexOf(plan)]?.data ?? [];
                    setLotsOf({ id: plan.line.rawMaterialId, name: plan.line.rawMaterialName, unit: plan.line.unit, qtyOnHand: round3(lots.reduce((s, x) => s + x.qtyRemaining, 0)) });
                  }}
                >
                  Xem các lô
                </Button>
              </div>
            ))}
            {plans.map((p, i) => (
              <MaterialBlock
                key={p.line.id}
                plan={p}
                no={i + 1}
                planEstCost={estByRawId.get(Number(p.line.rawMaterialId)) ?? null}
              />
            ))}
            <div className="grid gap-3 sm:grid-cols-2">
              <Field label="Người xuất kho"><Input value={user ? `${user.fullName}${user.position ? ` · ${user.position}` : ''}` : ''} disabled /></Field>
              <Field label="Ghi chú xuất kho"><Input value={note} onChange={(e) => setNote(e.target.value)} placeholder="Ví dụ: mực lô cũ lấy trước" /></Field>
            </div>
          </div>
        ) : (
          (() => {
            const weightIds = new Set((order.materials ?? []).map((m) => Number(m.rawMaterialId)));
            const weightLines = lines.filter((l) => weightIds.has(Number(l.rawMaterialId)));
            const packLines = lines.filter((l) => !weightIds.has(Number(l.rawMaterialId)));
            return (
              <div className="space-y-1">
                <IssuedTable lines={weightLines.length ? weightLines : lines} />
                {packLines.length > 0 && (
                  <>
                    <div className="border-t border-line px-4 py-2.5 text-small font-semibold text-ink">
                      VT đóng gói (trừ lúc báo làm xong)
                    </div>
                    <IssuedTable lines={packLines} />
                  </>
                )}
              </div>
            );
          })()
        )}
      </Section>

      {pending ? (
        <ActionBar
          stacked
          actions={
            <>
              {canCancel && <CancelOrderButton order={order} onClick={() => setCancelling(true)} />}
              <Button icon={<Printer size={15} />} disabled={printRows.length === 0} onClick={() => window.print()}>
                In phiếu xuất
              </Button>
              {canConfirmExport && (
                <Button variant="primary" icon={<PackageMinus size={15} />} disabled={anyShort} loading={confirm.isPending} onClick={() => confirm.mutate()}>Xác nhận xuất kho</Button>
              )}
            </>
          }
        >
          <span className="inline-flex flex-col items-start gap-0.5">
            <span className="inline-flex flex-wrap items-center gap-1">
              Tiền nguyên liệu: <b className="text-body tabular-nums text-ink">{money(total)}</b>{' '}
              {estimate > 0 && (Math.abs(costDelta) < 0.01
                ? <span className="text-green-fg">(khớp kế hoạch)</span>
                : (
                  <>
                    <span className="text-amber-fg">
                      ({costDelta > 0 ? '+' : '−'}{money(Math.abs(costDelta))} so với tạm tính)
                    </span>
                    <InfoTip label="Chênh so với tạm tính">
                      <p>
                        Không phải đổi giá bán. Đơn giá vốn bình quân lúc xuất khác lúc lập kế hoạch
                        (thường do nhập thêm NVL sau khi duyệt).
                      </p>
                      {deltaDrivers.length > 0 && (
                        <p className="mt-1">
                          {deltaDrivers
                            .map((d) => `${d.name} ${d.delta > 0 ? '+' : '−'}${money(Math.abs(d.delta))}`)
                            .join(' · ')}
                        </p>
                      )}
                    </InfoTip>
                  </>
                ))}
            </span>
            {estimate > 0 && Math.abs(costDelta) >= 0.01 && (
              <span className="text-small text-ink-muted">
                SL giữ nguyên — đơn giá vốn lúc xuất khác lúc lập kế hoạch.
              </span>
            )}
          </span>
          {anyShort && <CancelBlockedShortageHint order={order} />}
          <span>
            {canConfirmExport
              ? 'Xuất xong: trừ NVL theo kg, lệnh → "Đang sản xuất". Túi/xốp/màng trừ lúc báo làm xong — nếu thiếu sẽ có nút tạo phiếu nhập.'
              : 'Chỉ Kho / Chủ / Admin được xác nhận xuất kho — bạn có thể xem và in phiếu.'}
          </span>
        </ActionBar>
      ) : (
        <ActionBar
          actions={
            <Button icon={<Printer size={15} />} disabled={printRows.length === 0} onClick={() => window.print()}>
              In phiếu xuất
            </Button>
          }
        >
          <span>In lại phiếu đã xuất (NVL theo lô hạn gần trước).</span>
        </ActionBar>
      )}

      <MaterialIssuePrintSlip
        order={order}
        issue={issue.data}
        rows={printRows}
        exporterName={printExporter}
        note={printNote}
        pending={pending}
      />

      <DiscardLotDialog
        lot={discarding?.lot ?? null}
        materialName={discarding?.plan.line.rawMaterialName ?? ''}
        unit={discarding ? unitOf(discarding.plan.line.unit) : ''}
        qtyOnHand={
          discarding
            ? round3(
                (lotQueries[lines.findIndex((l) => l.rawMaterialId === discarding.plan.line.rawMaterialId)]?.data ?? [])
                  .reduce((s, x) => s + x.qtyRemaining, 0),
              )
            : undefined
        }
        onClose={() => setDiscarding(null)}
      />
      <RawMaterialLotsModal material={lotsOf} onClose={() => setLotsOf(null)} />
      <CancelOrderModal
        order={order}
        open={cancelling}
        message={`Lệnh đã duyệt nhưng chưa xuất NVL — kho chưa bị trừ. Phiếu xuất ${issue.data.code} cũng bị hủy.`}
        loading={cancel.isPending}
        onConfirm={(reason) => cancel.mutate(reason)}
        onClose={() => setCancelling(false)}
      />
    </StepLayout>
  );
}

/** Khối in: ưu tiên lấy hàng (lô · HSD · SL · thực lấy); tiền vốn gọn ở cuối. */
function MaterialIssuePrintSlip({
  order,
  issue,
  rows,
  exporterName,
  note,
  pending,
}: {
  order: ProductionOrder;
  issue: MaterialIssue;
  rows: PrintRow[];
  exporterName: string;
  note: string;
  pending: boolean;
}) {
  const unitOf = useUnitLabel();
  return (
    <div className="print-receipt print-only mx-auto max-w-[720px] px-2 text-ink">
      <header className="border-b border-line pb-3 text-center">
        <div className="text-h2 tracking-tight">Hải sản Hòa Bình</div>
        <div className="mt-0.5 text-small font-semibold uppercase tracking-wide text-ink-muted">
          Phiếu xuất nguyên liệu
        </div>
        <div className="num mt-1.5 text-body font-semibold">{issue.code}</div>
      </header>

      <dl className="mt-3 grid grid-cols-2 gap-x-8 gap-y-1.5 text-small">
        <div className="flex flex-wrap items-baseline gap-x-2 border-b border-line/50 py-1">
          <dt className="shrink-0 text-ink-muted">Lệnh SX</dt>
          <dd className="num font-medium">{order.code}</dd>
        </div>
        <div className="flex flex-wrap items-baseline gap-x-2 border-b border-line/50 py-1">
          <dt className="shrink-0 text-ink-muted">Người duyệt</dt>
          <dd className="font-medium">{order.approverName ?? '—'}</dd>
        </div>
        <div className="col-span-2 flex flex-wrap items-baseline gap-x-2 border-b border-line/50 py-1">
          <dt className="shrink-0 text-ink-muted">Thành phẩm</dt>
          <dd>
            {order.productName} · {printIssueProductQty(order)}
          </dd>
        </div>
        <div className="col-span-2 flex flex-wrap items-baseline gap-x-2 border-b border-line/50 py-1">
          <dt className="shrink-0 text-ink-muted">{pending ? 'In lúc' : 'Xuất lúc'}</dt>
          <dd>
            {pending
              ? dateTimeFull(new Date().toISOString())
              : `${issue.completerName || exporterName || '—'} · ${dateTimeFull(issue.completedAt)}`}
          </dd>
        </div>
        {note ? (
          <div className="col-span-2 flex flex-wrap items-baseline gap-x-2 border-b border-line/50 py-1">
            <dt className="shrink-0 text-ink-muted">Ghi chú</dt>
            <dd>{note}</dd>
          </div>
        ) : null}
      </dl>

      {rows.length === 0 ? (
        <p className="mt-4 text-center text-ink-muted">Chưa có dòng nguyên liệu để in.</p>
      ) : (
        <table className="mt-4 w-full border-y border-line text-left text-small">
          <thead>
            <tr className="border-b border-line text-ink-muted">
              <th className="w-8 py-1.5 pr-2 font-medium">#</th>
              <th className="py-1.5 pr-2 font-medium">Nguyên liệu</th>
              <th className="py-1.5 pr-2 font-medium">Lô · HSD</th>
              <th className="py-1.5 text-right font-medium">SL</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((r, i) => (
              <tr key={`${r.materialCode}-${r.lotCode}-${i}`} className="border-t border-line/60 align-top">
                <td className="py-2 pr-2 text-ink-muted">{i + 1}</td>
                <td className="py-2 pr-2">
                  <div className="font-medium">{r.materialName}</div>
                  <div className="num text-ink-faint">{r.materialCode}</div>
                </td>
                <td className="py-2 pr-2">
                  <div className="num">{r.lotCode || '—'}</div>
                  <div className="text-ink-muted">{date(r.expDate) || (pending ? '—' : 'Theo phiếu')}</div>
                </td>
                <td className="py-2 text-right num whitespace-nowrap font-medium">
                  {num(r.qty)} {unitOf(r.unit)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      <p className="mt-2 text-micro text-ink-faint">
        Lấy đúng SL trên phiếu · lô hạn gần trước. Xác nhận trên phần mềm sẽ trừ đúng số này.
      </p>

      <div className="mt-10 grid grid-cols-2 gap-10 text-center text-small">
        <div>
          <div className="font-medium">Người xuất kho</div>
          <div className="mx-auto mt-14 w-[75%] border-b border-line" aria-hidden />
          <div className="mt-1 text-ink-muted">{exporterName || 'Ký · ghi họ tên'}</div>
        </div>
        <div>
          <div className="font-medium">Người nhận (xưởng)</div>
          <div className="mx-auto mt-14 w-[75%] border-b border-line" aria-hidden />
          <div className="mt-1 text-ink-muted">Ký · ghi họ tên</div>
        </div>
      </div>
    </div>
  );
}

/** Phiếu xuất đã xong: mỗi dòng là một lô thật đã lấy. */
export function IssuedTable({ lines }: { lines: MaterialIssueLine[] }) {
  const unitLabel = useUnitLabel();
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[560px] border-collapse text-body">
        <thead>
          <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
            <th className="px-4 py-2.5 font-semibold">Nguyên liệu</th>
            <th className="px-3 py-2.5 font-semibold">Lô</th>
            <th className="px-3 py-2.5 text-right font-semibold">Cần</th>
            <th className="px-4 py-2.5 text-right font-semibold">Đã xuất</th>
          </tr>
        </thead>
        <tbody>
          {lines.map((l) => (
            <tr key={l.id} className="border-t border-line">
              <td className="px-4 py-2.5"><div className="font-medium">{l.rawMaterialName}</div><div className="num text-small text-ink-faint">{l.rawMaterialCode}</div></td>
              <td className="num px-3 py-2.5">{l.lotCode ?? '—'}</td>
              <td className="px-3 py-2.5 text-right tabular-nums text-ink-muted">{num(l.qtyRequired)} {unitLabel(l.unit)}</td>
              <td className="px-4 py-2.5 text-right font-medium tabular-nums">{num(l.qtyIssued)} {unitLabel(l.unit)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
