import { Fragment, useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent } from 'react';
import { Check, ChevronDown, Plus, Search } from 'lucide-react';
import { GOODS_GROUPS, goodsGroupMeta, supplierTypeMeta, type GoodsGroup } from '@/shared/domain/enums';
import { Chip } from '@/shared/ui';
import type { SupplierOption } from '../types';
import type { PickerSuggestion } from './SupplierSuggestions';

/** Bỏ dấu + viết thường: gõ "hoa binh" vẫn ra "Hòa Bình", gõ "004" ra NCC-004. */
const NO_SUGGESTIONS: PickerSuggestion[] = [];
const NO_GROUPS: GoodsGroup[] = [];
const TONE: Record<PickerSuggestion['tone'], string> = { green: 'text-green-fg', amber: 'text-amber-fg', red: 'text-red-fg', muted: 'text-ink-faint' };
const fold = (s: string) => s.normalize('NFD').replace(/\p{M}+/gu, '').replace(/đ/gi, 'd').toLowerCase();

interface Props {
  value: string;
  options: SupplierOption[];
  onChange: (id: string) => void;
  /** Bấm "Thêm … làm nhà cung cấp mới" khi gõ không ra kết quả. */
  onCreate?: (name: string) => void;
  onBlur?: () => void;
  placeholder?: string;
  /**
   * Nhà cung cấp gợi ý (đã xếp, tốt nhất trước) kèm dòng chi tiết như "Giao không trễ 90% · 25.000 ₫/kg".
   * Khi chưa gõ gì, nhóm này nằm trên đầu danh sách.
   */
  suggested?: PickerSuggestion[];
  /** Nhóm hàng của các nguyên liệu trong khung: chỉ hiện nhà cung cấp được đánh dấu bán đủ các nhóm này. */
  requireGroups?: GoodsGroup[];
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
export function SupplierPicker({ value, options, onChange, onCreate, onBlur, placeholder = 'Gõ tên hoặc mã nhà cung cấp...', suggested = NO_SUGGESTIONS, requireGroups = NO_GROUPS, ...field }: Props) {
  const listId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLUListElement>(null);
  const [open, setOpen] = useState(false);
  /** null = không gõ gì, ô hiện tên đang chọn. */
  const [query, setQuery] = useState<string | null>(null);
  const [active, setActive] = useState(0);
  const [pos, setPos] = useState<{ left: number; width: number; top?: number; bottom?: number; maxHeight: number } | null>(null);

  const selected = options.find((s) => String(s.id) === value);
  const groupNames = requireGroups.map((g) => (g === 'cold' ? 'hải sản' : goodsGroupMeta[g].label)).join(', ');
  const ordered = useMemo(() => {
    // BE đôi khi serialize boolean isActive → active; thiếu field thì coi như đang hợp tác.
    // Chỉ nhà cung cấp bán đủ nhóm hàng của các món trong khung (sai nhóm thì không chọn được).
    const pool = options.filter(
      (s) => ((s.isActive ?? (s as { active?: boolean }).active ?? true) || String(s.id) === value) && requireGroups.every((g) => s.goodsGroups?.includes(g)),
    );
    const q = fold(query ?? '').trim();
    if (q) return { list: pool.filter((s) => fold(`${s.name} ${s.code}`).includes(q)), headings: new Map<number, string>() };
    // Chưa gõ: gợi ý theo lịch sử → các nhà cung cấp còn lại cùng nhóm.
    const top = suggested.map((x) => pool.find((s) => s.id === x.id)).filter((s): s is SupplierOption => !!s);
    const rest = pool.filter((s) => !top.includes(s));
    const headings = new Map<number, string>();
    if (top.length) headings.set(0, 'Từng bán nguyên liệu này');
    if (top.length && rest.length) headings.set(top.length, requireGroups.length ? `Cũng bán ${groupNames}` : 'Nhà cung cấp khác');
    return { list: [...top, ...rest], headings };
  }, [options, value, query, suggested, requireGroups, groupNames]);
  const choices = ordered.list;
  const suggestionOf = (id: number) => suggested.find((x) => x.id === id);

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
  /** Bấm lại đúng nhà cung cấp đang chọn → bỏ chọn. */
  const pick = (s: SupplierOption) => {
    onChange(String(s.id) === value ? '' : String(s.id));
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
          // Xóa hết chữ trong ô → bỏ chọn nhà cung cấp.
          if (!e.target.value.trim() && value) onChange('');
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
            const sug = suggestionOf(s.id);
            const heading = ordered.headings.get(i);
            return (
              <Fragment key={s.id}>
              {heading && (
                <li role="presentation" className={`px-2.5 pb-1 pt-2 text-small font-medium text-ink-muted ${i > 0 ? 'mt-1 border-t border-line' : ''}`}>
                  {heading}
                </li>
              )}
              <li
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
                  <span className="flex items-center gap-1.5 leading-5">
                    <span className="truncate font-semibold text-ink">{s.name}</span>
                    {sug?.best && <span className="shrink-0 rounded-sm bg-green-bg px-1.5 text-micro font-medium leading-4 text-green-fg">Đứng đầu</span>}
                  </span>
                  <span className="mt-1 flex flex-wrap items-center gap-1.5">
                    <span className="num text-small text-ink-muted">{s.code}</span>
                    <span className="text-small text-ink-faint" aria-hidden>|</span>
                    <span className="text-small text-ink-muted">{supplierTypeMeta[s.supplierType]?.label ?? 'Khác'}</span>
                    {!s.isActive && <Chip tone="red">Ngừng hợp tác</Chip>}
                    {s.goodsGroups?.length ? (
                      <>
                        <span className="text-small text-ink-faint" aria-hidden>|</span>
                        {GOODS_GROUPS.filter((g) => s.goodsGroups.includes(g)).map((g) => (
                          <Chip key={g} tone={goodsGroupMeta[g].tone}>{g === 'cold' ? 'Hải sản' : goodsGroupMeta[g].label}</Chip>
                        ))}
                      </>
                    ) : null}
                  </span>
                  {sug && <span className={`mt-0.5 block text-small leading-4 ${TONE[sug.tone]}`}>{sug.detail}</span>}
                </span>
              </li>
              </Fragment>
            );
          })}
          {choices.length === 0 && (
            <li role="presentation" className="px-3 py-2 text-small text-ink-muted">
              {typed ? (
                <>Không có nhà cung cấp nào khớp “{typed}”{requireGroups.length ? <> trong số nhà cung cấp bán {groupNames}</> : null}.</>
              ) : requireGroups.length ? (
                <>Chưa có nhà cung cấp nào bán {groupNames}. Vào trang Nhà cung cấp tick thêm nhóm hàng, hoặc thêm nhà cung cấp mới.</>
              ) : (
                'Chưa có nhà cung cấp nào đang hợp tác.'
              )}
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
