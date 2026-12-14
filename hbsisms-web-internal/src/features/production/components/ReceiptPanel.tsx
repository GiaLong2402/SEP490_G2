import type { ReactNode } from 'react';
import { PackageCheck } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { FinishedReceiptFields, receiptsApi, useFinishedReceiptForm, useUnitLabel } from '@/features/receipts';
import { money, num } from '@/shared/lib/format';
import { Button, Chip, ErrorState, PageLoading } from '@/shared/ui';
import { useMaterialIssue } from '../hooks';
import { actualPhysicalQty, displayCostFromPerKg, money2, packLabelOf, plannedPhysicalQty } from '../qtyDisplay';
import type { ProductionOrder } from '../types';
import { DefectProofGallery } from './DefectProofGallery';
import { ActionBar, HistoryCard, OverviewCard, Section, Stacked, StepLayout, orderHistory, type HistoryEvent } from './OrderShell';

/** Mốc "Báo làm xong" trong lịch sử: tiêu đề ngắn, mỗi việc kèm theo một dòng. */
export function reportedEvent(o: ProductionOrder, unitLabel: (u: string) => string = (u) => u): HistoryEvent {
  const details: string[] = [];
  const plan = plannedPhysicalQty(o);
  const actual = actualPhysicalQty(o, o.actualQty);
  const defect = actualPhysicalQty(o, o.defectQty);
  if (defect) details.push(`Hỏng ${num(defect)} khay${o.defectReason ? ` (${o.defectReason.toLowerCase()})` : ''}`);
  for (const l of o.leftovers ?? []) details.push(`Trả ${num(l.qty)} ${unitLabel(l.unit)} ${l.rawMaterialName.toLowerCase()} → lô ${l.lotCode}`);
  if (o.finishedReceiptCode) details.push(`Tạo phiếu nhập ${o.finishedReceiptCode}`);
  else if ((actual ?? 0) <= 0 && defect) details.push('Không tạo phiếu nhập TP (toàn hỏng)');
  return {
    what: `Báo làm xong ${num(actual)}/${num(plan)} khay${o.packLocked ? ` · ${packLabelOf(o)}` : ''}`,
    details,
    at: o.finishedDate ?? null,
  };
}

/** Tổng chi phí thật của lệnh: NVL đã xuất (backend trừ phần dư trả lại). */
export const actualTotalCost = (o: ProductionOrder) =>
  o.actualMaterialCost === null ? null : o.actualMaterialCost;
export const leftoverTotal = (o: ProductionOrder) => (o.leftovers ?? []).reduce((s, l) => s + l.amount, 0);

/** Vốn tạm kế hoạch / kg (plannedQty = quy đổi 1 kg khi khóa pack). */
export const estimatedCostPerKg = (o: ProductionOrder) =>
  o.plannedQty > 0 ? money2((o.estimatedMaterialCost ?? 0) / o.plannedQty) : null;

/** UI: một quy cách → đ/khay; mix → đ/kg. */
export const estimatedUnitCost = (o: ProductionOrder) =>
  displayCostFromPerKg(o, estimatedCostPerKg(o));

function FormulaBox({ label, value, sub, highlight }: { label: string; value: ReactNode; sub?: ReactNode; highlight?: boolean }) {
  return (
    <div className={`min-w-[150px] flex-1 rounded-md p-3 ${highlight ? 'bg-primary/10' : 'bg-rowalt'}`}>
      <div className={`text-small ${highlight ? 'font-semibold text-primary' : 'text-ink-muted'}`}>{label}</div>
      <div className={`tabular-nums ${highlight ? 'text-display text-primary' : 'text-h1 text-ink'}`}>{value}</div>
      {sub && <div className="text-small text-ink-muted">{sub}</div>}
    </div>
  );
}
const Op = ({ children }: { children: string }) => <span className="text-h1 text-ink-faint" aria-hidden>{children}</span>;

