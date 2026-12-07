import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { Check, ChevronDown, Plus, Search } from 'lucide-react';
import { supplierTypeMeta } from '@/shared/domain/enums';
import type { SupplierOption } from '../types';

/** Bỏ dấu + viết thường: gõ "hoa binh" vẫn ra "Hòa Bình", gõ "004" ra NCC-004. */
const fold = (s: string) => s.normalize('NFD').replace(/\p{M}+/gu, '').replace(/đ/gi, 'd').toLowerCase();

interface Props {
  value: string;
  options: SupplierOption[];
  onChange: (id: string) => void;
  /** Bấm "Thêm … làm nhà cung cấp mới" khi gõ không ra kết quả. */
  onCreate?: (name: string) => void;
  onBlur?: () => void;
  placeholder?: string;
  /** id / aria-* do <Field> truyền xuống. */
  id?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
}

/**
 * Ô chọn nhà cung cấp gõ để lọc (combobox). Gõ tên / mã / không dấu đều tìm được; vẫn bấm mũi tên để
 * xem cả danh sách. Chỉ hiện nhà cung cấp đang hợp tác (và nhà cung cấp đang chọn nếu đã ngừng).
 * Danh sách nổi dùng position: fixed để không bị khung cuộn của hộp thoại cắt mất.
 */
