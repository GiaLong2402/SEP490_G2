import { useEffect, useRef, useState } from 'react';
import { ArrowDown, ArrowUp, Lightbulb, ChevronDown, ChevronUp, Layers, Lock, PackageCheck, Pencil, Plus, Trash2, X, XCircle } from 'lucide-react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { ALLOW_PAST_DUE_DATE, EXPECTED_DATE_LEAD_DAYS, SupplierFormModal, useCanManageSuppliers, SupplierPicker, buildPickerSuggestions, goodsGroupLabel, materialGoodsGroup, suppliersApi, useSupplierOptions, useSupplierSuggestionsFor, type SupplierSuggestionList } from '@/features/suppliers';
import { useQueryClient } from '@tanstack/react-query';
import { useRawZones } from '@/features/warehouses';
import { useAction } from '@/shared/api/useAction';
import { receiptStatusMeta, receiptTypeLabels } from '@/shared/domain/enums';
import { dateTimeFull, money, num, todayISO } from '@/shared/lib/format';
import { isPieceUnit } from '@/shared/lib/units';
import { Button, Card, Chip, DataTable, DateInput, Field, FilterBar, FilterSelect, IconButton, InfoTip, Input, Modal, PageHeader, Pagination, RowAction, SearchBox, Select, StatusChip, Tabs, enumOptions, useListParams, type Column } from '@/shared/ui';
import { useToast } from '@/shared/ui/Toast';
import { receiptsApi } from '../api';
import { CancelReceiptModal } from '../components/CancelReceiptModal';
import { DeliveryInfo, deliveryFilterLabels } from '../components/DeliveryInfo';
import { RawMaterialFormModal } from '../components/RawMaterialFormModal';
import { RawMaterialLotsModal } from '../components/RawMaterialLotsModal';
import { FinishedReceiptCompleteModal } from '../components/FinishedReceiptCompleteModal';
import { RawReceiptCompleteModal } from '../components/RawReceiptCompleteModal';
import { useRawMaterials, useReceipts, useReceivingRules, useUnitLabel } from '../hooks';
import { useCanCancelReceipt } from '../permissions';
import type { RawMaterial, ReceiptListItem } from '../types';

/** Một dòng nguyên liệu trong khung nguồn hàng. */
interface RawLine { key: number; rawMaterialId: string; qty: string }
/** Một khung = một nhà cung cấp + một ngày hẹn giao = một phiếu nhập khi lưu. */
interface SourceGroup { key: number; supplierId: string; expectedDate: string; lines: RawLine[] }
let rowKey = 1;
const rawLine = (): RawLine => ({ key: rowKey++, rawMaterialId: '', qty: '' });
const sourceGroup = (lines: RawLine[] = [rawLine()], supplierId = ''): SourceGroup => ({ key: rowKey++, supplierId, expectedDate: '', lines });
/** Màu riêng cho từng khung nhà cung cấp (vạch bên trái + số thứ tự) để nhiều khung vẫn dễ phân biệt. */
const GROUP_ACCENTS = [
  { bar: 'border-l-primary', badge: 'bg-primary text-white', head: 'bg-primary-soft/60' },
  { bar: 'border-l-blue-fg', badge: 'bg-blue-fg text-white', head: 'bg-blue-bg/60' },
  { bar: 'border-l-amber-fg', badge: 'bg-amber-fg text-white', head: 'bg-amber-bg/60' },
  { bar: 'border-l-green-fg', badge: 'bg-green-fg text-white', head: 'bg-green-bg/60' },
];
/**
 * Mở từ lệnh sản xuất: mỗi nguyên liệu vào khung của nhà cung cấp đứng đầu gợi ý (đã đủ dữ liệu); món chưa có
 * gợi ý gom vào một khung "chưa chọn NCC" ở cuối để người dùng tự chọn.
 */
function groupBySuggestion(lines: RawLine[], suggestions: Map<number, SupplierSuggestionList>): SourceGroup[] {
  const bySupplier = new Map<string, RawLine[]>();
  const unassigned: RawLine[] = [];
  for (const line of lines) {
    const best = suggestions.get(Number(line.rawMaterialId))?.items.find((s) => s.status === 'ranked');
    if (best) bySupplier.set(String(best.supplierId), [...(bySupplier.get(String(best.supplierId)) ?? []), line]);
    else unassigned.push(line);
  }
  const result = [...bySupplier.entries()].map(([supplierId, ls]) => sourceGroup(ls, supplierId));
  if (unassigned.length) result.push(sourceGroup(unassigned));
  return result.length ? result : [sourceGroup()];
}
/**
 * Lọc ô số lượng khi gõ: đồ đếm cái (túi, khay…) chỉ giữ chữ số; còn lại cho số thập phân
 * (phẩy đổi thành chấm, chỉ một dấu chấm). Không nhận chữ, dấu âm.
 */
const cleanQty = (raw: string, piece: boolean) =>
  piece
    ? raw.replace(/[.,].*$/, '').replace(/\D/g, '')
    : raw.replace(/,/g, '.').replace(/[^\d.]/g, '').replace(/(\..*)\./g, '$1');
/** Hàng thành phẩm có dạng "SKU · mã lô" → tách để hiện mã lô ở dòng dưới, thẳng với SKU. */
const splitItem = (name: string) => {
  const [main, ...rest] = name.split(' · ');
  return { main, lot: rest.join(' · ') || null };
};

