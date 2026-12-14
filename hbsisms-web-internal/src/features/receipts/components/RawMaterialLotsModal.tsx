import { useEffect, useMemo, useState } from 'react';
import { ArrowDownWideNarrow, CalendarClock } from 'lucide-react';
import { canWarehouseOps, useAuth } from '@/features/auth';
import { date, dateTimeFull, daysUntil, money, num } from '@/shared/lib/format';
import { Button, Chip, DataTable, InfoTip, Modal, type Column } from '@/shared/ui';
import { useRawMaterialLots, useUnitLabel } from '../hooks';
import type { RawMaterial, RawMaterialLot } from '../types';
import { DiscardLotDialog } from './DiscardLotDialog';

export const isLotExpired = (l: Pick<RawMaterialLot, 'expDate'>) => !!l.expDate && (daysUntil(l.expDate) ?? 0) < 0;
/** Lô trả lại từ lệnh sản xuất (đồ khu lạnh): mã lô gốc + "-TL" / "-TL2"…, ghi chú "Dư từ LSX-…". */
const returnedFrom = (l: RawMaterialLot) => (/-TL\d*$/i.test(l.lotCode) ? l.note?.match(/LSX-[\w-]+/)?.[0] ?? 'lệnh sản xuất' : null);

type LotSort = 'fefo' | 'newest';

/** Lô của 1 NVL theo FEFO (HSD gần nhất trước) — nguồn cho xuất NVL sản xuất và tính tiền NVL. */
export type LotsModalMaterial = Pick<RawMaterial, 'id' | 'name' | 'unit' | 'qtyOnHand'> & { code?: string };