/** Bước 04 (Long, dòng 52): phiếu nhập thành phẩm sinh từ lệnh đang chờ — chọn vị trí, lô, hạn rồi Nhập kho. */
export function ReceiptPanel({ order }: { order: ProductionOrder }) {
  const receipt = useQuery({
    queryKey: ['receipt', order.finishedReceiptId],
    queryFn: ({ signal }) => receiptsApi.get(order.finishedReceiptId!, signal),
    enabled: !!order.finishedReceiptId,
  });
  const productLabel = `${order.productName}${order.finishedVariantSku ? ` · ${order.finishedVariantSku}` : ''}`;
  const total = actualTotalCost(order);
  const issue = useMaterialIssue(order.materialIssueId);
  const issuedOn = issue.data?.completedAt
    ? new Date(issue.data.completedAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' })
    : null;
  const form = useFinishedReceiptForm(receipt.data, {
    productLabel,
    reportedQty: order.actualQty ?? 0,
    totalCost: total,
    mfgDate: order.finishedDate ?? null,
    issuedOn,
    productCode: order.productCode,
    productName: order.productName,
    productionOrderId: order.id,
  });
  const unitLabel = useUnitLabel();
  const leftover = leftoverTotal(order);
  const aside = (
    <>
      <OverviewCard
        items={[
          ['Trạng thái', 'Chờ nhập kho'],
          ['Thành phẩm', order.productName],
          [
            'Kế hoạch / đạt',
            `${num(plannedPhysicalQty(order))} / ${num(actualPhysicalQty(order, order.actualQty))} khay${
              order.packLocked ? ` · ${packLabelOf(order)}` : ''
            }`,
          ],
          [
            'Hỏng',
            order.defectQty
              ? (
                <div className="space-y-1.5 text-right">
                  <Stacked main={`${num(actualPhysicalQty(order, order.defectQty))} khay`} sub={order.defectReason} />
                  {(order.defectProofImageUrls?.length ?? 0) > 0 && (
                    <div className="flex flex-wrap justify-end gap-1.5">
                      {order.defectProofImageUrls!.map((url) => (
                        <a
                          key={url}
                          href={url}
                          target="_blank"
                          rel="noreferrer"
                          className="block overflow-hidden rounded border border-line"
                        >
                          <img src={url} alt="Minh chứng hỏng" className="h-12 w-12 object-cover bg-surface-2" />
                        </a>
                      ))}
                    </div>
                  )}
                </div>
              )
              : '0',
          ],
          ['Phiếu nhập', <Stacked main={<span className="font-mono">{order.finishedReceiptCode ?? '—'}</span>} sub={receipt.data?.status === 'completed' ? 'Đã nhập' : 'Chờ nhập'} />],
          ...(order.leftovers?.length
            ? [[
                'Nguyên liệu dư trả lại',
                <Stacked
                  main={<span className="flex flex-col items-end">{order.leftovers.map((l) => <span key={l.lotCode + l.rawMaterialId}>{num(l.qty)} {unitLabel(l.unit)} {l.rawMaterialName.toLowerCase()}</span>)}</span>}
                  sub={`−${money(leftover)} giá vốn`}
                  subTone="green"
                />,
              ] as [string, ReactNode]]
            : []),
          ['Tổng chi phí', money(total)],
        ]}
      />
      <HistoryCard events={orderHistory(order, issue.data, [reportedEvent(order, unitLabel)])} />
    </>
  );

  if (!order.finishedReceiptId) return <StepLayout aside={aside}><Section title="Phiếu nhập thành phẩm"><p className="text-ink-muted">Lệnh chưa có phiếu nhập thành phẩm.</p></Section></StepLayout>;
  if (receipt.isLoading) return <PageLoading />;
  if (receipt.error || !receipt.data) return <ErrorState error={receipt.error} onRetry={receipt.refetch} />;

  const pending = receipt.data.status === 'pending';
  const estPerKg = estimatedCostPerKg(order);
  const costPerKg = form.unitCost;
  const displayUnit = form.multiPack ? costPerKg : form.unitCostPerTray;
  const estDisplay = form.multiPack ? estPerKg : estimatedUnitCost(order);
  const diffPct = displayUnit !== null && estDisplay ? ((displayUnit - estDisplay) / estDisplay) * 100 : null;

  return (
    <StepLayout aside={aside}>
      <Section
        title={
          <span className="inline-flex flex-wrap items-center gap-2">
            Phiếu nhập thành phẩm <span className="font-mono text-primary">{receipt.data.code}</span>
            <Chip tone={pending ? 'amber' : 'green'}>{pending ? 'Chờ nhập' : 'Đã nhập'}</Chip>
          </span>
        }
        subtitle={order.code}
      >
        <FinishedReceiptFields form={form} productLabel={productLabel} />
      </Section>

      {order.defectQty != null && Number(order.defectQty) > 0 && (
        <Section
          title="Khay hỏng · minh chứng"
          subtitle={`${num(actualPhysicalQty(order, order.defectQty))} khay — không vào phiếu nhập`}
        >
          <DefectProofGallery order={order} />
        </Section>
      )}

      <Section title="Giá vốn của lô này">
        <div className="flex flex-wrap items-center gap-3">
          <FormulaBox
            label="Tiền nguyên liệu"
            value={money(order.actualMaterialCost)}
            sub={leftover > 0 ? <span className="text-green-fg">−{money(leftover)} dư trả lại</span> : undefined}
          />
          <Op>÷</Op>
          {form.multiPack ? (
            <FormulaBox
              label="Quy đổi khay 1 kg"
              value={form.qtyValid ? num(form.packWeightKg) : '—'}
              sub={
                form.qtyValid && form.n !== form.packWeightKg
                  ? `${num(form.n)} khay vật lý`
                  : undefined
              }
            />
          ) : (
            <FormulaBox
              label="Số khay vật lý"
              value={form.qtyValid ? num(form.n) : '—'}
              sub={
                form.qtyValid && form.n !== form.packWeightKg
                  ? `= ${num(form.packWeightKg)} kg quy đổi`
                  : undefined
              }
            />
          )}
          <Op>=</Op>
          <FormulaBox
            highlight
            label={form.multiPack ? 'Giá vốn / kg' : 'Giá vốn / khay'}
            value={money(displayUnit)}
            sub={
              form.multiPack
                ? undefined
                : costPerKg != null
                  ? `${money(costPerKg)}/kg`
                  : estDisplay && diffPct !== null
                    ? `${diffPct >= 0 ? '+' : ''}${diffPct.toFixed(1).replace('.', ',')}% so với tạm`
                    : undefined
            }
          />
        </div>
      </Section>

      {pending && (
        <ActionBar
          actions={<Button variant="primary" icon={<PackageCheck size={15} />} loading={form.mutation.isPending} onClick={form.submit}>Nhập kho</Button>}
        >
          <span className="text-body">
            Vào <b className="text-ink">{form.locationText ?? 'vị trí đã chọn'}</b>
            {displayUnit !== null && (
              <> · {money(displayUnit)}{form.multiPack ? '/kg' : '/khay'}</>
            )}
            {' '}· lệnh → Hoàn thành
          </span>
        </ActionBar>
      )}
    </StepLayout>
  );
}
