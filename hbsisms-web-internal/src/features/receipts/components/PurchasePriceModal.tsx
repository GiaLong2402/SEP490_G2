import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useAction } from '@/shared/api/useAction';
import { date, dateTimeFull, formatThousands, money, num, parseThousands, todayISO } from '@/shared/lib/format';
import { Button, Chip, DataTable, DateInput, Field, Input, Modal, type Column } from '@/shared/ui';
import { receiptsApi } from '../api';
import type { PurchasePriceHistoryRow, RawMaterial } from '../types';

/**
 * Bảng giá mua NVL theo hiệu lực + áp giá mới (revalue WAC tồn mở nếu còn SL).
 */
export function PurchasePriceModal({
  material,
  onClose,
}: {
  material: Pick<RawMaterial, 'id' | 'code' | 'name' | 'unit' | 'qtyOnHand'> | null;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [unitPrice, setUnitPrice] = useState('');
  const [effectiveFrom, setEffectiveFrom] = useState(todayISO());
  const [note, setNote] = useState('');
  const [touched, setTouched] = useState(false);

  const history = useQuery({
    queryKey: ['purchase-price-history', material?.id],
    queryFn: ({ signal }) => receiptsApi.purchasePriceHistory(material!.id, signal),
    enabled: !!material,
  });

  useEffect(() => {
    if (!material) return;
    setUnitPrice('');
    setEffectiveFrom(todayISO());
    setNote('');
    setTouched(false);
  }, [material]);

  const priceNum = Number(parseThousands(unitPrice));
  const priceOk = priceNum > 0;
  const fromOk = !!effectiveFrom;
  const valid = priceOk && fromOk;

  const apply = useAction(
    () =>
      receiptsApi.applyPurchasePrice(material!.id, {
        unitPrice: priceNum,
        effectiveFrom,
        note: note.trim() || null,
      }),
    {
      success: (r) =>
        r.revalued
          ? `Đã áp ${money(r.price.unitPrice)} từ ${date(r.price.effectiveFrom)} — đánh giá lại tồn ${num(r.qtyOnHand)} (Δ ${money(r.valueDelta)})`
          : `Đã áp giá mua ${money(r.price.unitPrice)} từ ${date(r.price.effectiveFrom)}`,
      onDone: () => {
        void queryClient.invalidateQueries({ queryKey: ['purchase-price-history', material?.id] });
        void queryClient.invalidateQueries({ queryKey: ['raw-materials'] });
        void queryClient.invalidateQueries({ queryKey: ['wac-running'] });
        void queryClient.invalidateQueries({ queryKey: ['costing'] });
        setUnitPrice('');
        setNote('');
        setTouched(false);
      },
    },
  );

  const columns: Column<PurchasePriceHistoryRow>[] = [
    {
      key: 'from',
      header: 'Hiệu lực từ',
      cell: (r) => <span className="num">{date(r.effectiveFrom)}</span>,
    },
    {
      key: 'to',
      header: 'Đến',
      cell: (r) =>
        r.current ? <Chip tone="green">Đang áp dụng</Chip> : <span className="num">{r.effectiveTo ? date(r.effectiveTo) : '—'}</span>,
    },
    {
      key: 'price',
      header: 'Đơn giá',
      align: 'right',
      cell: (r) => <span className="num font-medium">{money(r.unitPrice)}</span>,
    },
    {
      key: 'note',
      header: 'Ghi chú',
      cell: (r) => <span className="text-ink-muted">{r.note || '—'}</span>,
    },
    {
      key: 'by',
      header: 'Người áp',
      cell: (r) => (
        <span className="text-small text-ink-muted">
          {r.createdByName ?? '—'}
          {r.createdAt ? <span className="block text-ink-faint">{dateTimeFull(r.createdAt)}</span> : null}
        </span>
      ),
    },
  ];

  return (
    <Modal
      open={!!material}
      title={material ? `Giá mua · ${material.name}` : ''}
      width="lg"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (valid) apply.mutate();
      }}
      footer={
        <>
          <Button onClick={onClose}>Đóng</Button>
          <Button type="submit" variant="primary" loading={apply.isPending}>
            Áp giá mới
          </Button>
        </>
      }
    >
      {material && (
        <div className="space-y-4">
          <p className="text-small text-ink-muted">
            Mã <span className="num font-medium text-ink">{material.code}</span>
            {' · '}
            Tồn <span className="num">{num(material.qtyOnHand)}</span> {material.unit}
            {' — '}
            áp giá mới sẽ đánh giá lại WAC tồn mở; phiếu nhập gợi ý giá này (vẫn sửa được theo hóa đơn).
            Không đổi giá từng lô nhập cũ.
          </p>
          <div className="grid gap-3 sm:grid-cols-3">
            <Field label="Đơn giá mới (₫)" required error={touched && !priceOk ? 'Nhập đơn giá > 0' : undefined}>
              <Input
                inputMode="decimal"
                value={unitPrice}
                onChange={(e) => setUnitPrice(formatThousands(e.target.value.replace(/\D/g, '')))}
                placeholder=""
              />
            </Field>
            <Field label="Hiệu lực từ" required error={touched && !fromOk ? 'Chọn ngày' : undefined}>
              <DateInput value={effectiveFrom} onChange={setEffectiveFrom} />
            </Field>
            <Field label="Ghi chú">
              <Input value={note} onChange={(e) => setNote(e.target.value)} placeholder="Lý do đổi giá…" />
            </Field>
          </div>
          <DataTable
            columns={columns}
            rows={history.data ?? []}
            rowKey={(r) => r.id}
            loading={history.isLoading}
            error={history.error}
            onRetry={history.refetch}
            emptyText="Chưa có giá mua theo hiệu lực — áp giá đầu tiên bên trên"
          />
        </div>
      )}
    </Modal>
  );
}
