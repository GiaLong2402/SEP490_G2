import { useEffect, useRef, useState, type ReactNode } from 'react';
import { ArrowDown, ArrowUp, ExternalLink, FileText, Mail, MapPin, Pencil, Phone, StickyNote, UserRound, type LucideIcon } from 'lucide-react';
import { Link, useParams } from 'react-router-dom';
import { DeliveryInfo, deliveryFilterLabels, useReceiptTotal, useReceipts, useReceivingRules, useUnitLabel, type ReceiptListItem } from '@/features/receipts';
import { receiptStatusMeta, supplierTypeMeta } from '@/shared/domain/enums';
import { date, money, num } from '@/shared/lib/format';
import { Button, Card, Chip, DataTable, DateInput, ErrorState, FilterBar, FilterSelect, InfoList, InfoTip, LinkButton, PageHeader, PageLoading, Pagination, StatCard, StatGrid, StatusChip, Tabs, enumOptions, type Column } from '@/shared/ui';
import { SupplierFormModal } from '../components/SupplierFormModal';
import { useCanManageSuppliers } from '../permissions';
import { supplierDeliveryPolicy } from '../policy';
import { useSupplierPrices, useSupplierSummary } from '../hooks';
import type { SupplierDeliveryStats, SupplierPrice } from '../types';

type Tab = 'history' | 'prices';
/** Bấm ô số liệu → tô màu các phiếu liên quan trong thẻ Lịch sử một lúc rồi trả về bình thường. */
type Flash = 'all' | 'latest' | 'overdue' | 'pending' | 'completed';
/** Màu nhấp nháy theo trạng thái phiếu (cùng màu với nhãn trạng thái). */
const FLASH_BG: Record<string, string> = { completed: 'bg-green-bg', pending: 'bg-amber-bg', cancelled: 'bg-neutral-bg' };
const FLASH_MS = 1600;
const ITEMS_PREVIEW = 3;
const NO_FILTER = { status: '', delivery: '', from: '', to: '' };

/** Số điện thoại tách nhóm cho dễ đọc: 0904135632 → 0904 135 632. */
const formatPhone = (phone: string) => {
  const d = phone.replace(/\D/g, '');
  if (d.length === 10) return `${d.slice(0, 4)} ${d.slice(4, 7)} ${d.slice(7)}`;
  if (d.length === 11) return `${d.slice(0, 3)} ${d.slice(3, 7)} ${d.slice(7)}`;
  return phone;
};

/** Một dòng liên hệ: biểu tượng tròn + giá trị (nổi) + nhãn nhỏ bên dưới. */
function ContactRow({ icon: Icon, label, children }: { icon: LucideIcon; label: string; children: ReactNode }) {
  return (
    <li className="flex items-start gap-3">
      <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-primary-soft text-primary" aria-hidden>
        <Icon size={15} />
      </span>
      <div className="min-w-0 pt-0.5">
        <div className="break-words font-medium leading-5 text-ink">{children}</div>
        <div className="text-small leading-5 text-ink-faint">{label}</div>
      </div>
    </li>
  );
}

/**
 * Biến động giá theo Price Ratio = giá lần này / giá lần ngay trước.
 * Hiển thị «↑ X lần» / «↓ X lần»; bằng 1 hoặc thiếu/không hợp lệ → không hiện.
 */
function PriceChange({ price, previous }: { price: number | null; previous: number | null }) {
  if (price == null || previous == null || !Number.isFinite(price) || !Number.isFinite(previous) || previous <= 0 || price <= 0) {
    return null;
  }
  const ratio = price / previous;
  if (!Number.isFinite(ratio) || ratio === 1) return null;
  const times = ratio.toLocaleString('vi-VN', { maximumFractionDigits: 2, minimumFractionDigits: 0 });
  const up = ratio > 1;
  const Icon = up ? ArrowUp : ArrowDown;
  const text = `${times} lần`;
  return (
    <span
      className={`inline-flex items-center gap-0.5 rounded-full px-1.5 py-0.5 text-micro font-semibold tabular-nums ${up ? 'bg-red-bg text-red-fg' : 'bg-green-bg text-green-fg'}`}
      title={`${up ? 'Tăng' : 'Giảm'} ${text} so với lần trước (${money(previous)})`}
    >
      <Icon size={11} aria-hidden />
      {text}
    </span>
  );
}

