import { useState } from 'react';
import { ArrowDown, ArrowUp, Pencil, Plus } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { supplierTypeMeta, type SupplierType } from '@/shared/domain/enums';
import { date, num } from '@/shared/lib/format';
import { Button, Card, Chip, DataTable, FilterBar, FilterSelect, IconButton, PageHeader, Pagination, SearchBox, useListParams, type Column } from '@/shared/ui';
import { SupplierFormModal } from '../components/SupplierFormModal';
import { useSuppliers } from '../hooks';
import type { SupplierListItem } from '../types';

const TYPES = Object.keys(supplierTypeMeta) as SupplierType[];

export default function SuppliersPage() {
  const list = useListParams(['status', 'type', 'sort'] as const);
  const newestFirst = list.filters.sort === 'desc';
  const { data, isLoading, error, refetch } = useSuppliers({ q: list.q, page: list.page, status: list.filters.status, type: list.filters.type, sort: list.filters.sort });
  const [form, setForm] = useState<{ supplier?: SupplierListItem } | null>(null);
  const navigate = useNavigate();

  const columns: Column<SupplierListItem>[] = [
    {
      key: 'code',
      header: (
        <button
          type="button"
          className="inline-flex items-center gap-1 uppercase tracking-wide hover:text-ink"
          onClick={() => list.setFilter('sort', newestFirst ? '' : 'desc')}
          title={newestFirst ? 'Đang xếp mã mới nhất trước. Bấm để xếp NCC-001 trước' : 'Đang xếp NCC-001 trước. Bấm để xếp mã mới nhất trước'}
          aria-label={newestFirst ? 'Mã, mới nhất trước. Bấm để xếp mã nhỏ nhất trước' : 'Mã, nhỏ nhất trước. Bấm để xếp mã mới nhất trước'}
        >
          Mã {newestFirst ? <ArrowDown size={13} aria-hidden /> : <ArrowUp size={13} aria-hidden />}
        </button>
      ),
      cell: (s) => <span className="num whitespace-nowrap">{s.code}</span> },
    {
      key: 'name',
      header: 'Nhà cung cấp',
      cell: (s) => (
        <div className="min-w-[180px]">
          <Link to={`/suppliers/${s.id}`} className="font-medium text-ink">{s.name}</Link>
          {s.address && <div className="line-clamp-2 text-small leading-5 text-ink-muted">{s.address}</div>}
        </div>
      ),
    },
    { key: 'type', header: 'Loại', cell: (s) => <Chip tone={supplierTypeMeta[s.supplierType]?.tone ?? 'neutral'}>{supplierTypeMeta[s.supplierType]?.label ?? 'Khác'}</Chip> },
    { key: 'contact', header: 'Liên hệ', cell: (s) => <div className="whitespace-nowrap">{s.contactName ?? '—'}{s.phone && <div className="num text-small text-ink-faint">{s.phone}</div>}</div> },
    { key: 'tax', header: 'MST', hideOnMobile: true, cell: (s) => <span className="num">{s.taxCode ?? '—'}</span> },
    {
      key: 'receipts',
      header: 'Phiếu nhập',
      align: 'right',
      cell: (s) => (s.receiptCount > 0 ? <Link to={`/receipts?supplierId=${s.id}`} className="num text-primary hover:underline">{num(s.receiptCount)}</Link> : <span className="num text-ink-faint">0</span>),
    },
    { key: 'last', header: 'Nhập gần nhất', hideOnMobile: true, cell: (s) => (s.lastReceiptAt ? date(s.lastReceiptAt) : <span className="text-ink-faint">Chưa nhập</span>) },
    { key: 'status', header: 'Trạng thái', cell: (s) => <Chip tone={s.isActive ? 'green' : 'neutral'}>{s.isActive ? 'Đang hợp tác' : 'Ngừng hợp tác'}</Chip> },
    { key: 'edit', header: '', align: 'right', cell: (s) => <IconButton label={`Sửa ${s.name}`} onClick={() => setForm({ supplier: s })}><Pencil size={14} /></IconButton> },
  ];

  return (
    <>
      <PageHeader
        title="Nhà cung cấp"
        subtitle="Nơi cửa hàng mua nguyên liệu: tàu, chợ, đại lý…"
        actions={<Button variant="primary" icon={<Plus size={15} />} onClick={() => setForm({})}>Thêm nhà cung cấp</Button>}
      />
      <Card flush>
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm tên, mã, SĐT, MST, người liên hệ..." />
          <FilterSelect label="Loại" value={list.filters.type} onChange={(v) => list.setFilter('type', v)}>
            {TYPES.map((t) => <option key={t} value={t}>{supplierTypeMeta[t].label}</option>)}
          </FilterSelect>
          <FilterSelect label="Trạng thái" value={list.filters.status} onChange={(v) => list.setFilter('status', v)}>
            <option value="active">Đang hợp tác</option>
            <option value="inactive">Ngừng hợp tác</option>
          </FilterSelect>
        </FilterBar>
        <DataTable
          columns={columns}
          rows={data?.items}
          rowKey={(s) => s.id}
          onRowClick={(s) => navigate(`/suppliers/${s.id}`)}
          loading={isLoading}
          error={error}
          onRetry={refetch}
          emptyText="Không có nhà cung cấp phù hợp"
          emptyAction={<Button onClick={() => setForm({})}>Thêm nhà cung cấp</Button>}
        />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
      <SupplierFormModal open={!!form} supplier={form?.supplier} onClose={() => setForm(null)} />
    </>
  );
}
