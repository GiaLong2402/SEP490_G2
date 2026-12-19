import { useState, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CircleDollarSign, ImageOff, Pencil, Plus } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { isOwnerOrAdmin, useAuth } from '@/features/auth';
import { date, dateTime, money, num } from '@/shared/lib/format';
import { Button, Card, Chip, DataTable, ErrorState, IconButton, InfoList, PageHeader, PageLoading, Pagination, Tabs, type Column } from '@/shared/ui';
import { productsApi } from '../api';
import { BomFormModal } from '../components/BomFormModal';
import { ProductFormModal } from '../components/ProductFormModal';
import { SellPriceSuggestModal } from '../components/SellPriceSuggestModal';
import { VariantFormModal } from '../components/VariantFormModal';
import { useProduct, useProductBom } from '../hooks';
import type { BomLine, ProductLotRow, SellPriceHistoryRow, VariantWithTiers } from '../types';

type DetailTab = 'lots' | 'prices' | 'bom';

function ExpiryChip({ daysLeft }: { daysLeft: number | null }) {
  if (daysLeft === null) return <Chip>Không có HSD</Chip>;
  if (daysLeft < 0) return <Chip tone="red">Quá hạn {-daysLeft} ngày</Chip>;
  if (daysLeft === 0) return <Chip tone="red">Hết hạn hôm nay</Chip>;
  if (daysLeft <= 5) return <Chip tone="amber">Còn {daysLeft} ngày</Chip>;
  return <Chip tone="green">Còn {daysLeft} ngày</Chip>;
}

function Note({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="mt-4 border-t border-line pt-3">
      <h3 className="text-small text-ink-muted">{label}</h3>
      <p className="mt-1 whitespace-pre-line break-words text-ink">{children}</p>
    </div>
  );
}

const PAGE_SIZE = 10;

/** Bảng phân trang phía client; chỉ hiện thanh phân trang khi có hơn một trang. */
function PagedTable<T>({ rows = [], ...table }: {
  columns: Column<T>[];
  rows: T[] | undefined;
  rowKey: (row: T) => string | number;
  emptyText: string;
  loading?: boolean;
  error?: unknown;
  onRetry?: () => void;
}) {
  const [page, setPage] = useState(1);
  const current = Math.min(page, Math.max(1, Math.ceil(rows.length / PAGE_SIZE)));
  return (
    <>
      <DataTable {...table} rows={rows.slice((current - 1) * PAGE_SIZE, current * PAGE_SIZE)} />
      {rows.length > PAGE_SIZE && <Pagination page={current} pageSize={PAGE_SIZE} total={rows.length} onChange={setPage} />}
    </>
  );
}