interface DonutPart { key: string; label: string; count: number; stroke: string }

const DONUT_R = 42;
const DONUT_C = 2 * Math.PI * DONUT_R;

/**
 * Biểu đồ tròn sớm / đúng hẹn / trễ. Mở trang: vòng nền chạy một vòng rồi từng phần màu hiện ra;
 * rê chuột (hoặc chạm) vào phần màu nào thì hiện nhãn nổi cạnh con trỏ (cùng kiểu nhãn của nút thao tác):
 * tên, số phiếu, %. Giữa vòng luôn là tổng số phiếu.
 */
function DeliveryDonut({ parts, total }: { parts: DonutPart[]; total: number }) {
  const [drawn, setDrawn] = useState(false);
  const [hover, setHover] = useState<DonutPart | null>(null);
  const [tipAt, setTipAt] = useState<{ x: number; y: number } | null>(null);
  const track = (part: DonutPart, e: { clientX: number; clientY: number }) => {
    setHover(part);
    setTipAt({ x: e.clientX, y: e.clientY });
  };
  useEffect(() => {
    const t = window.setTimeout(() => setDrawn(true), 50);
    return () => window.clearTimeout(t);
  }, []);
  const shown = parts.filter((p) => p.count > 0);
  let offset = 0;
  const segments = shown.map((p, i) => {
    const len = (p.count / total) * DONUT_C;
    const seg = { part: p, len, offset, delay: 500 + i * 250 };
    offset += len;
    return seg;
  });
  const pct = hover ? Math.round((hover.count / total) * 100) : 0;
  return (
    <div className="relative h-28 w-28 shrink-0">
      <svg
        viewBox="0 0 100 100"
        className="h-full w-full -rotate-90"
        role="img"
        aria-label={parts.map((p) => `${p.label} ${p.count}`).join(', ')}
        onMouseLeave={() => {
          setHover(null);
          setTipAt(null);
        }}
      >
        {/* Vòng nền chạy một vòng khi mở trang. */}
        <circle
          cx="50" cy="50" r={DONUT_R} fill="none" strokeWidth="12"
          className="stroke-rowalt transition-[stroke-dashoffset] duration-500 ease-out motion-reduce:transition-none"
          strokeDasharray={DONUT_C}
          strokeDashoffset={drawn ? 0 : DONUT_C}
        />
        {segments.map(({ part, len, offset: start, delay }) => (
          <circle
            key={part.key}
            cx="50" cy="50" r={DONUT_R} fill="none"
            strokeWidth={hover?.key === part.key ? 15 : 12}
            className={`${part.stroke} cursor-pointer transition-[stroke-dasharray,stroke-width] duration-500 ease-out motion-reduce:transition-none`}
            style={{ transitionDelay: drawn && hover === null ? `${delay}ms` : '0ms' }}
            strokeDasharray={`${drawn ? len : 0} ${DONUT_C}`}
            strokeDashoffset={-start}
            onMouseEnter={(e) => track(part, e)}
            onMouseMove={(e) => track(part, e)}
            onClick={(e) => track(part, e)}
          />
        ))}
      </svg>
      <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center text-center">
        <span className="text-body font-semibold tabular-nums text-ink">{num(total)}</span>
        <span className="text-small leading-4 text-ink-muted">phiếu</span>
      </div>
      {hover && tipAt && (
        <span
          aria-hidden
          style={{ left: tipAt.x, top: tipAt.y - 10 }}
          className="pointer-events-none fixed z-50 w-max -translate-x-1/2 -translate-y-full whitespace-nowrap rounded-md bg-ink px-2 py-1 text-left text-card shadow-pop"
        >
          <span className="block text-small font-semibold leading-5">{hover.label}</span>
          <span className="block text-small leading-5 tabular-nums text-card/75">{num(hover.count)} phiếu · {pct}%</span>
        </span>
      )}
    </div>
  );
}

/** Tỷ lệ giao không trễ → lời nhận xét ngắn + màu. */
function reliability(rate: number) {
  if (rate >= 0.8) return { text: 'Đáng tin cậy', cls: 'text-green-fg' };
  if (rate >= 0.6) return { text: 'Cần theo dõi', cls: 'text-amber-fg' };
  return { text: 'Hay trễ hẹn', cls: 'text-red-fg' };
}

