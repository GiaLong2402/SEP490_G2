import type { ReactNode } from 'react';
import { PackageCheck } from 'lucide-react';
import { useQuery } from '@tanstack/react-query';
import { FinishedReceiptFields, receiptsApi, useFinishedReceiptForm, useUnitLabel } from '@/features/receipts';
import { money, num } from '@/shared/lib/format';
import { Button, Chip, ErrorState, PageLoading } from '@/shared/ui';
import { useMaterialIssue } from '../hooks';
import { actualPhysicalQty, packLabelOf, plannedPhysicalQty } from '../qtyDisplay';
import type { ProductionOrder } from '../types';
import { ActionBar, HistoryCard, OverviewCard, Section, StepLayout, orderHistory, type HistoryEvent } from './OrderShell';

/** Mốc "Báo làm xong" trong lịch sử: tiêu đề ngắn, mỗi việc kèm theo một dòng. */
export function reportedEvent(o: ProductionOrder, unitLabel: (u: string) => string = (u) => u): HistoryEvent {
  const details: string[] = [];
  const plan = plannedPhysicalQty(o);
  const actual = actualPhysicalQty(o, o.actualQty);
  const defect = actualPhysicalQty(o, o.defectQty);
  if (defect) details.push(`Hỏng ${num(defect)} khay${o.defectReason ? ` (${o.defectReason.toLowerCase()})` : ''}`);
  for (const l of o.leftovers ?? []) details.push(`Trả ${num(l.qty)} ${unitLabel(l.unit)} ${l.rawMaterialName.toLowerCase()} → lô ${l.lotCode}`);
  if (o.finishedReceiptCode) details.push(`Tạo phiếu nhập ${o.finishedReceiptCode}`);
  return {
    what: `Báo làm xong ${num(actual)}/${num(plan)} khay${o.packLocked ? ` · ${packLabelOf(o)}` : ''}`,
    details,
    at: o.finishedDate ?? null,
  };
}

/** Ô giá trị nhiều dòng trong Tổng quan: dòng chính + dòng phụ nhỏ. */
export function Stacked({ main, sub, subTone }: { main: ReactNode; sub?: ReactNode; subTone?: 'green' | 'muted' }) {
  return (
    <span className="flex flex-col items-end">
      <span>{main}</span>
      {sub && <span className={`text-small font-normal ${subTone === 'green' ? 'text-green-fg' : 'text-ink-muted'}`}>{sub}</span>}
    </span>
  );
}

/** Tổng chi phí thật của lệnh: NVL đã xuất (backend trừ phần dư trả lại). */
export const actualTotalCost = (o: ProductionOrder) =>
  o.actualMaterialCost === null ? null : o.actualMaterialCost;
export const leftoverTotal = (o: ProductionOrder) => (o.leftovers ?? []).reduce((s, l) => s + l.amount, 0);
/** Giá vốn tạm / khay kế hoạch — chỉ NVL (không dùng chi phí SX dự tính). */
export const estimatedUnitCost = (o: ProductionOrder) =>
  o.plannedQty > 0 ? Math.round((o.estimatedMaterialCost ?? 0) / o.plannedQty) : null;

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
  const form = useFinishedReceiptForm(receipt.data, {
    productLabel,
    reportedQty: order.actualQty ?? 0,
    totalCost: total,
    mfgDate: order.finishedDate ?? null,
    productCode: order.productCode,
    productName: order.productName,
    productionOrderId: order.id,
  });
  const issue = useMaterialIssue(order.materialIssueId);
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
              ? <Stacked main={`${num(actualPhysicalQty(order, order.defectQty))} khay`} sub={order.defectReason} />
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
  const est = estimatedUnitCost(order);
  const unit = form.unitCost;
  const diffPct = unit !== null && est ? ((unit - est) / est) * 100 : null;

  return (
    <StepLayout aside={aside}>
      <Section
        title={
          <span className="inline-flex flex-wrap items-center gap-2">
            Phiếu nhập thành phẩm <span className="font-mono text-primary">{receipt.data.code}</span>
            <Chip tone={pending ? 'amber' : 'green'}>{pending ? 'Chờ nhập' : 'Đã nhập'}</Chip>
          </span>
        }
        subtitle={`Lệnh ${order.code}`}
      >
        <FinishedReceiptFields form={form} productLabel={productLabel} />
      </Section>

      <Section title="Giá vốn của lô này">
        <div className="flex flex-wrap items-center gap-3">
          <FormulaBox
            label="Tiền nguyên liệu"
            value={money(order.actualMaterialCost)}
            sub={leftover > 0 ? <span className="text-green-fg">−{money(leftover)} dư trả lại</span> : undefined}
          />
          <Op>÷</Op>
          <FormulaBox
            label="Quy đổi khay 1 kg"
            value={form.qtyValid ? num(form.packWeightKg) : '—'}
            sub={form.qtyValid && form.n !== form.packWeightKg ? `${num(form.n)} khay vật lý` : undefined}
          />
          <Op>=</Op>
          <FormulaBox
            highlight
            label="Giá vốn / khay 1 kg"
            value={money(unit)}
            sub={
              est && diffPct !== null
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
            {unit !== null && <> · {money(unit)}/khay 1 kg</>} · lệnh → Hoàn thành
          </span>
        </ActionBar>
      )}
    </StepLayout>
  );
}