export default function ProductDetailPage() {
  const id = Number(useParams().id);
  const { user } = useAuth();
  const canEditCatalog = isOwnerOrAdmin(user?.roleCode);
  const { data: product, isLoading, error, refetch } = useProduct(id);
  const bomQuery = useProductBom(id, Number.isFinite(id) && id > 0);
  const priceHistoryQ = useQuery({
    queryKey: ['sell-price-history', id],
    queryFn: ({ signal }) => productsApi.sellPriceHistory(id, signal),
    enabled: Number.isFinite(id) && id > 0,
  });
  const [editing, setEditing] = useState(false);
  const [variantModal, setVariantModal] = useState<{ variant?: VariantWithTiers } | null>(null);
  const [sellPriceVariant, setSellPriceVariant] = useState<VariantWithTiers | null>(null);
  const [bomOpen, setBomOpen] = useState(false);
  const [tab, setTab] = useState<DetailTab>('lots');

  if (isLoading) return <PageLoading />;
  if (error || !product) return <ErrorState error={error} onRetry={refetch} />;

  const columns: Column<VariantWithTiers>[] = [
    {
      key: 'pack',
      header: 'Quy cách',
      cell: (v) => (
        <div className="py-1">
          <div className="whitespace-nowrap text-body font-medium text-ink">{v.packLabel}</div>
          <div className="num text-ink-faint">{v.sku}</div>
        </div>
      ),
    },
    { key: 'price', header: 'Giá niêm yết', align: 'right', cell: (v) => <span className="whitespace-nowrap text-body font-semibold tabular-nums text-ink">{money(v.listPrice)}</span> },
    {
      key: 'tiers',
      header: 'Giảm theo số lượng',
      cell: (v) =>
        v.tiers.length ? (
          <ul className="space-y-0.5 whitespace-nowrap tabular-nums text-ink-muted">
            {v.tiers.map((t) => <li key={t.minQtyKhay}>Từ {num(t.minQtyKhay)} khay giảm {num(t.discountPercent)}%</li>)}
          </ul>
        ) : (
          <span className="text-ink-faint">Không có</span>
        ),
    },
    { key: 'case', header: 'Khay / thùng', align: 'right', cell: (v) => <span className="tabular-nums text-ink-muted">{num(v.packPerCase)}</span> },
    { key: 'avail', header: 'Khả dụng', align: 'right', cell: (v) => <span className={`font-medium tabular-nums ${v.available > 0 ? 'text-ink' : 'text-ink-faint'}`}>{num(v.available)}</span> },
    {
      key: 'active',
      header: 'Trạng thái',
      cell: (v) => {
        const selling = product.isActive && v.isActive;
        return <span className={`whitespace-nowrap ${selling ? 'text-green-fg' : 'text-ink-faint'}`}>{selling ? 'Đang bán' : 'Ngừng bán'}</span>;
      },
    },
    {
      key: 'actions',
      header: '',
      align: 'right' as const,
      cell: (v: VariantWithTiers) => (
        <div className="flex justify-end gap-1">
          <IconButton label={`Gợi ý giá ${v.sku}`} onClick={() => setSellPriceVariant(v)}>
            <CircleDollarSign size={14} />
          </IconButton>
          {canEditCatalog ? (
            <IconButton label={`Sửa ${v.sku}`} onClick={() => setVariantModal({ variant: v })}>
              <Pencil size={14} />
            </IconButton>
          ) : null}
        </div>
      ),
    },
  ];

  const bomLines = bomQuery.data?.lines ?? [];
  const bomColumns: Column<BomLine>[] = [
    {
      key: 'material',
      header: 'Nguyên liệu',
      cell: (line) =>
        line.rawMaterialName ? (
          <span>
            {line.rawMaterialName} <span className="num text-ink-faint">({line.rawMaterialCode})</span>
          </span>
        ) : line.componentProductName ? (
          <span>
            {line.componentProductName} <span className="num text-ink-faint">({line.componentProductCode})</span>
          </span>
        ) : (
          '—'
        ),
    },
    { key: 'qty', header: 'Định mức', align: 'right', cell: (line) => <span className="whitespace-nowrap tabular-nums">{num(line.qty)} {line.unitCode}</span> },
    {
      key: 'waste',
      header: 'Hao hụt',
      align: 'right',
      cell: (line) => <span className="tabular-nums">{line.wastePercent != null ? `${num(line.wastePercent)}%` : '—'}</span>,
    },
  ];

  const lotColumns: Column<ProductLotRow>[] = [
    { key: 'lot', header: 'Mã lô', cell: (l) => <span className="num">{l.lotCode}</span> },
    { key: 'sku', header: 'SKU', cell: (l) => <span className="num">{l.sku}</span> },
    { key: 'mfg', header: 'Ngày sản xuất', cell: (l) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{date(l.mfgDate)}</span> },
    { key: 'exp', header: 'Hạn dùng', cell: (l) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{date(l.expDate)}</span> },
    { key: 'left', header: 'Thời hạn', cell: (l) => <ExpiryChip daysLeft={l.daysLeft} /> },
    { key: 'avail', header: 'Khả dụng', align: 'right', cell: (l) => <span className={`tabular-nums ${l.available > 0 ? 'font-medium text-ink' : 'text-ink-faint'}`}>{num(l.available)}</span> },
  ];

  const lots = product.lots ?? [];
  const priceHistoryColumns: Column<SellPriceHistoryRow>[] = [
    { key: 'sku', header: 'SKU', cell: (r) => <span className="num">{r.sku}</span> },
    {
      key: 'from',
      header: 'Hiệu lực từ',
      cell: (r) => <span className="num text-small">{dateTime(r.effectiveFrom)}</span>,
    },
    {
      key: 'to',
      header: 'Đến',
      cell: (r) =>
        r.current ? (
          <Chip tone="green">Đang dùng</Chip>
        ) : (
          <span className="num text-small">{dateTime(r.effectiveTo)}</span>
        ),
    },
    {
      key: 'old',
      header: 'Giá trước',
      align: 'right',
      cell: (r) => <span className="num">{r.previousListPrice == null ? '—' : money(r.previousListPrice)}</span>,
    },
    { key: 'price', header: 'Giá mới', align: 'right', cell: (r) => <span className="num font-medium">{money(r.listPrice)}</span> },
    {
      key: 'wac',
      header: 'Giá vốn BQ',
      align: 'right',
      cell: (r) => <span className="num">{r.unitCost == null ? '—' : money(r.unitCost)}</span>,
    },
    {
      key: 'markup',
      header: '% lời',
      align: 'right',
      cell: (r) => <span className="num">{num(r.markupPercent)}%</span>,
    },
    {
      key: 'by',
      header: 'Người chốt',
      cell: (r) => r.createdByName ?? '—',
    },
  ];

  const count = (n: number | undefined) => (n === undefined ? '' : ` (${num(n)})`);
  const tabs: { key: DetailTab; label: string }[] = [
    { key: 'lots', label: `Lô hàng${count(lots.length)}` },
    { key: 'prices', label: `Lịch sử giá bán${count(priceHistoryQ.data?.length)}` },
    { key: 'bom', label: `Định mức nguyên liệu${count(bomQuery.data?.lines.length)}` },
  ];

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/products" className="hover:underline">Sản phẩm</Link> / <span className="num">{product.code}</span></>}
        title={product.name}
        subtitle={[product.categoryName, product.isActive ? 'Đang bán' : 'Ngừng bán', product.isPublished ? 'Hiện trên web bán hàng' : 'Ẩn trên web bán hàng'].filter(Boolean).join(' · ')}
        actions={canEditCatalog ? <Button icon={<Pencil size={14} />} onClick={() => setEditing(true)}>Sửa sản phẩm</Button> : undefined}
      />
      <div className="grid items-start gap-4 lg:grid-cols-[minmax(0,1fr)_300px]">
        <div className="min-w-0 space-y-4">
          <Card flush title="Quy cách và giá" actions={canEditCatalog ? <Button icon={<Plus size={14} />} onClick={() => setVariantModal({})}>Thêm quy cách</Button> : undefined}>
            <DataTable columns={columns} rows={product.variants} rowKey={(v) => v.id} emptyText="Sản phẩm chưa có quy cách" />
          </Card>
          <Card flush>
            <Tabs
              label="Lô hàng, giá bán và định mức"
              tabs={tabs}
              value={tab}
              onChange={setTab}
              trailing={
                tab === 'bom' && canEditCatalog && bomQuery.data ? (
                  <Button icon={<Pencil size={14} />} onClick={() => setBomOpen(true)}>{bomLines.length ? 'Sửa định mức' : 'Thiết lập định mức'}</Button>
                ) : undefined
              }
            />
            {tab === 'lots' && <PagedTable key={`lots-${id}`} columns={lotColumns} rows={lots} rowKey={(l) => l.lotId} emptyText="Chưa có lô hàng nào" />}
            {tab === 'prices' && (
              <PagedTable
                key={`prices-${id}`}
                columns={priceHistoryColumns}
                rows={priceHistoryQ.data}
                rowKey={(r) => r.id}
                loading={priceHistoryQ.isLoading}
                error={priceHistoryQ.error}
                onRetry={priceHistoryQ.refetch}
                emptyText="Chưa có lịch sử giá bán"
              />
            )}
            {tab === 'bom' && (
              <DataTable
                columns={bomColumns}
                rows={bomLines}
                rowKey={(line) => line.id}
                loading={bomQuery.isLoading}
                error={bomQuery.error}
                onRetry={bomQuery.refetch}
                emptyText="Chưa có định mức nguyên liệu"
              />
            )}
          </Card>
        </div>
        <Card flush className="overflow-hidden">
          {product.imageUrl ? (
            <img src={product.imageUrl} alt={product.name} className="aspect-[4/3] w-full border-b border-line object-cover" />
          ) : (
            <div className="flex aspect-[4/3] w-full flex-col items-center justify-center gap-2 border-b border-line bg-rowalt text-small text-ink-faint">
              <ImageOff size={22} aria-hidden />
              Chưa có ảnh
            </div>
          )}
          <div className="p-4">
            {product.gallery && product.gallery.length > 0 && (
              <div className="mb-4 flex flex-wrap gap-2">
                {product.gallery.map((url) => (
                  <img key={url} src={url} alt="" loading="lazy" className="h-14 w-14 rounded-sm border border-line object-cover" />
                ))}
              </div>
            )}
            <InfoList
              items={[
                ['Tổng khả dụng', <span className="font-semibold tabular-nums">{num(product.totalStockQty ?? 0)} khay</span>],
                ['Xuất xứ', product.origin || '—'],
              ]}
            />
            {product.description && <Note label="Mô tả">{product.description}</Note>}
            {product.storageNote && <Note label="Bảo quản">{product.storageNote}</Note>}
          </div>
        </Card>
      </div>
      <ProductFormModal open={editing} product={product} onClose={() => setEditing(false)} />
      <VariantFormModal
        open={!!variantModal}
        productId={product.id}
        productActive={product.isActive}
        variant={variantModal?.variant}
        onClose={() => setVariantModal(null)}
      />
      <SellPriceSuggestModal
        open={!!sellPriceVariant}
        variant={sellPriceVariant ?? undefined}
        canApply={canEditCatalog}
        onClose={() => setSellPriceVariant(null)}
      />
      <BomFormModal
        open={bomOpen}
        productId={product.id}
        productCode={product.code}
        bom={bomQuery.data}
        onClose={() => setBomOpen(false)}
      />
    </>
  );
}