export function SupplierPicker({ value, options, onChange, onCreate, onBlur, placeholder = 'Gõ tên hoặc mã nhà cung cấp...', ...field }: Props) {
  const listId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  const [open, setOpen] = useState(false);
  /** null = không gõ gì, ô hiện tên đang chọn. */
  const [query, setQuery] = useState<string | null>(null);
  const [active, setActive] = useState(0);
  const [pos, setPos] = useState<{ left: number; width: number; top?: number; bottom?: number; maxHeight: number } | null>(null);

  const selected = options.find((s) => String(s.id) === value);
  const choices = useMemo(() => {
    // BE đôi khi serialize boolean isActive → active; thiếu field thì coi như đang hợp tác.
    const pool = options.filter((s) => (s.isActive ?? (s as { active?: boolean }).active ?? true) || String(s.id) === value);
    const q = fold(query ?? '').trim();
    return q ? pool.filter((s) => fold(`${s.name} ${s.code}`).includes(q)) : pool;
  }, [options, value, query]);

  const place = () => {
    const el = inputRef.current;
    if (!el) return;
    const r = el.getBoundingClientRect();
    const below = window.innerHeight - r.bottom - 8;
    const above = r.top - 8;
    const up = below < 200 && above > below;
    setPos({
      left: r.left,
      width: r.width,
      ...(up ? { bottom: window.innerHeight - r.top + 4 } : { top: r.bottom + 4 }),
      maxHeight: Math.max(120, Math.min(288, (up ? above : below) - 4)),
    });
  };
  useLayoutEffect(() => {
    if (!open) return;
    place();
    const onMove = () => place();
    window.addEventListener('resize', onMove);
    window.addEventListener('scroll', onMove, true);
    return () => {
      window.removeEventListener('resize', onMove);
      window.removeEventListener('scroll', onMove, true);
    };
  }, [open]);
  useEffect(() => {
    if (!open) return;
    listRef.current?.querySelector<HTMLElement>(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active, open]);

  const openList = () => {
    const i = choices.findIndex((s) => String(s.id) === value);
    setActive(i >= 0 ? i : 0);
    setOpen(true);
  };
  const close = () => {
    setOpen(false);
    setQuery(null);
  };
  const pick = (s: SupplierOption) => {
    onChange(String(s.id));
    close();
  };

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault();
      if (!open) return openList();
      const step = e.key === 'ArrowDown' ? 1 : -1;
      setActive((i) => (choices.length ? (i + step + choices.length) % choices.length : 0));
    } else if (e.key === 'Enter') {
      if (!open) return;
      // Không cho Enter gửi form khi đang chọn trong danh sách.
      e.preventDefault();
      if (choices[active]) pick(choices[active]);
      else if (onCreate && query?.trim()) {
        onCreate(query.trim());
        close();
      }
    } else if (e.key === 'Escape' && open) {
      // Chỉ đóng danh sách, không đóng hộp thoại.
      e.preventDefault();
      e.stopPropagation();
      close();
    }
  };

  const typed = query?.trim() ?? '';
  const activeId = open && choices[active] ? `${listId}-${choices[active].id}` : undefined;

  return (
    <div className="relative">
      <Search size={14} aria-hidden className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-ink-faint" />
      <input
        ref={inputRef}
        {...field}
        type="text"
        role="combobox"
        aria-autocomplete="list"
        aria-expanded={open}
        aria-controls={listId}
        aria-activedescendant={activeId}
        autoComplete="off"
        className="field-control pl-8 pr-8"
        placeholder={placeholder}
        value={query ?? selected?.name ?? ''}
        onChange={(e) => {
          setQuery(e.target.value);
          setActive(0);
          setOpen(true);
        }}
        onFocus={(e) => {
          e.target.select();
          openList();
        }}
        onClick={() => !open && openList()}
        onBlur={() => {
          close();
          onBlur?.();
        }}
        onKeyDown={onKeyDown}
      />
      <button
        type="button"
        tabIndex={-1}
        aria-label={open ? 'Đóng danh sách nhà cung cấp' : 'Mở danh sách nhà cung cấp'}
        className="absolute inset-y-0 right-0 flex w-8 items-center justify-center text-ink-muted hover:text-ink"
        onMouseDown={(e) => e.preventDefault()}
        onClick={() => {
          if (open) close();
          else {
            inputRef.current?.focus();
            openList();
          }
        }}
      >
        <ChevronDown size={15} aria-hidden className={`transition-transform duration-150 ${open ? 'rotate-180' : ''}`} />
      </button>

      {open && pos && (
        <ul
          ref={listRef}
          id={listId}
          role="listbox"
          aria-label="Nhà cung cấp"
          style={{ position: 'fixed', left: pos.left, width: pos.width, top: pos.top, bottom: pos.bottom, maxHeight: pos.maxHeight }}
          className="z-50 overflow-y-auto rounded-md border border-line bg-card py-1 shadow-pop"
          // Giữ con trỏ trong ô khi bấm vào danh sách.
          onMouseDown={(e) => e.preventDefault()}
        >
          {choices.map((s, i) => {
            const isSelected = String(s.id) === value;
            return (
              <li
                key={s.id}
                id={`${listId}-${s.id}`}
                data-index={i}
                role="option"
                aria-selected={isSelected}
                className={`flex cursor-pointer items-start gap-2 px-2.5 py-1.5 ${i === active ? 'bg-primary-soft' : ''}`}
                onMouseEnter={() => setActive(i)}
                onClick={() => pick(s)}
              >
                <span className="mt-0.5 w-4 shrink-0 text-primary">{isSelected && <Check size={14} aria-hidden />}</span>
                <span className="min-w-0 flex-1">
                  <span className={`block leading-5 text-ink ${isSelected ? 'font-medium' : ''}`}>{s.name}</span>
                  <span className="block text-small leading-4 text-ink-muted">
                    <span className="num">{s.code}</span> · {supplierTypeMeta[s.supplierType]?.label ?? 'Khác'}
                    {!s.isActive && <span className="text-red-fg"> · Ngừng hợp tác</span>}
                  </span>
                </span>
              </li>
            );
          })}
          {choices.length === 0 && (
            <li role="presentation" className="px-3 py-2 text-small text-ink-muted">
              {typed ? <>Không có nhà cung cấp nào khớp “{typed}”.</> : 'Chưa có nhà cung cấp nào đang hợp tác.'}
              {onCreate && (
                <button
                  type="button"
                  className="mt-1.5 flex items-center gap-1 font-medium text-primary hover:underline"
                  onClick={() => {
                    onCreate(typed);
                    close();
                  }}
                >
                  <Plus size={13} aria-hidden /> {typed ? <>Thêm “{typed}” làm nhà cung cấp mới</> : 'Thêm nhà cung cấp mới'}
                </button>
              )}
            </li>
          )}
        </ul>
      )}
    </div>
  );
}
