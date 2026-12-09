import { useState, type ReactNode } from 'react';
import { CheckCircle2, ChevronDown, ChevronUp } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { receiptsApi, useUnitLabel } from '@/features/receipts';
import { date, money, num } from '@/shared/lib/format';
import { InfoTip, LinkButton } from '@/shared/ui';
import { useMaterialIssue } from '../hooks';
import {
  actualPhysicalQty,
  costUnitLabel,
  displayCostFromPerKg,
  isMixedPack,
  money2,
  packLabelOf,
  plannedPhysicalQty,
  trayKgOf,
} from '../qtyDisplay';
import type { ProductionOrder } from '../types';
import { ActionBar, HistoryCard, Section, StepLayout, orderHistory } from './OrderShell';
import { actualTotalCost, estimatedUnitCost, leftoverTotal, reportedEvent } from './ReceiptPanel';

const signed = (v: number, fmt: (n: number) => string) => (v === 0 ? '0' : `${v > 0 ? '+' : '−'}${fmt(Math.abs(v))}`);

function Kpi({ label, value, unit, sub, bar, accent }: { label: ReactNode; value: string; unit?: string; sub: ReactNode; bar?: number; accent?: boolean }) {
  return (
    <div className="rounded-lg border border-line bg-card p-4 shadow-card">
      <div className="flex items-center gap-1 text-small text-ink-muted">{label}</div>
      <div className={`mt-1 text-display tabular-nums ${accent ? 'text-primary' : 'text-ink'}`}>
        {value}
        {unit && <span className="text-body font-medium text-ink-faint">{unit}</span>}
      </div>
      {bar !== undefined && (
        <div className="mt-2 h-1.5 overflow-hidden rounded-full bg-rowalt">
          <div className="h-full rounded-full bg-green-fg" style={{ width: `${Math.min(100, bar)}%` }} />
        </div>
      )}
      <div className="mt-1 text-small text-ink-muted">{sub}</div>
    </div>
  );
}

/** Dòng nhãn – giá trị; `sub` là dòng phụ nhỏ dưới giá trị. */
function Row({ k, v, sub }: { k: string; v: ReactNode; sub?: ReactNode }) {
  return (
    <div className="flex items-start justify-between gap-4">
      <dt className="shrink-0 text-ink-muted">{k}</dt>
      <dd className="min-w-0 text-right">
        <div className="font-semibold text-ink">{v}</div>
        {sub && <div className="text-small text-ink-muted">{sub}</div>}
      </dd>
    </div>
  );
}

/** Một dòng cộng tiền trong ô Tổng chi phí. */
function CostLine({ k, v, note }: { k: string; v: string; note?: string }) {
  return (
    <div>
      <div className="flex justify-between gap-3">
        <span>{k}</span>
        <span className="tabular-nums text-ink">{v}</span>
      </div>
      {note && <div className="text-green-fg">{note}</div>}
    </div>
  );
}

