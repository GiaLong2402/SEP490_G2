import { Fragment, useState, type ReactNode } from 'react';
import { ChevronDown, ChevronLeft, ChevronRight, Inbox, TriangleAlert } from 'lucide-react';
import { Button, IconButton } from './Button';

export interface Column<T> {
  key: string;
  header: ReactNode;
  cell: (row: T) => ReactNode;
  align?: 'left' | 'right' | 'center';
  width?: string;
  /** Ẩn trên màn hình hẹp để bảng vẫn đọc được (tương đương hideBelow: 'md'). */
  hideOnMobile?: boolean;
  /** Ẩn dưới breakpoint — ưu tiên hơn hideOnMobile khi cả hai được set. */
  hideBelow?: 'md' | 'lg' | 'xl';
  /** Ghim cột khi cuộn ngang (thường dùng cho mã / hành động). */
  sticky?: 'left' | 'right';
}

interface DataTableProps<T> {
  columns: Column<T>[];
  rows: T[] | undefined;
  rowKey: (row: T) => string | number;
  loading?: boolean;
  error?: unknown;
  onRetry?: () => void;
  emptyText?: string;
  emptyAction?: ReactNode;
  expandable?: (row: T) => ReactNode;
  /** Bấm vào dòng (trừ nút / liên kết trong dòng) cũng mở / thu gọn phần mở rộng. */
  expandOnRowClick?: boolean;
  footer?: ReactNode;
  /** Bấm vào dòng (trừ nút / liên kết / ô nhập trong dòng) — vd. mở trang chi tiết. */
  onRowClick?: (row: T) => void;
  /** Lớp thêm cho từng dòng — vd. tô màu nhấp nháy các dòng vừa được chỉ tới. */
  rowClassName?: (row: T) => string;
  /**
   * Bảng cố định chiều rộng khung: padding hẹp hơn, tiêu đề được xuống dòng.
   * Dùng trong modal hẹp để hiện đủ cột mà không cần cuộn ngang.
   */
  fit?: boolean;
}