export function RawMaterialLotsModal({ material, onClose }: { material: LotsModalMaterial | null; onClose: () => void }) {
  const { user } = useAuth();
  /** Dòng 54: Thủ kho / Chủ / Admin bỏ phần còn lại của lô — lô hết hạn (nút đỏ) hoặc lô còn hạn bị hỏng. */
  const canDiscard = canWarehouseOps(user?.roleCode);
  const lots = useRawMaterialLots(material?.id ?? null);
  const unit = useUnitLabel()(material?.unit);
  const [discarding, setDiscarding] = useState<RawMaterialLot | null>(null);
  const [sort, setSort] = useState<LotSort>('fefo');
  const expiredQty = (lots.data ?? []).filter(isLotExpired).reduce((sum, l) => sum + l.qtyRemaining, 0);

  useEffect(() => {
    setSort('fefo');
  }, [material?.id]);

  const rows = useMemo(() => {
    const list = lots.data ?? [];
    if (sort !== 'newest') return list;
    return [...list].sort((a, b) => {
      const ta = a.receivedAt ? Date.parse(a.receivedAt) : 0;
      const tb = b.receivedAt ? Date.parse(b.receivedAt) : 0;
      if (tb !== ta) return tb - ta;
      return b.id - a.id;
    });
  }, [lots.data, sort]);

  const columns: Column<RawMaterialLot>[] = [
    {
      key: 'lot',
      header: 'Mã lô',
      width: '16%',
      cell: (l) => {
        const from = returnedFrom(l);
        return (
          <div className="min-w-0">
            <div className="num break-all">{l.lotCode}</div>
            {from ? <div className="text-micro text-ink-faint">Trả lại · {from}</div> : l.receiptCode && <div className="text-micro text-ink-faint">{l.receiptCode}</div>}
          </div>
        );
      },
    },
    {
      key: 'received',
      header: 'Ngày nhập',
      width: '14%',
      cell: (l) => {
        if (!l.receivedAt) return <span className="text-ink-faint">—</span>;
        const full = dateTimeFull(l.receivedAt);
        const [dayPart, timePart] = full.split(' - ');
        return (
          <div className="tabular-nums leading-tight">
            <div>{dayPart}</div>
            {timePart && <div className="text-micro text-ink-faint">{timePart}</div>}
          </div>
        );
      },
    },
    { key: 'mfg', header: 'Ngày sản xuất', width: '11%', cell: (l) => <span className="tabular-nums">{date(l.mfgDate)}</span> },
    {
      key: 'exp',
      header: 'Hạn sử dụng',
      width: '15%',
      cell: (l) => {
        if (!l.expDate) return <span className="text-ink-faint">Không có</span>;
        const left = daysUntil(l.expDate) ?? 0;
        return (
          <div className="leading-tight">
            <div className="tabular-nums">{date(l.expDate)}</div>
            {l.qtyRemaining > 0 && left <= 3 && (
              <div className="mt-0.5">
                <Chip tone={left < 0 ? 'red' : 'amber'}>{left < 0 ? 'Hết hạn' : `Còn ${left} ngày`}</Chip>
              </div>
            )}
          </div>
        );
      },
    },
    {
      key: 'price',
      header: 'Giá nhập',
      width: '12%',
      align: 'right',
      cell: (l) =>
        l.unitPrice === null ? (
          <span className="text-ink-faint">Tồn đầu kỳ</span>
        ) : (
          <span className="num">{money(l.unitPrice)}</span>
        ),
    },
    { key: 'in', header: 'Đã nhập', width: '10%', align: 'right', cell: (l) => <span className="num">{num(l.qtyReceived)} {unit}</span> },
    { key: 'left', header: 'Còn', width: '10%', align: 'right', cell: (l) => <span className={`num ${l.qtyRemaining > 0 ? 'font-medium' : 'text-ink-faint'}`}>{num(l.qtyRemaining)} {unit}</span> },
    {
      key: 'discard',
      header: '',
      width: '12%',
      align: 'right',
      cell: (l) =>
        canDiscard && l.qtyRemaining > 0 ? (
          <Button variant={isLotExpired(l) ? 'danger' : 'secondary'} className="!h-7 !px-2.5 text-small" onClick={() => setDiscarding(l)}>
            Bỏ lô
          </Button>
        ) : null,
    },
  ];

  return (
    <Modal open={!!material} title={material ? `Lô nguyên liệu · ${material.name}` : ''} width="2xl" onClose={onClose} footer={<Button onClick={onClose}>Đóng</Button>}>
      {material && (
        <>
          <div className="mb-3 flex flex-wrap items-center gap-2">
            <p className="flex flex-wrap items-center gap-1 text-small text-ink-muted">
              Tổng còn <span className="font-semibold tabular-nums text-ink">{num(material.qtyOnHand)} {unit}</span>
              {expiredQty > 0 && <> · dùng được <span className="font-semibold tabular-nums text-ink">{num(material.qtyOnHand - expiredQty)} {unit}</span> · {num(expiredQty)} {unit} đã hết hạn</>}
              <InfoTip label="Ghi chú lô NVL">
                <span className="block">Ngày nhập = lúc xác nhận phiếu vào kho; giá nhập = đơn giá trên phiếu/lô — góp vào ĐG vốn bình quân (Giá vốn tồn kho).</span>
                <span className="block">Mặc định sắp theo hạn dùng (FEFO) — đúng thứ tự xuất sản xuất.</span>
                <span className="block">Bấm «Nhập gần nhất» để xem lô vừa nhập lên đầu (chỉ xem; xuất SX vẫn theo FEFO).</span>
                <span className="block">Lô đã quá hạn không được xuất cho sản xuất. Nếu đã vứt thì bấm Bỏ lô để trừ khỏi tồn.</span>
              </InfoTip>
            </p>
            <div className="ml-auto flex flex-wrap gap-1">
              <Button
                variant={sort === 'fefo' ? 'secondary' : 'ghost'}
                className="!h-7 !px-2.5 text-small"
                icon={<CalendarClock size={14} />}
                onClick={() => setSort('fefo')}
              >
                Theo hạn dùng
              </Button>
              <Button
                variant={sort === 'newest' ? 'secondary' : 'ghost'}
                className="!h-7 !px-2.5 text-small"
                icon={<ArrowDownWideNarrow size={14} />}
                onClick={() => setSort('newest')}
              >
                Nhập gần nhất
              </Button>
            </div>
          </div>
          <DataTable fit columns={columns} rows={rows} rowKey={(l) => l.id} loading={lots.isLoading} error={lots.error} onRetry={lots.refetch} emptyText="Chưa có lô nào" />
        </>
      )}
      <DiscardLotDialog lot={discarding} materialName={material?.name ?? ''} unit={unit} qtyOnHand={material?.qtyOnHand} onClose={() => setDiscarding(null)} />
    </Modal>
  );
}