/** Bước 05: lệnh tự Hoàn thành khi nhập kho xong — tổng kết kế hoạch / thực tế và giá vốn. */
export function SummaryPanel({ order }: { order: ProductionOrder }) {
  const { user } = useAuth();
  const canManageSellPrice = isOwnerOrAdmin(user?.roleCode);
  const [historyOpen, setHistoryOpen] = useState(false);
  const issue = useMaterialIssue(order.materialIssueId);
  const receipt = useQuery({
    queryKey: ['receipt', order.finishedReceiptId],
    queryFn: ({ signal }) => receiptsApi.get(order.finishedReceiptId!, signal),
    enabled: !!order.finishedReceiptId,
  });

  const planQty = plannedPhysicalQty(order);
  const received =
    order.receivedQty
    ?? actualPhysicalQty(order, order.actualQty)
    ?? 0;
  const defectDisp = actualPhysicalQty(order, order.defectQty) ?? 0;
  const packHint = order.packLocked ? ` · ${packLabelOf(order)}` : '';
  const mixed = isMixedPack(order);
  const costSuffix = costUnitLabel(order);
  const est = estimatedUnitCost(order);
  const total = actualTotalCost(order);
  const putAway = order.finishedPutAway ?? null;
  const costPerKg =
    order.unitCost
    ?? (total !== null && order.actualQty != null && order.actualQty > 0
      ? money2(total / order.actualQty)
      : null);
  const unit = displayCostFromPerKg(order, costPerKg);
  const closedPerKg = order.unitCostFinal ?? null;
  const closedDisplay = displayCostFromPerKg(order, closedPerKg);
  const hasClosedCost =
    order.unitCostFinal != null || order.materialCostFinal != null || order.overheadAllocated != null;
  const unitDiff = unit !== null && est !== null ? money2(unit - est) : null;
  const leftover = leftoverTotal(order);
  const pct = planQty > 0 ? Math.round((received / planQty) * 100) : 0;
  const tone = (v: number, upIsBad = true) => (v === 0 ? 'text-ink-muted' : (v > 0) === upIsBad ? 'text-amber-fg' : 'text-green-fg');
  const lotCode = putAway?.lotCode ?? (receipt.data?.items[0]?.name.split(' · ').slice(1).join(' · ') || null);
  const unitLabel = useUnitLabel();
  const locationMain = putAway?.locationCode ? [putAway.locationCode, putAway.locationZone].filter(Boolean).join(' · ') : '—';
  const leftoverNames = (order.leftovers ?? []).map((l) => l.rawMaterialName.toLowerCase()).join(', ');
  const materialDiff = (order.actualMaterialCost ?? 0) - (order.estimatedMaterialCost ?? 0);

  const rows: { k: string; plan: string; real: string; diff: string; cls: string; note?: string }[] = [
    {
      k: `Số khay${packHint}`,
      plan: num(planQty),
      real: num(received),
      diff: signed(received - planQty, num),
      cls: tone(received - planQty, false),
      note: defectDisp ? `Hỏng ${num(defectDisp)} khay` : undefined,
    },
    {
      k: 'Tiền nguyên liệu',
      plan: money(order.estimatedMaterialCost),
      real: money(order.actualMaterialCost),
      diff: signed(materialDiff, money),
      cls: tone(materialDiff),
      note: leftover ? `Trả lại kho: ${leftoverNames || 'nguyên liệu dư'}` : undefined,
    },
    {
      k: mixed ? 'Giá vốn / kg' : 'Giá vốn / khay',
      plan: money(est),
      real: money(unit),
      diff: unitDiff === null ? '—' : signed(unitDiff, money),
      cls: tone(unitDiff ?? 0),
      note: mixed ? 'Theo kg quy đổi' : undefined,
    },
  ];

  const history = orderHistory(order, issue.data, [
    ...(order.completedAt
      ? [{
          what: 'Nhập kho · lệnh hoàn thành',
          details: [
            `Phiếu ${order.finishedReceiptCode ?? ''} · ${num(received)} khay${putAway?.locationCode ? ` vào ${putAway.locationCode}` : ''}`,
            'Lệnh tự chuyển "Hoàn thành"',
          ],
          who: 'Hệ thống',
          at: order.completedAt,
        }]
      : []),
    reportedEvent(order, unitLabel),
  ]);

  const aside = (
    <div className="space-y-3">
      {historyOpen ? (
        <div className="space-y-2">
          <button
            type="button"
            className="inline-flex items-center gap-1 text-small font-medium text-ink-muted hover:text-primary"
            aria-expanded
            onClick={() => setHistoryOpen(false)}
          >
            <ChevronUp size={14} aria-hidden />
            Thu gọn lịch sử
          </button>
          <HistoryCard events={history} />
        </div>
      ) : (
        <button
          type="button"
          className="flex w-full items-center justify-between rounded-lg border border-line bg-card px-4 py-3 text-left shadow-card"
          aria-expanded={false}
          onClick={() => setHistoryOpen(true)}
        >
          <span className="text-small font-semibold uppercase tracking-wide text-ink-muted">Lịch sử hoạt động</span>
          <ChevronDown size={16} className="text-ink-faint" aria-hidden />
        </button>
      )}
      {canManageSellPrice && order.productId != null && (
        <div className="rounded-lg border border-line bg-card px-4 py-3 shadow-card">
          <Link to={`/products/${order.productId}`} className="text-small font-medium text-primary hover:underline">
            Gợi ý / áp giá bán trên sản phẩm →
          </Link>
        </div>
      )}
    </div>
  );

  return (
    <StepLayout aside={aside}>
      <div className="grid gap-3 sm:grid-cols-3">
        <Kpi
          label="Sản lượng đạt"
          value={num(received)}
          unit={` / ${num(planQty)} khay${packHint}`}
          bar={pct}
          sub={
            <>
              <div>{pct}% kế hoạch</div>
              {defectDisp > 0 && (
                <div>Hỏng {num(defectDisp)} khay{order.defectReason ? ` · ${order.defectReason.toLowerCase()}` : ''}</div>
              )}
            </>
          }
        />
        <Kpi
          accent={!hasClosedCost}
          label={
            <>
              Giá vốn tạm
              <InfoTip label="Ghi chú giá vốn tạm">
                {mixed
                  ? 'Vốn / kg quy đổi sau nhập kho (NVL + VT). Khóa sổ tháng mới ra giá vốn chốt (đã gồm chi phí chung).'
                  : 'Vốn / khay ngay sau nhập kho (NVL + VT). Khóa sổ tháng mới ra giá vốn chốt (đã gồm chi phí chung).'}
              </InfoTip>
            </>
          }
          value={money(unit)}
          unit={costSuffix}
          sub={hasClosedCost ? `Chốt: ${money(closedDisplay)}${costSuffix}` : 'Chưa khóa sổ — chưa có giá chốt'}
        />
        <Kpi
          accent={hasClosedCost}
          label={
            <>
              {hasClosedCost ? 'Giá vốn chốt' : 'Tổng chi phí NVL'}
              {hasClosedCost && (
                <InfoTip label="Giá vốn chốt">
                  (Tiền NVL chốt + chi phí chung) ÷ kg quy đổi — sau khóa sổ tháng. Không đổi giá bán.
                </InfoTip>
              )}
            </>
          }
          value={hasClosedCost ? money(closedDisplay) : money(total)}
          unit={hasClosedCost ? costSuffix : undefined}
          sub={
            hasClosedCost ? (
              <div className="mt-1 space-y-1">
                <CostLine k="Tiền NVL chốt" v={money(order.materialCostFinal)} />
                <CostLine k="Chi phí chung" v={money(order.overheadAllocated)} />
              </div>
            ) : (
              <div className="mt-1 space-y-1">
                <CostLine
                  k="Nguyên liệu"
                  v={money(order.actualMaterialCost)}
                  note={leftover ? `đã trừ ${money(leftover)} dư trả lại` : undefined}
                />
              </div>
            )
          }
        />
      </div>

      {hasClosedCost && (
        <Section flush title="Vốn chốt sau khóa sổ">
          <dl className="grid gap-3 p-4 sm:grid-cols-2 lg:grid-cols-4">
            <Row k="Tiền NVL chốt" v={money(order.materialCostFinal)} />
            <Row k="Chi phí chung" v={money(order.overheadAllocated)} sub="Điện, nhân công… chia theo kg" />
            <Row k="Kg quy đổi" v={num(order.actualQty)} sub={`${num(received)} khay vật lý`} />
            <Row
              k={mixed ? 'Đơn giá vốn chốt / kg' : 'Đơn giá vốn chốt / khay'}
              v={money(closedDisplay)}
              sub={
                mixed
                  ? '(NVL chốt + chi phí chung) ÷ kg quy đổi'
                  : `(NVL chốt + chi phí chung) ÷ kg × ${trayKgOf(order)} kg/khay`
              }
            />
          </dl>
        </Section>
      )}

      <Section flush title="Kế hoạch so với thực tế">
        <div className="overflow-x-auto">
          <table className="w-full min-w-[560px] border-collapse text-body">
            <thead>
              <tr className="bg-thead text-left text-micro uppercase tracking-wide text-ink-muted">
                <th className="px-4 py-2.5 font-semibold">Mục</th>
                <th className="px-3 py-2.5 text-right font-semibold">Kế hoạch</th>
                <th className="px-3 py-2.5 text-right font-semibold">Thực tế</th>
                <th className="px-4 py-2.5 text-right font-semibold">Chênh lệch</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.k} className="border-t border-line">
                  <td className="px-4 py-3">{r.k}</td>
                  <td className="px-3 py-3 text-right tabular-nums">{r.plan}</td>
                  <td className="px-3 py-3 text-right font-semibold tabular-nums">{r.real}</td>
                  <td className="px-4 py-3 text-right">
                    <div className={`tabular-nums ${r.cls}`}>{r.diff}</div>
                    {r.note && <div className="text-small text-ink-muted">{r.note}</div>}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Section>

      <Section title="Hàng đã nhập kho">
        <dl className="space-y-3 px-4 pb-2 pt-1">
          <Row k="Mã lô" v={<span className="font-mono">{lotCode ?? '—'}</span>} />
          <Row
            k="Số khay"
            v={`${num(received)} khay`}
            sub={order.actualQty != null && order.actualQty !== received ? `Báo đạt ${num(order.actualQty)}, đếm lại khi nhập kho` : undefined}
          />
          <Row
            k="Vốn / khay (lô)"
            v={money(putAway?.unitCostFinal ?? putAway?.unitCost ?? (mixed ? null : unit))}
            sub={
              putAway?.unitCostFinal != null
                ? `Chốt ${money(putAway.unitCostFinal)}${putAway.unitCost != null ? ` · tạm ${money(putAway.unitCost)}` : ''}`
                : putAway?.unitCost != null
                  ? 'Tạm lúc nhập — chưa khóa sổ'
                  : undefined
            }
          />
          <Row k="Vị trí" v={locationMain} sub={putAway?.warehouseName ?? undefined} />
          <Row k="Hạn sử dụng" v={putAway?.expDate ? date(putAway.expDate) : '—'} />
          <Row
            k="Phiếu nhập"
            v={
              order.finishedReceiptCode
                ? <Link to="/receipts" className="font-mono font-normal text-primary hover:underline">{order.finishedReceiptCode}</Link>
                : '—'
            }
          />
        </dl>
        {!!order.leftovers?.length && (
          <div className="border-t border-line px-4 py-3">
            <div className="mb-2 text-small font-medium text-ink-muted">Nguyên liệu dư trả lại kho</div>
            <ul className="space-y-2">
              {order.leftovers.map((l) => (
                <li key={`${l.rawMaterialId}-${l.lotCode}`} className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="font-medium text-ink">{l.rawMaterialName}</div>
                    <div className="font-mono text-small text-ink-faint">Lô {l.lotCode}</div>
                  </div>
                  <div className="shrink-0 text-right">
                    <div className="font-semibold tabular-nums text-ink">{num(l.qty)} {unitLabel(l.unit)}</div>
                    <div className="text-small tabular-nums text-green-fg">−{money(l.amount)}</div>
                  </div>
                </li>
              ))}
            </ul>
          </div>
        )}
      </Section>

      <ActionBar
        actions={
          <LinkButton to="/production-orders" variant="primary" className="!border-green-fg !bg-green-fg" icon={<CheckCircle2 size={15} />}>
            Về danh sách lệnh
          </LinkButton>
        }
      >
        <span className="text-body">
          Lệnh <b className="text-ink">tự chuyển &quot;Hoàn thành&quot;</b> khi nhập kho {order.finishedReceiptCode ?? ''} xong — chỉ xem, không sửa.
        </span>
      </ActionBar>
    </StepLayout>
  );
}