export function DataTable<T>({ columns, rows, rowKey, loading, error, onRetry, emptyText = 'Chưa có dữ liệu', emptyAction, expandable, expandOnRowClick, footer, onRowClick, rowClassName, fit }: DataTableProps<T>) {
  const [expanded, setExpanded] = useState<Set<string | number>>(new Set());
  const colCount = columns.length + (expandable ? 1 : 0);
  const alignClass = (align?: Column<T>['align']) => (align === 'right' ? 'text-right' : align === 'center' ? 'text-center' : 'text-left');
  const hiddenClass = (c: Column<T>) => {
    const bp = c.hideBelow ?? (c.hideOnMobile ? 'md' : null);
    if (!bp) return '';
    return `hidden ${bp}:table-cell`;
  };
  const sticky = (c: Column<T>, surface: 'head' | 'body') => {
    if (!c.sticky) return '';
    const side = c.sticky === 'right' ? 'right-0' : 'left-0';
    const shadow = c.sticky === 'right' ? 'shadow-[-6px_0_8px_-6px_rgba(15,23,42,0.12)]' : 'shadow-[6px_0_8px_-6px_rgba(15,23,42,0.12)]';
    const bg = surface === 'head' ? 'bg-thead' : 'bg-card group-hover:bg-rowalt/60';
    return `sticky ${side} z-[1] ${bg} ${shadow}`;
  };

  const toggle = (key: string | number) =>
    setExpanded((prev) => {
      const next = new Set(prev);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });

  const cellPad = fit ? 'px-2' : 'px-3';
  const headWrap = fit ? 'whitespace-normal leading-tight' : 'whitespace-nowrap';

  return (
    <div className={fit ? 'overflow-x-hidden' : 'overflow-x-auto'} aria-busy={loading}>
      <table className={`w-full border-collapse text-small ${fit ? 'table-fixed' : ''}`}>
        <thead>
          <tr className="bg-thead text-ink-muted">
            {expandable && <th className="w-9" aria-label="Mở rộng" />}
            {columns.map((c) => (
              <th key={c.key} scope="col" style={c.width ? { width: c.width, minWidth: fit ? undefined : c.width } : undefined} className={`h-[34px] ${cellPad} text-micro font-semibold uppercase tracking-wide ${headWrap} ${alignClass(c.align)} ${hiddenClass(c)} ${sticky(c, 'head')}`}>
                {c.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {loading &&
            Array.from({ length: 6 }).map((_, i) => (
              <tr key={i} className="border-t border-line">
                <td colSpan={colCount} className={`h-[38px] ${cellPad}`}>
                  <div className="h-3 animate-pulse rounded bg-rowalt" style={{ width: `${88 - i * 7}%` }} />
                </td>
              </tr>
            ))}
          {!loading && !!error && (
            <tr>
              <td colSpan={colCount}>
                <ErrorState error={error} onRetry={onRetry} />
              </td>
            </tr>
          )}
          {!loading && !error && rows?.length === 0 && (
            <tr>
              <td colSpan={colCount} className={`${cellPad} py-10 text-center text-ink-muted`}>
                <Inbox size={22} className="mx-auto mb-2 text-ink-faint" aria-hidden />
                {emptyText}
                {emptyAction && <div className="mt-3">{emptyAction}</div>}
              </td>
            </tr>
          )}
          {!loading &&
            !error &&
            rows?.map((row) => {
              const key = rowKey(row);
              const isOpen = expanded.has(key);
              return (
                <Fragment key={key}>
                  <tr
                    className={`group border-t border-line hover:bg-rowalt/60 ${onRowClick || (expandable && expandOnRowClick) ? 'cursor-pointer' : ''} ${rowClassName?.(row) ?? ''}`}
                    onClick={
                      onRowClick || (expandable && expandOnRowClick)
                        ? (e) => {
                            if ((e.target as HTMLElement).closest('a, button, input, select, textarea, label')) return;
                            if (onRowClick) onRowClick(row);
                            else toggle(key);
                          }
                        : undefined
                    }
                  >
                    {expandable && (
                      <td className="pl-1.5">
                        <IconButton label={isOpen ? 'Thu gọn' : 'Mở rộng'} aria-expanded={isOpen} onClick={() => toggle(key)}>
                          <ChevronDown size={15} className={`transition-transform ${isOpen ? '' : '-rotate-90'}`} />
                        </IconButton>
                      </td>
                    )}
                    {columns.map((c) => (
                      <td key={c.key} className={`h-[38px] ${cellPad} py-1.5 ${alignClass(c.align)} ${hiddenClass(c)} ${sticky(c, 'body')}`}>
                        {c.cell(row)}
                      </td>
                    ))}
                  </tr>
                  {expandable && isOpen && (
                    <tr className="border-t border-line bg-canvas">
                      <td colSpan={colCount} className="px-4 py-3">
                        {expandable(row)}
                      </td>
                    </tr>
                  )}
                </Fragment>
              );
            })}
        </tbody>
        {footer && !loading && !error && <tfoot>{footer}</tfoot>}
      </table>
    </div>
  );
}

export function Pagination({ page, pageSize, total, onChange }: { page: number; pageSize: number; total: number; onChange: (page: number) => void }) {
  const pages = Math.max(1, Math.ceil(total / pageSize));
  const from = total === 0 ? 0 : (page - 1) * pageSize + 1;
  return (
    <nav aria-label="Phân trang" className="flex items-center justify-between gap-3 border-t border-line px-3 py-2 text-small text-ink-muted">
      <span>
        {from}–{Math.min(page * pageSize, total)} / {total}
      </span>
      <div className="flex items-center gap-1">
        <IconButton label="Trang trước" disabled={page <= 1} onClick={() => onChange(page - 1)}>
          <ChevronLeft size={15} />
        </IconButton>
        <span className="px-1 tabular-nums">
          {page} / {pages}
        </span>
        <IconButton label="Trang sau" disabled={page >= pages} onClick={() => onChange(page + 1)}>
          <ChevronRight size={15} />
        </IconButton>
      </div>
    </nav>
  );
}

export function ErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  return (
    <div role="alert" className="px-4 py-10 text-center text-body text-ink-muted">
      <TriangleAlert size={22} className="mx-auto mb-2 text-red-fg" aria-hidden />
      <p>{error instanceof Error ? error.message : 'Không tải được dữ liệu'}</p>
      {onRetry && (
        <Button className="mt-3" onClick={onRetry}>
          Thử lại
        </Button>
      )}
    </div>
  );
}

export function PageLoading() {
  return (
    <div aria-busy className="space-y-3">
      <div className="h-7 w-52 animate-pulse rounded bg-rowalt" />
      <div className="h-24 animate-pulse rounded-md bg-rowalt" />
      <div className="h-64 animate-pulse rounded-md bg-rowalt" />
    </div>
  );
}