/** Độ tin cậy giao hàng: % không trễ, thanh tỷ lệ sớm / đúng hẹn / trễ, trễ trung bình, giao thiếu. */
function DeliveryCard({ d, overdue, onShowOverdue }: { d: SupplierDeliveryStats; overdue: number; onShowOverdue: () => void }) {
  const rules = useReceivingRules();
  const parts = [
    { key: 'early', label: 'Giao sớm', count: d.early, dot: 'bg-blue-fg', stroke: 'stroke-blue-fg' },
    { key: 'on_time', label: 'Đúng hẹn', count: d.onTime, dot: 'bg-green-fg', stroke: 'stroke-green-fg' },
    { key: 'late', label: 'Giao trễ', count: d.late, dot: 'bg-red-fg', stroke: 'stroke-red-fg' },
  ];
  return (
    <Card title="Giao hàng">
      <div className="mb-3 rounded-md bg-rowalt px-3 py-2 text-small text-ink-muted">
        <span className="font-medium text-ink">Quy định:</span>
        <ul className="list-disc pl-4">
          {(rules.data ? supplierDeliveryPolicy(rules.data) : []).map((rule) => <li key={rule}>{rule}</li>)}
        </ul>
      </div>
      {d.judged === 0 || d.onTimeRate === null ? (
        <p className="text-ink-muted">
          {d.noDueDate > 0
            ? `Chưa tính được tỷ lệ: ${num(d.noDueDate)} phiếu đã nhập đều không hẹn ngày giao. Hẹn ngày giao khi lập phiếu để theo dõi sớm / trễ.`
            : 'Chưa có phiếu nào có kết quả giao hàng. Số liệu sẽ có sau lần nhập kho đầu tiên.'}
        </p>
      ) : (
        <>
          <div className="flex items-end justify-between gap-3">
            <div>
              <div className="flex items-center gap-1 text-small text-ink-muted">
                Giao không trễ
                <InfoTip label="Cách tính tỷ lệ giao hàng">
                  <span className="block">Tỷ lệ phiếu giao sớm hoặc đúng hẹn trên tổng số phiếu có kết quả giao hàng.</span>
                  <span className="block">• Phiếu hủy vì nhà cung cấp trễ tính là một lần giao trễ.</span>
                  <span className="block">• Phiếu hủy vì lý do của cửa hàng (đặt nhầm, tạo trùng, không cần nữa...) không tính.</span>
                  <span className="block">• Phiếu hủy vì hàng không đạt hạn dùng không tính ở đây, chỉ tính là giao thiếu.</span>
                  <span className="block">• Phiếu không hẹn ngày giao thì không biết sớm hay trễ nên không tính.</span>
                </InfoTip>
              </div>
              <div className={`text-display tabular-nums ${reliability(d.onTimeRate).cls}`}>{Math.round(d.onTimeRate * 100)}%</div>
            </div>
            <div className="text-right">
              <div className={`font-semibold ${reliability(d.onTimeRate).cls}`}>{reliability(d.onTimeRate).text}</div>
              <div className="text-small text-ink-faint">{num(d.early + d.onTime)}/{num(d.judged)} phiếu</div>
            </div>
          </div>
          {d.noDueDate > 0 && (
            <p className="mt-1 text-small text-ink-faint">
              Chưa tính {num(d.noDueDate)} phiếu đã nhập không hẹn ngày giao.
            </p>
          )}
          <div className="mt-3 flex items-center gap-4">
            <DeliveryDonut parts={parts} total={d.judged} />
            <dl className="min-w-0 flex-1 space-y-1.5">
              {parts.map((p) => (
                <div key={p.key} className="flex items-center gap-2">
                  <span className={`h-2 w-2 shrink-0 rounded-full ${p.dot}`} aria-hidden />
                  <dt className="text-ink-muted">{p.label}</dt>
                  <dd className="ml-auto tabular-nums text-ink">{num(p.count)}</dd>
                </div>
              ))}
            </dl>
          </div>
        </>
      )}
      <div className="mt-3 space-y-1.5 border-t border-line pt-3">
        <InfoList
          items={[
            ['Trễ trung bình', d.avgLateDays === null ? 'Chưa trễ lần nào' : `${num(Math.round(d.avgLateDays * 10) / 10)} ngày`],
            ['Giao đủ số lượng', d.fillRate === null ? 'Chưa nhập phiếu nào' : `${Math.round(d.fillRate * 100)}%`],
            ['Giao thiếu', `${num(d.shortDelivered)} phiếu`],
            ['Số lần giao dư', `${num(d.overDelivered)} phiếu`],
            [
              'Đang quá hẹn',
              overdue > 0 ? (
                <button type="button" onClick={onShowOverdue} className="font-medium text-red-fg hover:underline">{num(overdue)} phiếu</button>
              ) : (
                'Không có'
              ),
            ],
          ]}
        />
      </div>
    </Card>
  );
}

