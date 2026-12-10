import { useState } from 'react';
import { ArrowDown, ArrowUp, Pencil, Plus, Trash2 } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { GOODS_GROUPS, goodsGroupMeta, supplierTypeMeta, type SupplierType } from '@/shared/domain/enums';
import { date, num } from '@/shared/lib/format';
import { Button, Card, Chip, ConfirmDialog, DataTable, FilterBar, FilterSelect, PageHeader, Pagination, RowAction, SearchBox, useListParams, type Column } from '@/shared/ui';
import { SupplierFormModal } from '../components/SupplierFormModal';
import { useCanManageSuppliers } from '../permissions';
import { suppliersApi } from '../api';
import { useSuppliers } from '../hooks';
import { useAction } from '@/shared/api/useAction';
import type { SupplierListItem } from '../types';

const TYPES = Object.keys(supplierTypeMeta) as SupplierType[];

export default function SuppliersPage() {
  const list = useListParams(['status', 'type', 'group', 'sort'] as const);
  const newestFirst = list.filters.sort === 'desc';
  const { data, isLoading, error, refetch } = useSuppliers({ q: list.q, page: list.page, status: list.filters.status, type: list.filters.type, group: list.filters.group, sort: list.filters.sort });
  const [form, setForm] = useState<{ supplier?: SupplierListItem } | null>(null);
  const [removing, setRemoving] = useState<SupplierListItem | null>(null);
  const remove = useAction((s: SupplierListItem) => suppliersApi.remove(s.id), {
    success: () => `Đã xóa nhà cung cấp ${removing?.name ?? ''}`,
    onDone: () => setRemoving(null),
  });
  const navigate = useNavigate();
  const canManage = useCanManageSuppliers();

  const allColumns: Column<SupplierListItem>[] = [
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
    {
      key: 'groups', header: 'Nhóm hàng',
      cell: (s) =>
        s.goodsGroups?.length ? (
          <div className="flex flex-wrap gap-1">
            {s.goodsGroups.map((g) => <Chip key={g} tone={goodsGroupMeta[g].tone}>{goodsGroupMeta[g].label}</Chip>)}
          </div>
        ) : (
          <span className="whitespace-nowrap text-small text-ink-faint">Chưa phân nhóm</span>
        ),
    },
    { key: 'contact', header: 'Liên hệ', cell: (s) => <div className="whitespace-nowrap">{s.contactName ?? '—'}{s.phone && <div className="num text-small text-ink-faint">{s.phone}</div>}</div> },
    { key: 'tax', header: 'MST', cell: (s) => <span className="num">{s.taxCode ?? '—'}</span> },
    {
      key: 'receipts',
      header: 'Phiếu nhập',
      align: 'right',
      cell: (s) => (s.receiptCount > 0 ? <Link to={`/receipts?supplierId=${s.id}`} className="num text-primary hover:underline">{num(s.receiptCount)}</Link> : <span className="num text-ink-faint">0</span>),
    },
    { key: 'last', header: 'Nhập gần nhất', cell: (s) => (s.lastReceiptAt ? date(s.lastReceiptAt) : <span className="text-ink-faint">Chưa nhập</span>) },
    { key: 'status', header: 'Trạng thái', cell: (s) => <Chip tone={s.isActive ? 'green' : 'neutral'}>{s.isActive ? 'Đang hợp tác' : 'Ngừng hợp tác'}</Chip> },
    {
      key: 'edit',
      header: '',
      align: 'right',
      cell: (s) => (
        <span className="inline-flex items-center" onClick={(e) => e.stopPropagation()}>
          <RowAction label="Sửa" aria-label={`Sửa ${s.name}`} onClick={() => setForm({ supplier: s })}>
            <Pencil size={15} aria-hidden />
          </RowAction>
          {/* Chỉ xóa được NCC chưa có phiếu nhập nào (kể cả đã hủy); đã có thì dùng "Ngừng hợp tác". */}
          <RowAction
            danger
            label="Xóa"
            aria-label={s.deletable ? `Xóa ${s.name}` : undefined}
            disabledReason={s.deletable ? undefined : 'Nhà cung cấp đã có phiếu nhập. Muốn thôi dùng, hãy chuyển sang “Ngừng hợp tác”.'}
            onClick={() => setRemoving(s)}
          >
            <Trash2 size={15} aria-hidden />
          </RowAction>
        </span>
      ),
    },
  ];

  // Nhân viên kho chỉ xem: ẩn cột Sửa / Xóa.
  const columns = canManage ? allColumns : allColumns.filter((c) => c.key !== 'edit');

  return (
    <>
      <PageHeader
        title="Nhà cung cấp"
        subtitle="Nơi cửa hàng mua nguyên liệu: tàu, chợ, đại lý…"
        actions={canManage ? <Button variant="primary" icon={<Plus size={15} />} onClick={() => setForm({})}>Thêm nhà cung cấp</Button> : undefined}
      />
      <Card flush>
        <FilterBar>
          <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm tên, mã, SĐT, MST, người liên hệ..." />
          <FilterSelect label="Loại" value={list.filters.type} onChange={(v) => list.setFilter('type', v)}>
            {TYPES.map((t) => <option key={t} value={t}>{supplierTypeMeta[t].label}</option>)}
          </FilterSelect>
          <FilterSelect label="Nhóm hàng" value={list.filters.group} onChange={(v) => list.setFilter('group', v)}>
            {GOODS_GROUPS.map((g) => <option key={g} value={g}>{g === 'cold' ? 'Kho lạnh (hải sản)' : `Kho khô: ${goodsGroupMeta[g].label}`}</option>)}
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
          emptyAction={canManage ? <Button onClick={() => setForm({})}>Thêm nhà cung cấp</Button> : undefined}
        />
        {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
      </Card>
      <SupplierFormModal open={!!form} supplier={form?.supplier} onClose={() => setForm(null)} />
      <ConfirmDialog
        open={!!removing}
        title="Xóa nhà cung cấp?"
        message={
          removing && (
            <>
              Xóa hẳn <span className="font-medium text-ink">{removing.name}</span> ({removing.code}) khỏi danh sách. Nhà cung cấp này chưa có phiếu nhập nào nên không ảnh hưởng dữ liệu khác. Xóa rồi thì không khôi phục được.
            </>
          )
        }
        confirmLabel="Xóa nhà cung cấp"
        danger
        loading={remove.isPending}
        onConfirm={() => removing && remove.mutate(removing)}
        onClose={() => setRemoving(null)}
      />
    </>
  );
}
