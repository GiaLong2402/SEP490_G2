import './IconAction.css'

/**
 * Nút thao tác chỉ có icon; rê chuột / focus bàn phím thì hiện nhãn chữ bên dưới
 * (giống RowAction bên web nội bộ). Nhãn cũng là aria-label cho trình đọc màn hình.
 *
 * @param {{ label: string, danger?: boolean, primary?: boolean, tipAlign?: 'center' | 'end' }} props
 */
export default function IconAction({
  label,
  danger = false,
  primary = false,
  tipAlign = 'center',
  className = '',
  children,
  ...rest
}) {
  const tone = primary ? ' is-primary' : danger ? ' is-danger' : ''
  return (
    <button type="button" aria-label={label} className={`icon-action${tone} ${className}`.trim()} {...rest}>
      {children}
      <span className={`icon-action__tip is-${tipAlign}`} aria-hidden="true">
        {label}
      </span>
    </button>
  )
}