/**
 * Chi tiết nhà cung cấp: liên hệ, lịch sử mua bán với cửa hàng (phiếu nhập, tổng tiền), độ tin cậy giao hàng
 * và giá mua từng nguyên liệu.
 */
export default function SupplierDetailPage() {
  const id = Number(useParams().id);
  const { data: summary, isLoading, error, refetch } = useSupplierSummary(id);
  const prices = useSupplierPrices(id);
  const [tab, setTab] = useState<Tab>('history');
  const [page, setPage] = useState(1);
  /** Lọc thẻ Lịch sử nhập hàng (bấm ô số liệu phía trên cũng đặt bộ lọc này). from / to: yyyy-mm-dd. */
  const [filter, setFilter] = useState(NO_FILTER);
  const historyQuery = {
    supplierId: id,
    status: filter.status || undefined,
    delivery: filter.delivery || undefined,
    from: filter.from || undefined,
    to: filter.to || undefined,
  };
  const history = useReceipts({ ...historyQuery, page });
  /** Dòng cộng tiền cuối bảng: phiếu đang chờ / đã hủy chưa có tiền nên không cần khi lọc riêng hai loại đó. */
  /** Chỉ bật khi vào thẻ Lịch sử bằng ô "Tổng tiền đã mua"; mở thẻ bình thường thì chỉ có danh sách phiếu. */
  const [moneyView, setMoneyView] = useState(false);
  const showTotal = moneyView && (!filter.status || filter.status === 'completed');
  const total = useReceiptTotal(historyQuery, tab === 'history' && showTotal);
  const changeFilter = (patch: Partial<typeof NO_FILTER>) => {
    setFilter((f) => ({ ...f, ...patch }));
    setPage(1);
  };
  const tabsRef = useRef<HTMLDivElement>(null);
  const [flash, setFlash] = useState<{ kind: Flash; at: number } | null>(null);
  useEffect(() => {
    if (!flash) return;
    const timer = window.setTimeout(() => setFlash(null), FLASH_MS);
    return () => window.clearTimeout(timer);
  }, [flash]);
  /** Mở thẻ bên dưới (đặt lại bộ lọc, về trang 1), cuộn tới, rồi tô màu các phiếu liên quan. */
  const show = (next: Tab, kind?: Flash, preset: Partial<typeof NO_FILTER> = {}) => {
    setTab(next);
    setMoneyView(kind === 'completed');
    setFilter({ ...NO_FILTER, ...preset });
    setPage(1);
    setFlash(kind ? { kind, at: Date.now() } : null);
    requestAnimationFrame(() => tabsRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
  };
  const [editing, setEditing] = useState(false);
  const canManage = useCanManageSuppliers();
  const unitLabel = useUnitLabel();

  if (isLoading) return <PageLoading />;
  if (error || !summary) return <ErrorState error={error} onRetry={refetch} />;
  const s = summary.supplier;
  /** Không lọc ngày / giao hàng thì dòng cộng chính là số trên ô Tổng tiền: dùng luôn số đó khi chưa lấy được tổng riêng. */
  const footerTotal =
    total.data ?? (!filter.delivery && !filter.from && !filter.to ? { amount: summary.totalAmount, count: summary.completedCount } : null);
  const type = supplierTypeMeta[s.supplierType] ?? supplierTypeMeta.other;
  /** Mọi phiếu của nhà cung cấp, kể cả đã hủy — ô "Phiếu nhập" và tên thẻ Lịch sử dùng chung số này. */
  const allReceipts = summary.receiptCount + summary.cancelledCount;

  const historyColumns: Column<ReceiptListItem>[] = [
    { key: 'code', header: 'Mã phiếu', cell: (r) => <Link to={`/receipts/${r.id}`} className="num text-primary hover:underline">{r.code}</Link> },
    {
      key: 'day', header: 'Ngày',
      cell: (r) => (
        <div className="whitespace-nowrap">
          <div className="tabular-nums text-ink">{date(r.status === 'completed' ? r.delivery?.deliveredOn ?? r.completedAt : r.status === 'cancelled' ? r.completedAt : r.receivedAt)}</div>
          <div className="text-small text-ink-faint">{r.status === 'completed' ? 'Hàng về' : r.status === 'cancelled' ? 'Ngày hủy' : 'Ngày lập phiếu'}</div>
        </div>
      ),
    },
    {
      key: 'due', header: 'Ngày hẹn',
      cell: (r) => {
        const due = r.delivery?.dueDate ?? r.expectedDate;
        if (!due) return <span className="whitespace-nowrap text-small text-ink-faint">Không hẹn</span>;
        return <div className="whitespace-nowrap tabular-nums text-ink">{date(due)}</div>;
      },
    },
    {
      key: 'items', header: 'Hàng nhập',
      cell: (r) => (
        <div className="min-w-[120px] space-y-0.5">
          {r.items.slice(0, ITEMS_PREVIEW).map((i, idx) => (
            <div key={idx} className="truncate text-ink">{i.name}</div>
          ))}
          {r.items.length > ITEMS_PREVIEW && <div className="text-small text-ink-faint">+{r.items.length - ITEMS_PREVIEW} món khác</div>}
        </div>
      ),
    },
    {
      key: 'qty', header: 'Số lượng', align: 'right',
      cell: (r) => (
        <div className="space-y-0.5">
          {r.items.slice(0, ITEMS_PREVIEW).map((i, idx) => (
            <div key={idx} className="whitespace-nowrap tabular-nums text-ink-muted">{num(i.qty)} {unitLabel(i.unit)}</div>
          ))}
          {/* Giữ hàng cho dòng "+n món khác" để số lượng thẳng hàng với tên món. */}
          {r.items.length > ITEMS_PREVIEW && <div className="text-small text-transparent" aria-hidden>.</div>}
        </div>
      ),
    },
    { key: 'amount', header: 'Tiền nhập', align: 'right', cell: (r) => (r.totalAmount !== null ? <span className="whitespace-nowrap font-medium tabular-nums">{money(r.totalAmount)}</span> : <span className="text-ink-faint">-</span>) },
    {
      key: 'status', header: 'Trạng thái',
      cell: (r) => (
        <div className="whitespace-nowrap">
          <StatusChip meta={receiptStatusMeta} value={r.status && r.status in receiptStatusMeta ? r.status : 'completed'} />
          <DeliveryInfo receipt={r} />
        </div>
      ),
    },
  ];

  const priceColumns: Column<SupplierPrice>[] = [
    {
      key: 'name', header: 'Nguyên liệu',
      cell: (p) => (
        <div>
          <div className="text-ink">{p.rawMaterialName}</div>
          <div className="num text-small text-ink-faint">{p.rawMaterialCode}</div>
        </div>
      ),
    },
    { key: 'times', header: 'Số lần', align: 'right', cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{num(p.purchases)}</span> },
    {
      key: 'qty', header: 'Tổng SL', align: 'right',
      cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{num(p.totalQty)} {unitLabel(p.unit)}</span>,
    },
    {
      key: 'last', header: 'Giá gần nhất', align: 'right',
      cell: (p) => (
        <div className="whitespace-nowrap">
          <div className="flex items-center justify-end gap-2">
            <PriceChange price={p.lastPrice} previous={p.previousPrice} />
            <span className="font-semibold tabular-nums text-ink">{money(p.lastPrice)}</span>
          </div>
          <div className="text-small text-ink-faint">{date(p.lastPurchasedOn)} · <span className="num">{p.lastReceiptCode}</span></div>
        </div>
      ),
    },
    // Chỗ dành cho cột "Giá đề xuất" (bảng giá theo nhà cung cấp) ở bước sau.
    { key: 'min', header: 'Thấp nhất', align: 'right', cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink">{money(p.minPrice)}</span> },
    { key: 'max', header: 'Cao nhất', align: 'right', cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink">{money(p.maxPrice)}</span> },
    {
      key: 'avg', align: 'right',
      header: (
        <span className="inline-flex items-center gap-1">
          Bình quân
          <InfoTip label="Cách tính giá bình quân">
            <span className="block normal-case tracking-normal">Tổng tiền đã mua món này chia tổng số lượng đã mua.</span>
            <span className="block normal-case tracking-normal">Đây cũng là giá dùng để so giá khi gợi ý nên lấy hàng từ nhà cung cấp nào.</span>
          </InfoTip>
        </span>
      ),
      cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{money(p.avgPrice)}</span>,
    },
    { key: 'total', header: 'Tiền đã mua', align: 'right', cell: (p) => <span className="whitespace-nowrap tabular-nums text-ink-muted">{money(p.totalAmount)}</span> },
  ];

  /** Bấm vào món: từng lần nhập, mới nhất trước, mỗi lần so với lần mua trước đó. */
  const purchaseHistory = (p: SupplierPrice) => (
    <div className="overflow-x-auto">
      <div className="mb-2 text-small font-medium text-ink-muted">Các lần nhập {p.rawMaterialName.toLowerCase()} ({num(p.history.length)} lần)</div>
      <table className="w-full min-w-[520px] text-small">
        <thead>
          <tr className="text-left text-micro uppercase tracking-wide text-ink-faint">
            <th className="py-1 pr-3 font-semibold">Ngày hàng về</th>
            <th className="py-1 pr-3 font-semibold">Mã phiếu</th>
            <th className="py-1 pr-3 text-right font-semibold">Số lượng</th>
            <th className="py-1 pr-3 text-right font-semibold">Đơn giá</th>
            <th className="py-1 text-right font-semibold">Thành tiền</th>
          </tr>
        </thead>
        <tbody>
          {p.history.map((h, i) => (
            <tr key={`${h.receiptId}-${i}`} className="border-t border-line/70">
              <td className="py-1.5 pr-3 tabular-nums text-ink">{date(h.purchasedOn)}</td>
              <td className="py-1.5 pr-3"><Link to={`/receipts/${h.receiptId}`} className="num text-primary hover:underline">{h.receiptCode}</Link></td>
              <td className="whitespace-nowrap py-1.5 pr-3 text-right tabular-nums text-ink">{num(h.qty)} {unitLabel(p.unit)}</td>
              <td className="whitespace-nowrap py-1.5 pr-3 text-right">
                <div className="flex items-center justify-end gap-2">
                  <PriceChange price={h.unitPrice} previous={p.history[i + 1]?.unitPrice ?? null} />
                  <span className="font-medium tabular-nums text-ink">{money(h.unitPrice)}</span>
                </div>
              </td>
              <td className="whitespace-nowrap py-1.5 text-right tabular-nums text-ink-muted">{money(h.amount)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );

  const contactFields: { key: string; icon: LucideIcon; label: string; value: ReactNode }[] = [
    { key: 'contact', icon: UserRound, label: 'Người liên hệ', value: s.contactName },
    { key: 'phone', icon: Phone, label: 'Điện thoại', value: s.phone && <span className="num">{formatPhone(s.phone)}</span> },
    { key: 'email', icon: Mail, label: 'Email', value: s.email },
    { key: 'address', icon: MapPin, label: 'Địa chỉ', value: s.address },
    { key: 'tax', icon: FileText, label: 'Mã số thuế', value: s.taxCode && <span className="num">{s.taxCode}</span> },
  ];
  const contactRows = contactFields.filter((f) => f.value).map((f) => <ContactRow key={f.key} icon={f.icon} label={f.label}>{f.value}</ContactRow>);
  const missing = contactFields.filter((f) => !f.value).map((f) => f.label.toLowerCase());

  const tabs: { key: Tab; label: string }[] = [
    // Cùng số với ô "Phiếu nhập" (mọi phiếu, kể cả đã hủy); không đổi theo bộ lọc của thẻ.
    { key: 'history', label: `Lịch sử nhập hàng (${num(allReceipts)})` },
    { key: 'prices', label: `Giá mua từng món (${num(prices.data?.length ?? 0)})` },
  ];

  return (
    <>
      <PageHeader
        breadcrumb={<><Link to="/suppliers" className="hover:underline">Nhà cung cấp</Link> / <span className="num">{s.code}</span></>}
        title={
          <span className="flex flex-wrap items-center gap-2">
            {s.name}
            <Chip tone={type.tone}>{type.label}</Chip>
            <Chip tone={s.isActive ? 'green' : 'neutral'}>{s.isActive ? 'Đang hợp tác' : 'Ngừng hợp tác'}</Chip>
          </span>
        }
        actions={
          <>
            <LinkButton to={`/receipts?supplierId=${s.id}`} icon={<ExternalLink size={14} />}>Xem ở Nhập kho</LinkButton>
            {canManage && <Button icon={<Pencil size={14} />} onClick={() => setEditing(true)}>Sửa</Button>}
          </>
        }
      />

      <StatGrid>
        <StatCard
          label="Phiếu nhập"
          value={
num(allReceipts)
          }
          hint={`${num(summary.completedCount)} đã nhập · ${num(summary.pendingCount)} đang chờ${summary.cancelledCount ? ` · ${num(summary.cancelledCount)} đã hủy` : ''}`}
          onClick={() => show('history', 'all')}
        />
        <StatCard
          label="Tổng tiền đã mua"
          value={money(summary.totalAmount)}
          hint="Bấm để xem các phiếu đã nhập"
          onClick={() => show('history', 'completed', { status: 'completed' })}
        />
        <StatCard
          label="Lần nhập gần nhất"
          value={summary.lastReceiptAt ? date(summary.lastReceiptAt) : '—'}
          hint={summary.firstReceiptAt ? `Lần đầu ${date(summary.firstReceiptAt)}` : 'Chưa nhập lần nào'}
          onClick={() => show('history', 'latest')}
        />
        <StatCard
          label="Đang quá hẹn"
          value={num(summary.overdueCount)}
          tone={summary.overdueCount > 0 ? 'warning' : undefined}
          hint={`${num(summary.pendingCount)} phiếu đang chờ giao`}
          onClick={() => (summary.overdueCount > 0 ? show('history', 'overdue', { delivery: 'overdue' }) : show('history', 'pending'))}
        />
      </StatGrid>

      <div className="grid items-start gap-4 lg:grid-cols-[340px_1fr]">
        <div className="space-y-4">
          <DeliveryCard d={summary.delivery} overdue={summary.overdueCount} onShowOverdue={() => show('history', 'overdue', { delivery: 'overdue' })} />
          <Card title="Liên hệ">
            {/* Chỉ hiện mục đã có; mục trống gom vào một dòng nhạt ở cuối để thẻ gọn. */}
            {contactRows.length > 0 ? (
              <ul className="space-y-3">{contactRows}</ul>
            ) : (
              <p className="text-ink-muted">Chưa có thông tin liên hệ.</p>
            )}
            {s.note && (
              <div className="mt-4 flex gap-2 rounded-md bg-rowalt px-3 py-2.5">
                <StickyNote size={15} className="mt-0.5 shrink-0 text-ink-faint" aria-hidden />
                <p className="min-w-0 whitespace-pre-line break-words text-ink">{s.note}</p>
              </div>
            )}
            {missing.length > 0 && <p className="mt-3 text-small text-ink-faint">Chưa có: {missing.join(', ')}</p>}
          </Card>
        </div>

        <div ref={tabsRef} className="scroll-mt-4">
        <Card flush>
          <Tabs label="Lịch sử mua bán với nhà cung cấp" tabs={tabs} value={tab} onChange={(next) => { setTab(next); setMoneyView(false); }} />
          {tab === 'history' ? (
            <>
              <FilterBar>
                <FilterSelect label="Trạng thái" value={filter.status} onChange={(v) => changeFilter({ status: v })}>{enumOptions(receiptStatusMeta)}</FilterSelect>
                <FilterSelect label="Giao hàng" value={filter.delivery} onChange={(v) => changeFilter({ delivery: v })}>{enumOptions(deliveryFilterLabels)}</FilterSelect>
                <div className="flex w-full flex-wrap items-center gap-2 sm:w-auto" role="group" aria-label="Khoảng ngày">
                  <DateInput
                    aria-label="Từ ngày"
                    className="w-[150px]"
                    value={filter.from}
                    max={filter.to || undefined}
                    onChange={(v) => changeFilter(v && filter.to && v > filter.to ? { from: v, to: '' } : { from: v })}
                  />
                  <span className="text-small text-ink-muted">→</span>
                  <DateInput
                    aria-label="Đến ngày"
                    className="w-[150px]"
                    value={filter.to}
                    min={filter.from || undefined}
                    onChange={(v) => changeFilter(v && filter.from && v < filter.from ? { to: v, from: '' } : { to: v })}
                  />
                  <InfoTip label="Ngày dùng để lọc">
                    <span className="block">Phiếu đã nhập: theo ngày hàng về.</span>
                    <span className="block">Phiếu đã hủy: theo ngày hủy.</span>
                    <span className="block">Phiếu đang chờ: theo ngày lập phiếu.</span>
                  </InfoTip>
                </div>
              </FilterBar>
              <DataTable
                columns={historyColumns}
                rows={history.data?.items}
                rowKey={(r) => r.id}
                loading={history.isLoading}
                error={history.error}
                onRetry={history.refetch}
                emptyText={
                  filter.status === 'completed' && !filter.delivery && !filter.from && !filter.to
                    ? 'Chưa có phiếu nào đã nhập kho từ nhà cung cấp này, nên tổng tiền đã mua là 0 ₫'
                    : filter.status || filter.delivery || filter.from || filter.to
                      ? 'Không có phiếu nào khớp bộ lọc'
                      : 'Chưa có phiếu nhập nào từ nhà cung cấp này'
                }
                rowClassName={(r) => {
                  const hit =
                    flash?.kind === 'all' ||
                    (flash?.kind === 'latest' && r.status !== 'cancelled' && (r.completedAt ?? r.receivedAt) === summary.lastReceiptAt) ||
                    (flash?.kind === 'overdue' && r.delivery?.status === 'overdue') ||
                    (flash?.kind === 'pending' && r.status === 'pending') ||
                    (flash?.kind === 'completed' && r.status === 'completed');
                  // Màu hiện lên rồi nhạt dần về như thường (transition), không dùng hiệu ứng nhấp nháy liên tục.
                  return `transition-colors duration-700 ${hit ? FLASH_BG[r.status] ?? 'bg-blue-bg' : ''}`;
                }}
              />
              {showTotal && footerTotal && (history.data?.total ?? 0) > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 border-t border-line bg-rowalt px-4 py-2.5">
                  <span className="text-ink-muted">
                    Cộng {num(footerTotal.count)} phiếu đã nhập kho
                    {filter.from || filter.to ? ` (${filter.from ? `từ ${date(filter.from)}` : ''}${filter.from && filter.to ? ' ' : ''}${filter.to ? `đến ${date(filter.to)}` : ''})` : ''}
                    {filter.status !== 'completed' && <span className="text-ink-faint"> · phiếu đang chờ và đã hủy chưa có tiền</span>}
                  </span>
                  <span className="whitespace-nowrap font-semibold tabular-nums text-ink">{money(footerTotal.amount)}</span>
                </div>
              )}
              {history.data && <Pagination page={history.data.page} pageSize={history.data.pageSize} total={history.data.total} onChange={setPage} />}
            </>
          ) : (
            <>
              <DataTable
                columns={priceColumns}
                rows={prices.data}
                rowKey={(p) => p.rawMaterialId}
                expandable={purchaseHistory}
                expandOnRowClick
                loading={prices.isLoading}
                error={prices.error}
                onRetry={prices.refetch}
                emptyText="Chưa mua nguyên liệu nào từ nhà cung cấp này. Giá chỉ có sau khi phiếu nhập được nhập kho kèm đơn giá."
              />
            </>
          )}
        </Card>
        </div>
      </div>

      <SupplierFormModal open={editing} supplier={s} onClose={() => setEditing(false)} />
    </>
  );
}
