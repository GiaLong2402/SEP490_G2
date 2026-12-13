import { useEffect, useId, useMemo, useRef, useState, type ReactNode } from 'react';
import { ChevronDown } from 'lucide-react';
import { foldText } from '@/shared/lib/format';

export interface SearchSelectOption {
  code: string;
  name: string;
}

/** Tô đậm phần khớp — foldText giữ nguyên độ dài nên vị trí khớp trên chuỗi gốc là đúng. */
function highlight(text: string, query: string): ReactNode {
  const q = query.trim();
  if (!q) return text;
  const at = foldText(text).indexOf(foldText(q));
  if (at < 0) return text;
  return (
    <>
      {text.slice(0, at)}
      <strong className="font-semibold text-ink">{text.slice(at, at + q.length)}</strong>
      {text.slice(at + q.length)}
    </>
  );
}

type Props = {
  id?: string;
  value: string;
  options: SearchSelectOption[];
  onChange: (code: string) => void;
  placeholder?: string;
  disabled?: boolean;
  emptyText?: string;
  'aria-invalid'?: boolean;
  'aria-describedby'?: string;
};

/**
 * Ô chọn có gõ để lọc (combobox): không dấu, không phân biệt hoa thường, khớp giữa chuỗi.
 * Dùng trong <Field> như Select (Field truyền id + aria-*).
 */
export function SearchSelect({
  id,
  value,
  options,
  onChange,
  placeholder,
  disabled = false,
  emptyText = 'Không tìm thấy',
  ...aria
}: Props) {
  const autoId = useId();
  const inputId = id ?? `ss-${autoId}`;
  const listId = `${inputId}-list`;
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const listRef = useRef<HTMLUListElement>(null);

  const selected = options.find((o) => o.code === value);
  const filtered = useMemo(() => {
    const q = foldText(query.trim());
    return q ? options.filter((o) => foldText(o.name).includes(q)) : options;
  }, [options, query]);

  useEffect(() => {
    if (!open) return;
    listRef.current?.querySelector(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' });
  }, [active, open]);

  const openList = () => {
    if (disabled) return;
    setQuery('');
    const i = options.findIndex((o) => o.code === value);
    setActive(i >= 0 ? i : 0);
    setOpen(true);
  };
  const close = () => {
    setOpen(false);
    setQuery('');
  };
  const pick = (opt?: SearchSelectOption) => {
    if (opt) onChange(opt.code);
    close();
  };

  return (
    <div className="relative min-w-0">
      <input
        id={inputId}
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={open && filtered[active] ? `${listId}-${active}` : undefined}
        {...aria}
        autoComplete="off"
        disabled={disabled}
        className={`field-control w-full truncate pr-8 ${open ? 'cursor-text' : 'cursor-pointer'}`}
        placeholder={open ? selected?.name || placeholder : placeholder}
        value={open ? query : selected?.name ?? ''}
        onFocus={openList}
        onClick={() => !open && openList()}
        onBlur={close}
        onChange={(e) => {
          setQuery(e.target.value);
          setActive(0);
          if (!open) setOpen(true);
        }}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault();
            if (!open) return openList();
            const step = e.key === 'ArrowDown' ? 1 : -1;
            setActive((i) => Math.min(Math.max(i + step, 0), Math.max(filtered.length - 1, 0)));
          } else if (e.key === 'Enter' && open) {
            e.preventDefault();
            pick(filtered[active]);
          } else if (e.key === 'Escape' && open) {
            // Esc đóng danh sách trước, không đóng luôn modal chứa nó.
            e.preventDefault();
            e.stopPropagation();
            close();
          } else if (e.key === 'Tab') {
            close();
          }
        }}
      />
      <ChevronDown
        size={16}
        aria-hidden
        className={`pointer-events-none absolute right-2.5 top-1/2 -translate-y-1/2 text-ink-faint transition-transform ${open ? 'rotate-180' : ''}`}
      />
      {open && (
        <ul
          id={listId}
          ref={listRef}
          role="listbox"
          className="absolute left-0 right-0 top-full z-30 mt-1 max-h-60 overflow-y-auto rounded-md border border-line bg-card p-1 shadow-pop"
        >
          {filtered.length === 0 ? (
            <li className="px-2.5 py-2 text-small text-ink-muted">{emptyText}</li>
          ) : (
            filtered.map((o, i) => (
              <li
                key={o.code}
                id={`${listId}-${i}`}
                data-index={i}
                role="option"
                aria-selected={o.code === value}
                className={`cursor-pointer rounded px-2.5 py-1.5 text-body ${i === active ? 'bg-rowalt' : ''} ${o.code === value ? 'font-medium text-primary' : 'text-ink'}`}
                onMouseDown={(e) => {
                  e.preventDefault();
                  pick(o);
                }}
                onMouseEnter={() => setActive(i)}
              >
                {highlight(o.name, query)}
              </li>
            ))
          )}
        </ul>
      )}
    </div>
  );
}
