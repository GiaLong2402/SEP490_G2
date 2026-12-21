import { useState, type ReactNode } from 'react';
import { CheckCircle2, ChevronDown, ChevronUp } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { receiptsApi, useUnitLabel } from '@/features/receipts';
import { date, money, num } from '@/shared/lib/format';
import { Chip, InfoTip, LinkButton } from '@/shared/ui';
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
import { DefectProofGallery } from './DefectProofGallery';
import { ActionBar, HistoryCard, Section, StepLayout, orderHistory } from './OrderShell';
import {
  actualTotalCost,
  estimatedCostPerKg,
  estimatedUnitCost,
  leftoverTotal,
  reportedEvent,
} from './ReceiptPanel';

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
  const putAway = order.finishedPutAway ?? null;
  /** Số khay báo đạt lúc báo làm xong (quy từ kg). Kho có thể đếm lại và nhập ít/nhiều hơn. */
  const reported = actualPhysicalQty(order, order.actualQty);
  const received =
    (putAway?.receivedQty != null ? Number(putAway.receivedQty) : null)
    ?? order.receivedQty
    ?? reported
    ?? 0;
  const defectDisp = actualPhysicalQty(order, order.defectQty) ?? 0;
  const packHint = order.packLocked ? ` · ${packLabelOf(order)}` : '';
  const mixed = isMixedPack(order);
  const costSuffix = costUnitLabel(order);
  const est = estimatedUnitCost(order);
  const estPerKg = estimatedCostPerKg(order);
  const total = actualTotalCost(order);
  const costPerKg =
    order.unitCost
    ?? (total !== null && order.actualQty != null && order.actualQty > 0
      ? money2(total / order.actualQty)
      : null);
  const unit = displayCostFromPerKg(order, costPerKg);
  /** Mix: vốn/khay = vốn/kg × cân nặng khay. */
  const unitOneKg = costPerKg != null ? money2(costPerKg) : null;
  const unitHalfKg = costPerKg != null ? money2(costPerKg * 0.5) : null;
  const estOneKg = estPerKg != null ? money2(estPerKg) : null;
  const estHalfKg = estPerKg != null ? money2(estPerKg * 0.5) : null;
  const closedPerKg = order.unitCostFinal ?? null;
  const closedDisplay = displayCostFromPerKg(order, closedPerKg);
  const closedOneKg = closedPerKg != null ? money2(closedPerKg) : null;
  const closedHalfKg = closedPerKg != null ? money2(closedPerKg * 0.5) : null;
  const hasClosedCost =
    order.unitCostFinal != null || order.materialCostFinal != null || order.overheadAllocated != null;
  const unitDiff = unit !== null && est !== null ? money2(unit - est) : null;
  const unitOneDiff =
    unitOneKg != null && estOneKg != null ? money2(unitOneKg - estOneKg) : null;
  const unitHalfDiff =
    unitHalfKg != null && estHalfKg != null ? money2(unitHalfKg - estHalfKg) : null;
  const leftover = leftoverTotal(order);
  const pct = planQty > 0 ? Math.round((received / planQty) * 100) : 0;
  const tone = (v: number, upIsBad = true) => (v === 0 ? 'text-ink-muted' : (v > 0) === upIsBad ? 'text-amber-fg' : 'text-green-fg');
  const lotCode = putAway?.lotCode ?? (receipt.data?.items[0]?.name.split(' · ').slice(1).join(' · ') || null);
  const unitLabel = useUnitLabel();
  const locationMain = putAway?.locationCode ? [putAway.locationCode, putAway.locationZone].filter(Boolean).join(' · ') : '—';
  const leftoverNames = (order.leftovers ?? []).map((l) => l.rawMaterialName.toLowerCase()).join(', ');
  const materialDiff = (order.actualMaterialCost ?? 0) - (order.estimatedMaterialCost ?? 0);
  /** Tạm NVL (BOM kg) lúc lập lệnh — không gồm VT đóng gói. */
  const planNvl = money2(
    (order.materials ?? []).reduce((s, m) => s + (Number(m.lineEstimatedCost) || 0), 0),
  );
  const planTotal = Number(order.estimatedMaterialCost) || 0;
  const planPack = money2(Math.max(0, planTotal - planNvl));
  const showMoneyWhy = Math.abs(materialDiff) >= 0.01;
  /** Không lệch gì so với kế hoạch → gắn nhãn "Khớp kế hoạch" lên bảng. */
  const matchesPlan =
    received - planQty === 0 &&
    !showMoneyWhy &&
    [unitDiff, unitOneDiff, unitHalfDiff].every((d) => d === null || d === 0);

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
      k: 'Tiền nguyên liệu + vật tư đóng gói',
      plan: money(order.estimatedMaterialCost),
      real: money(order.actualMaterialCost),
      diff: signed(materialDiff, money),
      cls: tone(materialDiff),
      note: undefined,
    },
    ...(mixed
      ? [
          {
            k: 'Giá vốn / khay 1 kg',
            plan: money(estOneKg),
            real: money(unitOneKg),
            diff: unitOneDiff === null ? '—' : signed(unitOneDiff, money),
            cls: tone(unitOneDiff ?? 0),
            note: 'Vốn/kg × 1',
          },
          {
            k: 'Giá vốn / khay 0,5 kg',
            plan: money(estHalfKg),
            real: money(unitHalfKg),
            diff: unitHalfDiff === null ? '—' : signed(unitHalfDiff, money),
            cls: tone(unitHalfDiff ?? 0),
            note: 'Vốn/kg × 0,5',
          },
        ]
      : [
          {
            k: 'Giá vốn / khay',
            plan: money(est),
            real: money(unit),
            diff: unitDiff === null ? '—' : signed(unitDiff, money),
            cls: tone(unitDiff ?? 0),
            note: undefined as string | undefined,
          },
        ]),
  ];

  const allDefect = (order.actualQty ?? 0) <= 0 && (order.defectQty ?? 0) > 0;
  const history = orderHistory(order, issue.data, [
    ...(order.completedAt
      ? [{
          what: allDefect ? 'Báo làm xong · toàn hỏng' : 'Nhập kho · lệnh hoàn thành',
          details: allDefect
            ? [
                `Đạt 0 · hỏng ${num(defectDisp)} khay — không tạo phiếu nhập TP`,
                'Lệnh chuyển "Hoàn thành"',
              ]
            : [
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
              {hasClosedCost ? 'Giá vốn tạm' : 'Giá vốn'}
              <InfoTip label="Ghi chú giá vốn">
                {mixed
                  ? 'Tạm = NVL theo ĐG WAC lúc xuất ÷ kg quy đổi (khay = × cân). Chốt = định giá lại theo ĐG NVL bình quân kỳ khi khóa sổ — có thể lệch nhẹ, không gồm điện–nước–gas.'
                  : 'Tạm = NVL theo ĐG WAC lúc xuất ÷ số khay đạt. Chốt = định giá lại theo ĐG NVL bình quân kỳ khi khóa sổ — có thể lệch nhẹ, không gồm điện–nước–gas.'}
              </InfoTip>
            </>
          }
          value={mixed ? money(unitOneKg) : money(unit)}
          unit={mixed ? ' / khay 1 kg' : costSuffix}
          sub={
            mixed ? (
              <>
                <div>
                  <span className="tabular-nums font-medium text-ink">{money(unitHalfKg)}</span>
                  {' / khay 0,5 kg'}
                </div>
                {hasClosedCost && closedOneKg != null && (
                  <div className="mt-1">
                    Chốt: {money(closedOneKg)} / khay 1 kg · {money(closedHalfKg)} / khay 0,5 kg
                  </div>
                )}
              </>
            ) : hasClosedCost ? (
              `Chốt: ${money(closedDisplay)}${costSuffix}`
            ) : undefined
          }
        />
        <Kpi
          accent={hasClosedCost}
          label={
            <>
              {hasClosedCost ? 'Giá vốn chốt' : 'Tổng tiền nguyên liệu'}
              {hasClosedCost && (
                <InfoTip label="Giá vốn chốt">
                  Tiền NVL chốt ÷ kg quy đổi — sau khóa sổ. Chi phí SX không cộng vào đây.
                  {mixed ? ' Khay 1 kg = ×1; khay 0,5 kg = ×0,5.' : ''}
                </InfoTip>
              )}
            </>
          }
          value={
            hasClosedCost
              ? money(mixed ? closedOneKg : closedDisplay)
              : money(total)
          }
          unit={hasClosedCost ? (mixed ? ' / khay 1 kg' : costSuffix) : undefined}
          sub={
            hasClosedCost ? (
              <div className="mt-1 space-y-1">
                {mixed && closedHalfKg != null && (
                  <div>
                    <span className="tabular-nums font-medium text-ink">{money(closedHalfKg)}</span>
                    {' / khay 0,5 kg'}
                  </div>
                )}
                <CostLine k="Tiền NVL chốt" v={money(order.materialCostFinal)} />
              </div>
            ) : leftover ? (
              <div className="mt-1 space-y-1">
                <CostLine
                  k="Nguyên liệu"
                  v={money(order.actualMaterialCost)}
                  note={`đã trừ ${money(leftover)} dư trả lại`}
                />
              </div>
            ) : undefined
          }
        />
      </div>

      {defectDisp > 0 && (
        <Section
          flush
          title="Khay hỏng · minh chứng"
          subtitle={`${num(defectDisp)} khay không nhập kho`}
        >
          <DefectProofGallery order={order} />
        </Section>
      )}

      {hasClosedCost && (
        <Section flush title="Vốn chốt sau khóa sổ">
          <dl className="grid gap-3 p-4 sm:grid-cols-2 lg:grid-cols-4">
            <Row k="Tiền NVL chốt" v={money(order.materialCostFinal)} />
            <Row k="Kg quy đổi" v={num(order.actualQty)} sub={`${num(received)} khay vật lý`} />
            {mixed ? (
              <>
                <Row
                  k="Vốn chốt / khay 1 kg"
                  v={money(closedOneKg)}
                  sub="NVL chốt ÷ kg × 1"
                />
                <Row
                  k="Vốn chốt / khay 0,5 kg"
                  v={money(closedHalfKg)}
                  sub="NVL chốt ÷ kg × 0,5"
                />
              </>
            ) : (
              <Row
                k="Đơn giá vốn chốt / khay"
                v={money(closedDisplay)}
                sub={`NVL chốt ÷ kg × ${trayKgOf(order)} kg/khay`}
              />
            )}
          </dl>
        </Section>
      )}

      <Section
        flush
        title="Kế hoạch so với thực tế"
        right={
          matchesPlan ? (
            <Chip tone="green">
              <CheckCircle2 size={12} className="mr-1" aria-hidden />
              Khớp kế hoạch
            </Chip>
          ) : undefined
        }
      >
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
                  <td className="px-4 py-3">
                    {r.k}
                    {r.note && <div className="text-small font-normal text-ink-muted">{r.note}</div>}
                  </td>
                  <td className="px-3 py-3 text-right tabular-nums">{r.plan}</td>
                  <td className="px-3 py-3 text-right font-semibold tabular-nums">{r.real}</td>
                  <td className={`px-4 py-3 text-right tabular-nums ${r.cls}`}>{r.diff}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {showMoneyWhy && (
          <div className="border-t border-line px-4 py-3 text-small text-ink-muted">
            <p className="font-medium text-ink">Vì sao lệch tiền nguyên liệu và vật tư đóng gói?</p>
            <ul className="mt-1.5 list-disc space-y-1 pl-4">
              <li>
                Kế hoạch lúc lập lệnh ≈ NVL {money(planNvl)}
                {planPack > 0 ? ` + VT ${money(planPack)}` : ''} (theo đủ {num(planQty)} khay).
              </li>
              <li>
                Thực tế = tiền NVL lúc xuất kho + VT lúc đóng gói (theo {num(received)} khay đạt).
              </li>
              {defectDisp > 0 && (
                <li>
                  Có {num(defectDisp)} khay hỏng — không trừ VT đóng gói cho phần hỏng; NVL đã xuất không tự hoàn.
                </li>
              )}
              {leftover > 0 && (
                <li>Đã trừ hoàn {money(leftover)} NVL dư trả lại kho ({leftoverNames || 'nguyên liệu'}).</li>
              )}
              <li>
                Đơn giá vốn bình quân có thể đổi giữa lúc lập KH và lúc xuất/đóng gói — đối chiếu tại{' '}
                <Link to="/costing/wac" className="font-medium text-primary hover:underline">
                  Giá vốn tồn kho
                </Link>
                .
              </li>
            </ul>
          </div>
        )}
      </Section>

      <Section title="Hàng đã nhập kho">
        <dl className="space-y-3 px-4 pb-2 pt-1">
          <Row k="Lô thành phẩm" v={<span className="font-mono">{lotCode ?? '—'}</span>} />
          <Row
            k="Số khay"
            v={`${num(received)} khay`}
            sub={reported != null && reported !== received ? `Báo đạt ${num(reported)} khay, kho đếm lại và nhập ${num(received)} khay` : undefined}
          />
          <Row
            k="Giá vốn / khay"
            v={money(putAway?.unitCostFinal ?? putAway?.unitCost ?? (mixed ? null : unit))}
            sub={
              putAway?.unitCostFinal != null
                ? `Chốt ${money(putAway.unitCostFinal)}${putAway.unitCost != null ? ` · tạm ${money(putAway.unitCost)}` : ''}`
                : undefined
            }
          />
          <Row k="Vị trí trong kho" v={locationMain} sub={putAway?.warehouseName ?? undefined} />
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
          {allDefect
            ? <>Lệnh <b className="text-ink">hoàn thành</b> với toàn bộ hỏng (không nhập TP) — chỉ xem, không sửa.</>
            : <>Lệnh <b className="text-ink">tự chuyển &quot;Hoàn thành&quot;</b> khi nhập kho {order.finishedReceiptCode ?? ''} xong — chỉ xem, không sửa.</>}
        </span>
      </ActionBar>
    </StepLayout>
  );
}