export default function ReceiptsPage() {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  /** Mở từ lệnh sản xuất: lưu phiếu xong quay lại lệnh. */
  const [returnTo, setReturnTo] = useState<string | null>(null);
  const [tab, setTab] = useState<'receipts' | 'raw'>('receipts');
  const list = useListParams(['receiptType', 'status', 'sort', 'supplierId', 'delivery'] as const);
  const codeAsc = list.filters.sort === 'asc';
  const [rawQ, setRawQ] = useState('');
  const [rawStatus, setRawStatus] = useState('');
  /** Lọc theo khu cất (Khu lạnh / Khu khô) — mở từ màn Kho và vị trí: /receipts?tab=raw&zone=<id>. */
  const [rawZone, setRawZone] = useState('');
  const rawZones = useRawZones().data ?? [];
  const { data, isLoading, error, refetch } = useReceipts({ q: list.q, page: list.page, receiptType: list.filters.receiptType, status: list.filters.status, sort: list.filters.sort, supplierId: Number(list.filters.supplierId) || undefined, delivery: list.filters.delivery || undefined });
  const supplierOptions = useSupplierOptions().data ?? [];
  const raw = useRawMaterials(
    {
      q: rawQ,
      activeOnly: rawStatus === 'active' ? true : rawStatus === 'inactive' ? false : undefined,
      lowStock: rawStatus === 'low' ? true : undefined,
      storageLocationId: rawZone ? Number(rawZone) : undefined,
    },
    tab === 'raw',
  );
  /** Full active catalog for receipt lines (not affected by raw-tab filters). */
  const rawCatalog = useRawMaterials({ activeOnly: true });
  const unitLabel = useUnitLabel();
  const maxLateDays = useReceivingRules().data?.maxLateDays;

  const [open, setOpen] = useState(false);
  const [groups, setGroups] = useState<SourceGroup[]>([sourceGroup()]);
  /** Khung vừa thêm: cuộn tới và tô sáng một lúc cho dễ thấy. */
  const [freshGroup, setFreshGroup] = useState<number | null>(null);
  const groupRefs = useRef(new Map<number, HTMLLIElement>());
  useEffect(() => {
    if (freshGroup === null) return;
    groupRefs.current.get(freshGroup)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    const timer = window.setTimeout(() => setFreshGroup(null), 1600);
    return () => window.clearTimeout(timer);
  }, [freshGroup]);
  const queryClient = useQueryClient();
  /** Gợi ý NCC của mọi nguyên liệu đang có trên form (cho ô chọn NCC của từng khung). */
  const materialIds = [...new Set(groups.flatMap((g) => g.lines.map((l) => Number(l.rawMaterialId)).filter((id) => id > 0)))];
  const suggestionsByMaterial = useSupplierSuggestionsFor(open ? materialIds : []);
  /** Chỉ có khi mở form từ màn Lệnh sản xuất (thiếu nguyên liệu): phiếu gắn cố định với lệnh đó, không sửa. */
  const [forOrder, setForOrder] = useState<{ id: number; code: string } | null>(null);
  /** Chỉ có khi Chủ bấm "Lập phiếu bù" ở chi tiết phiếu: phiếu mới ghi là bù cho phiếu đó. */
  const [compensates, setCompensates] = useState<{ id: number; code: string } | null>(null);
  /** Khung đang bấm "Thêm nhà cung cấp mới" (tạo xong tự điền vào khung đó) + tên vừa gõ để điền sẵn. */
  const [supplierFormFor, setSupplierFormFor] = useState<{ key: number; name?: string } | null>(null);
  // Nhân viên kho chỉ chọn nhà cung cấp có sẵn; thêm mới là việc của Chủ cửa hàng / Quản trị viên.
  const canManageSuppliers = useCanManageSuppliers();
  const canCancel = useCanCancelReceipt();
  const [touched, setTouched] = useState(false);
  /** Khung đang mở "Chi tiết" của dòng gợi ý nhà cung cấp. */
  const [tipOpen, setTipOpen] = useState<Set<number>>(() => new Set());
  /** Ô đã gõ / rời khỏi → hiện lỗi ngay ô đó, không chờ bấm lưu. */
  const [seen, setSeen] = useState<Set<string>>(() => new Set());
  const see = (id: string) => setSeen((prev) => (prev.has(id) ? prev : new Set(prev).add(id)));
  const showErr = (id: string) => touched || seen.has(id);
  const [materialForm, setMaterialForm] = useState<{ material?: RawMaterial; fromReceipt?: boolean } | null>(null);
  const [completing, setCompleting] = useState<ReceiptListItem | null>(null);
  const [completingFinished, setCompletingFinished] = useState<ReceiptListItem | null>(null);
  const [cancelling, setCancelling] = useState<ReceiptListItem | null>(null);
  const [lotsOf, setLotsOf] = useState<RawMaterial | null>(null);
  const [focusLotId, setFocusLotId] = useState<number | null>(null);
  /** Chờ danh sách nguyên liệu tải xong rồi mới mở popup lô (link từ màn Phê duyệt). */
  const [openLots, setOpenLots] = useState<{ materialId: number; lotId: number | null } | null>(null);
  useEffect(() => {
    if (!openLots || !raw.data) return;
    const material = raw.data.find((m) => m.id === openLots.materialId);
    if (!material && raw.isFetching) return;
    if (material) {
      setLotsOf(material);
      setFocusLotId(openLots.lotId);
    }
    setOpenLots(null);
  }, [openLots, raw.data, raw.isFetching]);
  /** Highlight phiếu khi nhảy từ Nhật ký (?id= / ?q= mã PN). */
  const [focusCode, setFocusCode] = useState<string | null>(params.get('q') || null);

  const openForm = () => {
    setReturnTo(null);
    setForOrder(null);
    setCompensates(null);
    setGroups([sourceGroup()]);
    setTouched(false);
    setSeen(new Set());
    setOpen(true);
  };
  useEffect(() => {
    if (params.get('tab') === 'raw' && !params.get('new')) {
      setTab('raw');
      setRawZone(params.get('zone') ?? '');
      // Từ chuông nguyên liệu sắp hết: /receipts?tab=raw&q=<mã nguyên liệu>.
      setRawQ(params.get('q') ?? '');
      setRawStatus('');
      // Từ việc duyệt bỏ lô: &material=<id>&lot=<id> → mở sẵn danh sách lô, tô sáng lô đó.
      const materialId = Number(params.get('material'));
      if (materialId > 0) setOpenLots({ materialId, lotId: Number(params.get('lot')) || null });
      setParams({}, { replace: true });
      return;
    }
    if (params.get('new')) {
      openForm();
      // Điền sẵn từ lệnh sản xuất thiếu nguyên liệu: ?new=raw&lines=<rawMaterialId>:<qty>,...&forOrderId=<id>&forOrder=<mã lệnh>&returnTo=...
      // Nhà cung cấp để người dùng tự chọn; lệnh sản xuất hiện cố định ở đầu phiếu.
      if (params.get('new') === 'raw') {
        const lines = (params.get('lines') ?? '')
          .split(',')
          .map((x) => x.split(':'))
          .filter(([id, qty]) => Number(id) > 0 && Number(qty) > 0)
          .map(([id, qty]) => ({ ...rawLine(), rawMaterialId: id, qty: String(Number(qty)) }));
        setGroups([sourceGroup(lines.length ? lines : [rawLine()])]);
        // Tự xếp từng món vào khung NCC đứng đầu gợi ý; lỗi tải gợi ý thì giữ một khung để người dùng tự chọn.
        if (lines.length) {
          void Promise.all(
            lines.map((l) =>
              queryClient
                .fetchQuery({ queryKey: ['supplier-suggestions', Number(l.rawMaterialId)], queryFn: ({ signal }) => suppliersApi.suggestions(Number(l.rawMaterialId), signal), staleTime: 60_000 })
                .catch(() => null),
            ),
          ).then((results) => {
            const map = new Map<number, SupplierSuggestionList>();
            results.forEach((r) => r && map.set(r.rawMaterialId, r));
            setGroups(groupBySuggestion(lines, map));
          });
        }
        const orderId = Number(params.get('forOrderId'));
        const orderCode = params.get('forOrder')?.trim();
        setForOrder(orderId > 0 && orderCode ? { id: orderId, code: orderCode } : null);
        const originalId = Number(params.get('compensatesId'));
        const originalCode = params.get('compensates')?.trim();
        setCompensates(originalId > 0 && originalCode ? { id: originalId, code: originalCode } : null);
        const back = params.get('returnTo');
        setReturnTo(back && back.startsWith('/') ? back : null);
      }
      setParams({}, { replace: true });
      return;
    }

    // Từ Nhật ký: /receipts?id=62 → resolve mã PN-… rồi lọc đúng phiếu.
    const focusId = Number(params.get('id'));
    if (!Number.isFinite(focusId) || focusId <= 0) return;
    let cancelled = false;
    receiptsApi
      .get(focusId)
      .then((r) => {
        if (cancelled) return;
        setFocusCode(r.code);
        setTab('receipts');
        list.setQ(r.code);
        setParams(
          (prev) => {
            const next = new URLSearchParams(prev);
            next.delete('id');
            next.set('q', r.code);
            return next;
          },
          { replace: true },
        );
      })
      .catch(() => {
        if (cancelled) return;
        setParams(
          (prev) => {
            const next = new URLSearchParams(prev);
            next.delete('id');
            return next;
          },
          { replace: true },
        );
      });
    return () => {
      cancelled = true;
    };
  }, [params]); // eslint-disable-line react-hooks/exhaustive-deps


  /** Hai khung cùng nhà cung cấp → báo, vì cùng nơi thì nên chung một phiếu. */
  const duplicateSource = (g: SourceGroup, gi: number) =>
    !!g.supplierId && groups.some((x, j) => j < gi && x.supplierId === g.supplierId);
  /** Món trong khung mà nhà cung cấp đang chọn không được đánh dấu bán đúng nhóm hàng → chặn lưu. */
  const offGroupOf = (g: SourceGroup) => {
    const chosen = supplierOptions.find((x) => String(x.id) === g.supplierId);
    if (!chosen) return [];
    return g.lines
      .map((l) => rawCatalog.data?.find((m) => String(m.id) === l.rawMaterialId))
      .filter((m): m is RawMaterial => !!m)
      .map((m) => ({ m, group: materialGoodsGroup(m) }))
      .filter((x) => x.group && !chosen.goodsGroups?.includes(x.group));
  };
  const lineErrors = (line: RawLine, duplicate: boolean) => {
    const material = rawCatalog.data?.find((m) => String(m.id) === line.rawMaterialId);
    const qty = Number(line.qty);
    let qtyErr: string | undefined;
    if (!(qty > 0)) qtyErr = 'Số lượng lớn hơn 0';
    else if (material && isPieceUnit(material.unit) && !Number.isInteger(qty)) {
      qtyErr = 'Đơn vị đếm cái — nhập số nguyên (không thập phân)';
    }
    return {
      material: !(Number(line.rawMaterialId) > 0) ? 'Chọn nguyên liệu' : duplicate ? 'Nguyên liệu này đã có ở trên - gộp số lượng vào một dòng.' : undefined,
      qty: qtyErr,
    };
  };
  const groupsValid = groups.every(
    (g, gi) =>
      !!g.supplierId &&
      !!g.expectedDate &&
      (ALLOW_PAST_DUE_DATE || g.expectedDate >= todayISO()) &&
      !duplicateSource(g, gi) &&
      offGroupOf(g).length === 0 &&
      new Set(g.lines.map((l) => l.rawMaterialId)).size === g.lines.length &&
      g.lines.every((l) => {
        const e = lineErrors(l, false);
        return !e.material && !e.qty;
      }),
  );


  const toast = useToast();
  const [saving, setSaving] = useState(false);
  const create = useAction((g: SourceGroup) =>
    receiptsApi.create({
      receiptType: 'raw',
      supplierId: Number(g.supplierId),
      forProductionOrderId: forOrder?.id ?? null,
      compensatesReceiptId: compensates?.id ?? null,
      note: null,
      finishedLines: undefined,
      rawLines: g.lines.map((l) => ({ rawMaterialId: Number(l.rawMaterialId), qty: Number(l.qty) })),
      expectedDate: g.expectedDate || null,
    }),
  );

  /** Mỗi khung nguồn hàng một phiếu. Lỗi giữa chừng: khung đã tạo phiếu được bỏ khỏi form, chỉ giữ khung chưa lưu (bấm lại không tạo trùng). */
  async function saveReceipts() {
    setSaving(true);
    const done: string[] = [];
    try {
      for (const g of groups) {
        const r = await create.mutateAsync(g);
        done.push(`${r.code} (${r.supplierName})`);
        setGroups((prev) => prev.filter((x) => x.key !== g.key));
      }
    } catch {
      // useAction đã báo lỗi; báo thêm phần đã tạo xong (nếu có)
      if (done.length) toast.success(`Đã tạo ${done.join(', ')}. Các nhà cung cấp còn lại chưa lưu được, bấm "Lưu phiếu chờ nhập" để thử lại.`);
      setSaving(false);
      return;
    }
    setSaving(false);
    toast.success(
      done.length === 1
        ? `Đã tạo phiếu ${done[0]} - chờ nhập kho (chưa cộng tồn)`
        : `Đã tạo ${done.length} phiếu chờ nhập: ${done.join(', ')}`,
    );
    setOpen(false);
    if (returnTo) navigate(returnTo);
  }

  /** Phiếu nhiều mặt hàng: mặc định hiện 4 dòng, bấm "Xem thêm" để mở hết, "Thu gọn" để ẩn lại. */
  const ITEMS_PREVIEW = 4;
  const [expandedReceipts, setExpandedReceipts] = useState<Set<string>>(new Set());
  const isExpanded = (r: ReceiptListItem) => expandedReceipts.has(String(r.id));
  const toggleItems = (r: ReceiptListItem) =>
    setExpandedReceipts((prev) => {
      const next = new Set(prev);
      if (!next.delete(String(r.id))) next.add(String(r.id));
      return next;
    });
  const shownItems = (r: ReceiptListItem) => (isExpanded(r) ? r.items : r.items.slice(0, ITEMS_PREVIEW));
  const moreItems = (r: ReceiptListItem) => Math.max(0, r.items.length - ITEMS_PREVIEW);
  const columns: Column<ReceiptListItem>[] = [
    {
      key: 'code',
      header: (
        <button
          type="button"
          className="inline-flex items-center gap-1 uppercase tracking-wide hover:text-ink"
          onClick={() => list.setFilter('sort', codeAsc ? '' : 'asc')}
          title={codeAsc ? 'Đang xếp mã tăng dần - bấm để xếp giảm dần' : 'Đang xếp mã giảm dần - bấm để xếp tăng dần'}
          aria-label={codeAsc ? 'Mã phiếu, tăng dần. Bấm để xếp giảm dần' : 'Mã phiếu, giảm dần. Bấm để xếp tăng dần'}
        >
          Mã phiếu {codeAsc ? <ArrowUp size={13} /> : <ArrowDown size={13} />}
        </button>
      ),
      // Không in đậm; nổi bằng màu chủ đạo + phông số.
      cell: (r) => (
        <Link
          to={`/receipts/${r.id}`}
          className={`num text-body text-primary hover:underline ${
            focusCode && r.code === focusCode ? 'rounded bg-primary-soft px-1.5 py-0.5 ring-1 ring-primary/30' : ''
          }`}
        >
          {r.code}
        </Link>
      ),
    },
    { key: 'type', header: 'Loại', cell: (r) => <Chip tone={r.receiptType === 'raw' ? 'amber' : 'blue'}>{receiptTypeLabels[r.receiptType]}</Chip> },
    {
      key: 'source',
      header: 'Nhà cung cấp',
      cell: (r) => (
        <div className="min-w-[120px] max-w-[220px]">
          <div className="leading-5 text-ink">{r.supplierName || r.source?.trim() || '-'}</div>
          {r.receiptType === 'finished' && <div className="text-small leading-5 text-ink-faint">Tự sản xuất</div>}
          {r.forProductionOrderCode && <div className="text-small leading-5 text-ink-faint">Cho lệnh {r.forProductionOrderCode}</div>}
        </div>
      ),
    },
    {
      key: 'items', header: 'Hàng nhập',
      cell: (r) => (
        <div className="min-w-[200px] space-y-1.5 py-1.5">
          {shownItems(r).map((i, idx) => {
            const { main, lot } = splitItem(i.name);
            return (
              <div key={idx} title={i.name}>
                <div className="truncate leading-5 text-ink">{main}</div>
                {lot && <div className="truncate text-small leading-5 text-ink-faint">{lot}</div>}
              </div>
            );
          })}
          {moreItems(r) > 0 && (
            <button
              type="button"
              aria-expanded={isExpanded(r)}
              onClick={(e) => {
                e.stopPropagation();
                toggleItems(r);
              }}
              className="inline-flex items-center gap-1 text-small leading-5 font-medium text-primary hover:underline"
            >
              {isExpanded(r) ? <><ChevronUp size={13} aria-hidden />Thu gọn</> : <><ChevronDown size={13} aria-hidden />Xem thêm {moreItems(r)} mặt hàng</>}
            </button>
          )}
        </div>
      ),
    },
    {
      // Cột riêng; mỗi khối cao bằng khối tên hàng bên trái → số lượng thẳng hàng với tên và thẳng cột giữa các phiếu.
      key: 'qty', header: 'Số lượng', align: 'right',
      cell: (r) => (
        <div className="space-y-1.5 py-1.5">
          {shownItems(r).map((i, idx) => (
            <div key={idx}>
              <div className="whitespace-nowrap leading-5 tabular-nums text-ink">
                {num(i.qty)} <span className="text-ink-muted">{unitLabel(i.unit)}</span>
              </div>
              {splitItem(i.name).lot && <div className="text-small leading-5" aria-hidden>&nbsp;</div>}
            </div>
          ))}
          {moreItems(r) > 0 && <div className="text-small leading-5" aria-hidden>&nbsp;</div>}
        </div>
      ),
    },
    {
      key: 'amount', header: 'Tiền nhập', align: 'right',
      cell: (r) => (r.totalAmount !== null ? <span className="whitespace-nowrap font-medium tabular-nums text-ink">{money(r.totalAmount)}</span> : <span className="text-ink-faint">-</span>),
    },
    {
      key: 'status', header: 'Trạng thái',
      cell: (r) => (
        <div className="whitespace-nowrap">
          <StatusChip
            meta={receiptStatusMeta}
            value={r.status && r.status in receiptStatusMeta ? r.status : 'completed'}
          />
          <DeliveryInfo receipt={r} />
        </div>
      ),
    },
    {
      key: 'at', header: 'Cập nhật',
      cell: (r) => {
        const closed = r.status !== 'pending';
        const steps: { verb: string; who: string | null; at: string | null }[] = [];
        // Phiếu thành phẩm do lệnh sản xuất sinh ra: nhập xong chỉ hiện người nhập.
        if (!closed || r.receiptType === 'raw') {
          // Phiếu nhập trước 14/12/2026 bị ghi đè giờ tạo bằng giờ nhập kho → không hiện giờ tạo sai.
          steps.push({ verb: 'Tạo bởi', who: r.receiverName, at: closed && r.receivedAt === r.completedAt ? null : r.receivedAt });
        }
        if (closed) {
          steps.push({ verb: r.status === 'cancelled' ? 'Hủy bởi' : 'Nhập bởi', who: r.completerName ?? (r.receiptType === 'raw' ? null : r.receiverName), at: r.completedAt ?? (r.receiptType === 'raw' ? null : r.receivedAt) });
        }
        return (
          <div className="space-y-1 whitespace-nowrap">
            {steps.map((s) => (
              <div key={s.verb}>
                <div className="leading-5 text-ink"><span className="text-ink-muted">{s.verb}</span> {s.who ?? '-'}</div>
                {s.at && <div className="text-small leading-5 tabular-nums text-ink-faint">{dateTimeFull(s.at)}</div>}
              </div>
            ))}
          </div>
        );
      },
    },
    {
      key: 'actions', header: '', align: 'right',
      cell: (r) =>
        r.status === 'pending' && r.completionPending ? (
          <Link to={`/receipts/${r.id}`} title="Mở phiếu để xem và duyệt nhập kho">
            <Chip tone="amber">Chờ Chủ duyệt nhập kho</Chip>
          </Link>
        ) : r.status === 'pending' ? (
          <div className="flex justify-end gap-1">
            <RowAction primary label="Nhập kho" aria-label={`Nhập kho phiếu ${r.code}`} onClick={() => (r.receiptType === 'raw' ? setCompleting(r) : setCompletingFinished(r))}>
              <PackageCheck size={15} aria-hidden />
            </RowAction>
            {canCancel(r) && (
              <RowAction danger label="Hủy phiếu" aria-label={`Hủy phiếu ${r.code}`} onClick={() => setCancelling(r)}>
                <XCircle size={15} aria-hidden />
              </RowAction>
            )}
          </div>
        ) : null,
    },
  ];
  const rawColumns: Column<RawMaterial>[] = [
    { key: 'code', header: 'Mã', cell: (m) => <span className="num">{m.code}</span> },
    { key: 'name', header: 'Nguyên liệu', cell: (m) => <span className="font-medium">{m.name}</span> },
    { key: 'zone', header: 'Khu', cell: (m) => (m.storageLocationId ? <Chip tone={m.storageLocationCode?.toUpperCase().startsWith('LANH') ? 'blue' : undefined}>{m.storageLocationName ?? m.storageLocationCode}</Chip> : <span className="text-ink-faint">Chưa gắn khu</span>) },
    { key: 'qty', header: 'Tồn', align: 'right', cell: (m) => <span className="num">{num(m.qtyOnHand)} {unitLabel(m.unit)}</span> },
    { key: 'reorder', header: 'Mức đặt lại', align: 'right', cell: (m) => <span className="num">{num(m.reorderLevel)} {unitLabel(m.unit)}</span> },
    { key: 'status', header: 'Tình trạng', cell: (m) => (!m.isActive ? <Chip>Ngừng dùng</Chip> : m.reorderLevel !== null && m.qtyOnHand < m.reorderLevel ? <Chip tone="red">Cần đặt thêm</Chip> : <Chip tone="green">Đủ dùng</Chip>) },
    {
      key: 'edit', header: '', align: 'right',
      cell: (m) => (
        <div className="flex justify-end gap-1">
          <RowAction label="Xem lô" aria-label={`Lô của ${m.name}`} onClick={() => { setFocusLotId(null); setLotsOf(m); }}><Layers size={15} aria-hidden /></RowAction>
          <RowAction label="Sửa" aria-label={`Sửa ${m.name}`} onClick={() => setMaterialForm({ material: m })}><Pencil size={15} aria-hidden /></RowAction>
        </div>
      ),
    },
  ];

  const receiptTabs = [
    { key: 'receipts' as const, label: 'Phiếu nhập' },
    { key: 'raw' as const, label: 'Tồn nguyên liệu' },
  ];

  return (
    <>
      <PageHeader
        title="Nhập kho"
        subtitle="Nhập nguyên liệu từ ngoài; thành phẩm chỉ nhập qua lệnh sản xuất"
        actions={
          <>
            {tab === 'raw' && <Button icon={<Plus size={15} />} onClick={() => setMaterialForm({})}>Thêm nguyên liệu</Button>}
            <Button variant="primary" icon={<Plus size={15} />} onClick={openForm}>Tạo phiếu nhập nguyên liệu</Button>
          </>
        }
      />
      {/* relative: chữ ẩn của biểu tượng (i) trong bảng (sr-only, position absolute) bám theo khung này thay vì body,
          nên không kéo dài cả cửa sổ → không hiện thanh cuộn thứ 2 của trình duyệt. */}
      <Card flush className="relative">
        {/* Hàng tab dư 1px (nút tab -mb-px) làm hiện thêm thanh cuộn dọc nhỏ: chừa 1px để vừa khít. */}
        <div className="[&_[role=tablist]]:pb-px">
          <Tabs label="Nhập kho" value={tab} onChange={setTab} tabs={receiptTabs} />
        </div>
        {tab === 'receipts' ? (
          <>
            <FilterBar>
              <SearchBox value={list.q} onChange={list.setQ} placeholder="Tìm mã phiếu, nhà cung cấp, mã lệnh..." />
              <FilterSelect label="Loại" value={list.filters.receiptType} onChange={(v) => list.setFilter('receiptType', v)}>{enumOptions(receiptTypeLabels)}</FilterSelect>
              <FilterSelect label="Trạng thái" value={list.filters.status} onChange={(v) => list.setFilter('status', v)}>{enumOptions(receiptStatusMeta)}</FilterSelect>
              <FilterSelect label="Nhà cung cấp" value={list.filters.supplierId} onChange={(v) => list.setFilter('supplierId', v)}>
                {supplierOptions.map((s) => <option key={s.id} value={s.id}>{s.name}{s.isActive ? '' : ' (ngừng hợp tác)'}</option>)}
              </FilterSelect>
              <FilterSelect label="Giao hàng" value={list.filters.delivery} onChange={(v) => list.setFilter('delivery', v)}>{enumOptions(deliveryFilterLabels)}</FilterSelect>
            </FilterBar>
            <DataTable columns={columns} rows={data?.items} rowKey={(r) => r.id} onRowClick={(r) => navigate(`/receipts/${r.id}`)} loading={isLoading} error={error} onRetry={refetch} emptyText="Chưa có phiếu nhập" />
            {data && <Pagination page={data.page} pageSize={data.pageSize} total={data.total} onChange={list.setPage} />}
          </>
        ) : (
          <>
            <FilterBar>
              <SearchBox value={rawQ} onChange={setRawQ} placeholder="Tìm mã, tên nguyên liệu..." />
              <FilterSelect label="Tình trạng" value={rawStatus} onChange={setRawStatus}>
                <option value="active">Đang dùng</option>
                <option value="inactive">Ngừng dùng</option>
                <option value="low">Cần đặt thêm</option>
              </FilterSelect>
              <FilterSelect label="Khu" value={rawZone} onChange={setRawZone}>
                {rawZones.map((z) => <option key={z.id} value={z.id}>{z.zone ?? z.code}</option>)}
              </FilterSelect>
            </FilterBar>
            <DataTable columns={rawColumns} rows={raw.data} rowKey={(m) => m.id} loading={raw.isLoading} error={raw.error} onRetry={raw.refetch} emptyText="Chưa có nguyên liệu" />
          </>
        )}
      </Card>

      <Modal
        open={open}
        title="Tạo phiếu nhập nguyên liệu"
        width="xl"
        onClose={() => setOpen(false)}
        onSubmit={() => {
          setTouched(true);
          if (groupsValid && !saving) void saveReceipts();
        }}
        footer={<><Button onClick={() => setOpen(false)} disabled={saving}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={saving}>{groups.length > 1 ? `Lưu ${groups.length} phiếu chờ nhập` : 'Lưu phiếu chờ nhập'}</Button></>}
      >
        {compensates && (
          <div className="mb-3 flex flex-wrap items-center gap-2 rounded-md border border-line bg-rowalt px-3 py-2 text-small text-ink-muted">
            <Lock size={13} aria-hidden className="shrink-0 text-ink-faint" />
            Bù phần thiếu của phiếu <span className="num font-medium text-ink">{compensates.code}</span>
          </div>
        )}
        {forOrder ? (
          <div className="mb-3 flex flex-wrap items-center gap-2 rounded-md border border-line bg-rowalt px-3 py-2 text-small text-ink-muted">
            <Lock size={13} aria-hidden className="shrink-0 text-ink-faint" />
            Nhập cho lệnh sản xuất <span className="num font-medium text-ink">{forOrder.code}</span>
            <span className="text-ink-faint">· mỗi nguyên liệu đã tự xếp vào nhà cung cấp đứng đầu gợi ý, bạn đổi được.</span>
          </div>
        ) : null}
        <p className="text-small text-ink-muted">Chọn nguyên liệu và số lượng trước để hệ thống gợi ý nhà cung cấp phù hợp, rồi chọn ngày hẹn giao. Mỗi khung thành một phiếu chờ nhập.</p>
        <ul className="mt-3 space-y-4">
          {groups.map((g, gi) => {
            const patchGroup = (p: Partial<SourceGroup>) => setGroups(groups.map((x) => (x.key === g.key ? { ...x, ...p } : x)));
            const offGroup = offGroupOf(g);
            const offGroupNames = [...new Set(offGroup.map((x) => (x.group === 'cold' ? 'hải sản' : goodsGroupLabel(x.group!))))].join(', ');
            const sourceErr = offGroup.length
              ? `${supplierOptions.find((x) => String(x.id) === g.supplierId)?.name} không bán ${offGroupNames} (${offGroup.map((x) => x.m.name).join(', ')}). Chọn nhà cung cấp khác, hoặc chuyển món đó sang khung khác.`
              : showErr(`src-${g.key}`)
                ? !g.supplierId
                  ? 'Chọn nhà cung cấp'
                  : duplicateSource(g, gi)
                    ? 'Nhà cung cấp này đã có ở khung trên - thêm nguyên liệu vào khung đó.'
                    : undefined
                : undefined;
            const dateErr = !showErr(`date-${g.key}`)
              ? undefined
              : !g.expectedDate
                ? 'Chọn ngày nhà cung cấp hẹn giao'
                : !ALLOW_PAST_DUE_DATE && g.expectedDate < todayISO()
                  ? 'Ngày hẹn giao không được trước hôm nay'
                  : undefined;
            const accent = GROUP_ACCENTS[gi % GROUP_ACCENTS.length];
            const chosen = supplierOptions.find((x) => String(x.id) === g.supplierId);
            const supplierName = chosen?.name;
            // Ô chọn NCC: nhà cung cấp từng bán các nguyên liệu trong khung lên đầu (bán được nhiều món hơn, rồi giao không trễ cao hơn).
            const lineMaterials = g.lines.map((l) => rawCatalog.data?.find((m) => String(m.id) === l.rawMaterialId)).filter((m): m is RawMaterial => !!m);
            // Nhóm hàng của các món trong khung (Kho lạnh / Khay / Túi / Gia vị): chỉ nhà cung cấp bán đủ các nhóm này mới chọn / gợi ý được.
            const requireGroups = [...new Set(lineMaterials.map((m) => materialGoodsGroup(m)).filter((x): x is NonNullable<typeof x> => !!x))];
            const sellsAll = (id: number) => {
              const o = supplierOptions.find((x) => x.id === id);
              return !!o && requireGroups.every((gr) => o.goodsGroups?.includes(gr));
            };
            const suggested = buildPickerSuggestions(lineMaterials, suggestionsByMaterial, unitLabel).filter((x) => sellsAll(x.id));
            // Giữ gợi ý sau khi đã chọn NCC để còn đối chiếu / đổi nhanh sang NCC khác.
            const topPick = suggested.find((x) => x.best);
            const showTip = lineMaterials.length > 0;
            // Giới hạn món thêm được: đã chọn NCC → theo nhóm NCC bán; chưa chọn → theo nhóm các món đang có trong khung
            // (vd. chỉ gia vị → hết món gia vị thì ẩn "Thêm nguyên liệu"; NCC khay+túi vẫn thêm được cả hai).
            const selectedIds = new Set(g.lines.map((l) => l.rawMaterialId).filter(Boolean));
            const allowedGroups = chosen?.goodsGroups?.length
              ? chosen.goodsGroups
              : requireGroups.length > 0
                ? requireGroups
                : null;
            const materialAllowed = (m: RawMaterial) => {
              if (!allowedGroups) return true;
              const gr = materialGoodsGroup(m);
              return !gr || allowedGroups.includes(gr);
            };
            const canAddMaterial = (rawCatalog.data ?? []).some(
              (m) => m.isActive && !selectedIds.has(String(m.id)) && materialAllowed(m),
            );
            return (
              <li
                key={g.key}
                ref={(el) => {
                  if (el) groupRefs.current.set(g.key, el);
                  else groupRefs.current.delete(g.key);
                }}
                className={`overflow-hidden rounded-md border border-l-4 border-line shadow-sm transition-shadow duration-700 ${accent.bar} ${freshGroup === g.key ? 'ring-2 ring-primary/40' : ''}`}
              >
                <div className={`flex items-center gap-2 border-b border-line px-3 py-2 ${accent.head}`}>
                  <span className={`inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full text-micro font-semibold ${accent.badge}`}>{gi + 1}</span>
                  <span className="min-w-0 truncate font-semibold text-ink">
                    Phiếu {gi + 1}{supplierName ? ` · ${supplierName}` : ''}
                  </span>
                  <span className="shrink-0 text-small text-ink-faint">· {num(g.lines.length)} nguyên liệu</span>
                  <span className="ml-auto">
                    <IconButton label={`Xóa khung nhà cung cấp ${gi + 1}`} disabled={groups.length === 1} onClick={() => setGroups(groups.filter((x) => x.key !== g.key))}>
                      <Trash2 size={14} />
                    </IconButton>
                  </span>
                </div>

                <div className="space-y-2 border-b border-line px-3 pb-2 pt-3">
                  {g.lines.map((line, li) => {
                    const patchLine = (p: Partial<RawLine>) =>
                      patchGroup({ lines: g.lines.map((x) => (x.key === line.key ? { ...x, ...p } : x)) });
                    const material = rawCatalog.data?.find((m) => String(m.id) === line.rawMaterialId);
                    const unit = material ? unitLabel(material.unit) : '';
                    const duplicate = !!line.rawMaterialId && g.lines.some((x, j) => j < li && x.rawMaterialId === line.rawMaterialId);
                    const lineErr = lineErrors(line, duplicate);
                    const err = {
                      material: showErr(`mat-${line.key}`) ? lineErr.material : undefined,
                      qty: showErr(`qty-${line.key}`) ? lineErr.qty : undefined,
                    };
                    const piece = !!material && isPieceUnit(material.unit);
                    // Từ dòng 2 trở đi ẩn nhãn (vẫn đọc được bằng trình đọc màn hình) cho gọn
                    const hideLabel = li > 0 ? '[&>label]:sr-only' : '';
                    return (
                      <div key={line.key} className="grid gap-3 sm:grid-cols-12">
                        <Field
                          label="Nguyên liệu"
                          required
                          className={`sm:col-span-7 ${hideLabel}`}
                          error={err?.material}
                          hint={material ? <>Đang tồn <span className="font-medium tabular-nums text-ink-muted">{num(material.qtyOnHand)} {unit}</span></> : undefined}
                        >
                          <Select
                            value={line.rawMaterialId}
                            onChange={(e) => {
                              const nextId = e.target.value;
                              const next = rawCatalog.data?.find((m) => String(m.id) === nextId);
                              const toPiece = !!next && isPieceUnit(next.unit);
                              // Bỏ chọn nguyên liệu ("Chọn...") → xóa luôn NCC vì gợi ý/nhóm hàng không còn khớp.
                              if (!nextId) {
                                patchGroup({
                                  lines: g.lines.map((x) => (x.key === line.key ? { ...x, rawMaterialId: '', qty: line.qty } : x)),
                                  supplierId: '',
                                });
                              } else {
                                patchLine({ rawMaterialId: nextId, qty: toPiece ? line.qty.replace(/[.,].*$/, '') : line.qty });
                              }
                              see(`mat-${line.key}`);
                            }}
                            onBlur={() => see(`mat-${line.key}`)}
                          >
                            <option value="">Chọn...</option>
                            {rawCatalog.data
                              ?.filter((m) => m.isActive || String(m.id) === line.rawMaterialId)
                              // Theo nhóm NCC / nhóm món đang chọn; món đang chọn luôn giữ.
                              .filter((m) => String(m.id) === line.rawMaterialId || materialAllowed(m))
                              .map((m) => <option key={m.id} value={m.id}>{m.name} ({unitLabel(m.unit)})</option>)}
                          </Select>
                        </Field>
                        <Field
                          label={unit ? `Số lượng dự kiến (${unit})` : 'Số lượng dự kiến'}
                          required
                          className={`sm:col-span-4 ${hideLabel}`}
                          error={err?.qty}
                          tip={
                            li > 0
                              ? undefined
                              : material && isPieceUnit(material.unit)
                                ? 'Đơn vị đếm cái (túi, cuộn…) — chỉ nhập số nguyên.'
                                : 'Số hàng bạn hẹn nhận. Khi hàng về sẽ ghi số thật, khác số này cũng được.'
                          }
                        >
                          <Input
                            inputMode={piece ? 'numeric' : 'decimal'}
                            className="text-right"
                            placeholder="0"
                            value={line.qty}
                            onChange={(e) => {
                              patchLine({ qty: cleanQty(e.target.value, piece) });
                              see(`qty-${line.key}`);
                            }}
                            onBlur={() => see(`qty-${line.key}`)}
                          />
                        </Field>
                        <span className={`flex items-start sm:col-span-1 sm:justify-end ${li === 0 ? 'sm:pt-[26px]' : ''}`}>
                          <IconButton
                            label={`Xóa nguyên liệu ${li + 1} của khung ${gi + 1}`}
                            disabled={g.lines.length === 1}
                            onClick={() => patchGroup({ lines: g.lines.filter((x) => x.key !== line.key) })}
                          >
                            <X size={14} />
                          </IconButton>
                        </span>
                      </div>
                    );
                  })}
                  {canAddMaterial ? (
                    <button
                      type="button"
                      className="inline-flex items-center gap-1 rounded px-1 py-0.5 text-small font-medium text-primary transition-colors hover:bg-primary-soft hover:text-primary-hover"
                      onClick={() => patchGroup({ lines: [...g.lines, rawLine()] })}
                    >
                      <Plus size={13} aria-hidden /> Thêm nguyên liệu
                    </button>
                  ) : null}
                </div>

                <div className="space-y-2 px-3 pb-2.5 pt-3">
                  <div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_200px]">
                    <Field
                      label="Nhà cung cấp"
                      required
                      error={sourceErr}
                      tip="Chọn nguyên liệu trước để gợi ý xếp đúng. Nhà cung cấp từng bán các món trong khung nằm trên cùng, xếp theo tỷ lệ giao không trễ (bằng nhau thì giá bình quân rẻ hơn trước). Tiếp theo là nhà cung cấp cùng nhóm hàng. Chỉ là gợi ý, bạn vẫn tự chọn."
                      hint={
                        canManageSuppliers && (
                        <button
                          type="button"
                          className="inline-flex items-center gap-1 font-medium text-primary hover:underline"
                          onClick={() => setSupplierFormFor({ key: g.key })}
                        >
                          <Plus size={12} aria-hidden /> Thêm nhà cung cấp mới
                        </button>
                        )
                      }
                    >
                      <SupplierPicker
                        value={g.supplierId}
                        options={supplierOptions}
                        suggested={suggested}
                        requireGroups={requireGroups}
                        onChange={(id) => {
                          patchGroup({ supplierId: id });
                          see(`src-${g.key}`);
                        }}
                        onCreate={canManageSuppliers ? (name) => setSupplierFormFor({ key: g.key, name }) : undefined}
                      />
                    </Field>
                    <Field
                      label="Ngày hẹn giao"
                      required
                      error={dateErr}
                      tip={
                        <>
                          <span className="block">• Ngày nhà cung cấp này hứa giao hàng.</span>
                          <span className="block">• Hệ thống dựa vào ngày này để biết họ giao sớm, đúng hẹn hay trễ.</span>
                          <span className="block">• Nên hẹn trước ngày cần hàng ít nhất {EXPECTED_DATE_LEAD_DAYS} ngày, vì nhà cung cấp phải giao đúng ngày hẹn{maxLateDays ? ` và có thể trễ tối đa ${maxLateDays} ngày` : ''}.</span>
                          <span className="block">• Phiếu chưa cộng vào kho cho tới khi bấm “Nhập kho”.</span>
                        </>
                      }
                    >
                      <DateInput
                        min={ALLOW_PAST_DUE_DATE ? undefined : todayISO()}
                        value={g.expectedDate}
                        onChange={(v) => {
                          patchGroup({ expectedDate: v });
                          see(`date-${g.key}`);
                        }}
                      />
                    </Field>
                  </div>
                  {showTip && (
                    <div>
                      <button
                        type="button"
                        aria-expanded={tipOpen.has(g.key)}
                        className="inline-flex items-center gap-1 rounded px-1 text-small font-medium text-ink-muted hover:bg-rowalt hover:text-ink"
                        onClick={() =>
                          setTipOpen((s) => {
                            const n = new Set(s);
                            if (n.has(g.key)) n.delete(g.key);
                            else n.add(g.key);
                            return n;
                          })
                        }
                      >
                        <Lightbulb size={13} aria-hidden className="shrink-0 text-amber-fg" />
                        Gợi ý
                        {tipOpen.has(g.key) ? <ChevronUp size={13} aria-hidden /> : <ChevronDown size={13} aria-hidden />}
                      </button>
                      {tipOpen.has(g.key) && (
                        <div className="mt-1.5 space-y-2 rounded-md border border-line bg-surface px-3 py-2 text-small">
                          {lineMaterials.map((m) => {
                            const items = (suggestionsByMaterial.get(m.id)?.items ?? []).filter((it) => sellsAll(it.supplierId)).slice(0, 3);
                            return (
                              <div key={m.id}>
                                {lineMaterials.length > 1 && <p className="mb-1 font-medium text-ink">{m.name}</p>}
                                {items.length === 0 ? (
                                  <p className="text-ink-faint">Chưa nhà cung cấp nào từng bán món này.</p>
                                ) : (
                                  <div className="min-w-0">
                                    {/* Cột cố định theo grid: tên hiện đủ (được xuống dòng), các cột kia neo chỗ không lệch hàng. */}
                                    <div className="grid grid-cols-[minmax(0,1fr)_11.5rem_6.75rem_3.75rem] gap-x-3 text-left text-ink-faint">
                                      <div className="py-0.5">Nhà cung cấp</div>
                                      <div className="py-0.5">Giao không trễ</div>
                                      <div className="py-0.5 text-right">Giá bình quân</div>
                                      <div className="py-0.5" aria-hidden />
                                    </div>
                                    {items.map((it) => {
                                      const rate = it.onTimeRate;
                                      const tone = rate === null ? 'text-ink-muted' : rate >= 0.8 ? 'text-green-fg' : rate >= 0.6 ? 'text-amber-fg' : 'text-red-fg';
                                      const selected = String(it.supplierId) === g.supplierId;
                                      const best = topPick?.id === it.supplierId;
                                      return (
                                        <div
                                          key={it.supplierId}
                                          className="grid grid-cols-[minmax(0,1fr)_11.5rem_6.75rem_3.75rem] items-start gap-x-3 border-t border-line py-1.5"
                                        >
                                          <div className={`min-w-0 leading-5 ${selected || best ? 'font-medium text-ink' : 'text-ink'}`}>
                                            {it.supplierName}
                                            {best && !selected ? (
                                              <span className="ml-1 inline-flex translate-y-[-1px] items-center rounded bg-amber-bg px-1.5 py-px text-micro font-semibold text-amber-fg">
                                                Gợi ý
                                              </span>
                                            ) : null}
                                          </div>
                                          <div className="leading-5">
                                            {it.status === 'ranked' ? (
                                              <span className={`font-medium ${tone}`}>{rate === null ? 'Chưa có kết quả' : `${Math.round(rate * 100)}%`}</span>
                                            ) : (
                                              <span className="text-ink-faint">Mới mua {num(it.receiptCount)} lần, chưa đủ để đánh giá</span>
                                            )}
                                          </div>
                                          <div className="whitespace-nowrap text-right leading-5 tabular-nums text-ink">
                                            {money(it.avgPrice)}/{unitLabel(it.unit)}
                                          </div>
                                          <div className="whitespace-nowrap text-right leading-5">
                                            {selected ? (
                                              <span className="font-medium text-green-fg">Đã chọn</span>
                                            ) : (
                                              <button
                                                type="button"
                                                className="font-medium text-primary hover:underline"
                                                onClick={() => {
                                                  patchGroup({ supplierId: String(it.supplierId) });
                                                  see(`src-${g.key}`);
                                                }}
                                              >
                                                Chọn
                                              </button>
                                            )}
                                          </div>
                                        </div>
                                      );
                                    })}
                                  </div>
                                )}
                              </div>
                            );
                          })}
                        </div>
                      )}
                    </div>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
        <div className="mt-3 flex flex-wrap gap-2">
          <Button
            icon={<Plus size={14} />}
            onClick={() => {
              const created = sourceGroup();
              setGroups([...groups, created]);
              setFreshGroup(created.key);
            }}
          >
            Thêm nhà cung cấp khác
          </Button>
          <span className="inline-flex items-center gap-1">
            <Button variant="ghost" onClick={() => setMaterialForm({ fromReceipt: true })}>+ Tạo nguyên liệu mới</Button>
            <InfoTip label="Ghi chú tạo nguyên liệu mới">Dùng khi nguyên liệu chưa có trong danh sách chọn. Tạo xong sẽ tự điền vào phiếu.</InfoTip>
          </span>
        </div>
        {touched && !groupsValid && <p className="mt-2 text-small text-red-fg">Mỗi khung cần chọn một nhà cung cấp (không trùng nhau), ngày hẹn giao và các nguyên liệu (không trùng trong cùng khung) với số lượng dự kiến lớn hơn 0.</p>}
      </Modal>

      <SupplierFormModal
        open={supplierFormFor !== null}
        initialName={supplierFormFor?.name}
        onClose={() => setSupplierFormFor(null)}
        onSaved={(s) => {
          if (!supplierFormFor) return;
          setGroups((prev) => prev.map((g) => (g.key === supplierFormFor.key ? { ...g, supplierId: String(s.id) } : g)));
          see(`src-${supplierFormFor.key}`);
        }}
      />
      <RawReceiptCompleteModal receipt={completing} onClose={() => setCompleting(null)} />
      <FinishedReceiptCompleteModal receipt={completingFinished} context={null} onClose={() => setCompletingFinished(null)} />
      <RawMaterialLotsModal
        material={lotsOf}
        focusLotId={focusLotId}
        onClose={() => {
          setLotsOf(null);
          setFocusLotId(null);
        }}
      />
      <CancelReceiptModal receipt={cancelling} onClose={() => setCancelling(null)} />

      <RawMaterialFormModal
        open={!!materialForm}
        material={materialForm?.material}
        onClose={() => setMaterialForm(null)}
        onSaved={(id) => {
          if (!materialForm?.fromReceipt) return;
          const emptyGroup = groups.find((g) => g.lines.some((l) => !l.rawMaterialId));
          if (emptyGroup) {
            const empty = emptyGroup.lines.find((l) => !l.rawMaterialId)!;
            setGroups(groups.map((g) => (g.key === emptyGroup.key ? { ...g, lines: g.lines.map((l) => (l.key === empty.key ? { ...l, rawMaterialId: String(id) } : l)) } : g)));
          } else {
            const last = groups[groups.length - 1];
            setGroups(groups.map((g) => (g.key === last.key ? { ...g, lines: [...g.lines, { ...rawLine(), rawMaterialId: String(id) }] } : g)));
          }
        }}
      />
    </>
  );
}
