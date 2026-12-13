import { useEffect, useId, useMemo, useRef, useState } from 'react'
import Highlight from '@/components/ui/Highlight'
import { ChevronDownIcon } from '@/components/icons/Icons'
import { matchesText } from '@/utils/text'
import './SearchSelect.css'

/**
 * Ô chọn có gõ để lọc (combobox). Gõ không dấu, không phân biệt hoa thường, khớp giữa chuỗi.
 * options: [{ code, name }] · value: code đang chọn · onChange(code)
 */
export default function SearchSelect({
  id,
  value,
  options,
  onChange,
  placeholder,
  disabled = false,
  invalid = false,
  emptyText = 'Không tìm thấy',
  labelledBy,
}) {
  const autoId = useId()
  const inputId = id || `ss-${autoId}`
  const listId = `${inputId}-list`
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [active, setActive] = useState(0)
  const listRef = useRef(null)

  const selected = options.find((o) => o.code === value)
  const filtered = useMemo(
    () => (query.trim() ? options.filter((o) => matchesText(o.name, query)) : options),
    [options, query],
  )

  useEffect(() => {
    if (!open) return
    const el = listRef.current?.querySelector(`[data-index="${active}"]`)
    el?.scrollIntoView({ block: 'nearest' })
  }, [active, open])

  const openList = () => {
    if (disabled) return
    setQuery('')
    const i = options.findIndex((o) => o.code === value)
    setActive(i >= 0 ? i : 0)
    setOpen(true)
  }

  const close = () => {
    setOpen(false)
    setQuery('')
  }

  const pick = (opt) => {
    if (opt) onChange(opt.code)
    close()
  }

  const onKeyDown = (e) => {
    if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
      e.preventDefault()
      if (!open) return openList()
      const step = e.key === 'ArrowDown' ? 1 : -1
      setActive((i) => Math.min(Math.max(i + step, 0), Math.max(filtered.length - 1, 0)))
    } else if (e.key === 'Enter') {
      if (open) {
        e.preventDefault()
        pick(filtered[active])
      }
    } else if (e.key === 'Escape') {
      if (open) {
        e.preventDefault()
        e.stopPropagation()
        close()
      }
    } else if (e.key === 'Tab') {
      close()
    }
  }

  return (
    <div className={`search-select ${open ? 'is-open' : ''}`}>
      <input
        id={inputId}
        role="combobox"
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={open && filtered[active] ? `${listId}-${active}` : undefined}
        aria-labelledby={labelledBy}
        aria-invalid={invalid}
        autoComplete="off"
        disabled={disabled}
        placeholder={open ? selected?.name || placeholder : placeholder}
        value={open ? query : selected?.name || ''}
        onFocus={openList}
        onClick={() => !open && openList()}
        onBlur={close}
        onChange={(e) => {
          setQuery(e.target.value)
          setActive(0)
          if (!open) setOpen(true)
        }}
        onKeyDown={onKeyDown}
      />
      <ChevronDownIcon size={18} className="search-select__chevron" />
      {open && (
        <ul id={listId} role="listbox" ref={listRef} className="search-select__list">
          {filtered.length === 0 ? (
            <li className="search-select__empty">{emptyText}</li>
          ) : (
            filtered.map((o, i) => (
              <li
                key={o.code}
                id={`${listId}-${i}`}
                data-index={i}
                role="option"
                aria-selected={o.code === value}
                className={`search-select__option${i === active ? ' is-active' : ''}${o.code === value ? ' is-selected' : ''}`}
                onMouseDown={(e) => {
                  e.preventDefault()
                  pick(o)
                }}
                onMouseEnter={() => setActive(i)}
              >
                <Highlight text={o.name} query={query} />
              </li>
            ))
          )}
        </ul>
      )}
    </div>
  )
}
