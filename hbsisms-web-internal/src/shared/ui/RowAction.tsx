import { useEffect, useRef, useState, type ButtonHTMLAttributes, type ReactNode } from 'react';

interface RowActionProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'disabled'> {
  /** Chữ hiện khi rê chuột / focus, cũng là nhãn cho trình đọc màn hình (ghi đè bằng aria-label nếu cần chi tiết hơn). */
  label: string;
  /** Hành động chính: ô nền màu chính. */
  primary?: boolean;
  /** Hành động xóa / hủy: rê chuột vào chuyển đỏ nhạt. */
  danger?: boolean;
  /** Có lý do thì nút bị khóa: nhãn hover thành 2 tầng, dòng đậm "Không thể …" và dòng lý do bên dưới. */
  disabledReason?: string;
  /** Dòng đậm khi nút bị khóa; mặc định "Không thể <nhãn>". */
  disabledTitle?: string;
  children: ReactNode;
}

/**
 * Nút thao tác chỉ có biểu tượng ở cột cuối bảng. Rê chuột / focus bàn phím thì hiện nhãn chữ ngay dưới biểu tượng
 * (mờ dần), không che các nút bên cạnh. Nhãn dùng position: fixed nên không bị khung cuộn của bảng cắt; gần đáy
 * màn hình thì lật lên trên. Nút khóa dùng aria-disabled (không dùng disabled) để vẫn rê chuột xem được lý do.
 */
export function RowAction({ label, primary, danger, disabledReason, disabledTitle, children, className = '', onClick, 'aria-label': ariaLabel, ...rest }: RowActionProps) {
  const ref = useRef<HTMLButtonElement>(null);
  const [tip, setTip] = useState<{ x: number; y: number; up: boolean; alignRight: boolean } | null>(null);
  const [shown, setShown] = useState(false);
  const locked = !!disabledReason;
  const lockTitle = disabledTitle ?? `Không thể ${label.toLowerCase()}`;
  const text = locked ? `${lockTitle}. ${disabledReason}` : label;
  useEffect(() => {
    if (!tip) return setShown(false);
    const id = requestAnimationFrame(() => setShown(true));
    return () => cancelAnimationFrame(id);
  }, [tip]);
  const show = () => {
    const r = ref.current?.getBoundingClientRect();
    if (!r) return;
    const up = window.innerHeight - r.bottom < 40;
    // Sát mép phải: canh nhãn theo mép phải của nút để nhãn không bị ép hẹp / tràn khỏi màn hình.
    const alignRight = window.innerWidth - r.right < 170;
    setTip({ x: alignRight ? window.innerWidth - r.right : r.left + r.width / 2, y: up ? r.top - 6 : r.bottom + 6, up, alignRight });
  };
  const hide = () => setTip(null);
  const tone = locked
    ? 'cursor-not-allowed text-ink-muted opacity-40'
    : primary
      ? 'bg-primary text-white hover:bg-primary-hover'
      : danger
        ? 'text-ink-muted hover:bg-red-bg hover:text-red-fg'
        : 'text-ink-muted hover:bg-rowalt hover:text-ink';
  return (
    <>
      <button
        ref={ref}
        type="button"
        aria-label={locked ? text : (ariaLabel ?? label)}
        aria-disabled={locked || undefined}
        className={`inline-flex h-8 w-8 items-center justify-center rounded-md transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40 ${tone} ${className}`}
        onMouseEnter={show}
        onMouseLeave={hide}
        onFocus={show}
        onBlur={hide}
        onClick={(e) => {
          if (locked) return;
          onClick?.(e);
        }}
        {...rest}
      >
        {children}
      </button>
      {tip && (
        <span
          aria-hidden
          style={tip.alignRight ? { right: tip.x, top: tip.y } : { left: tip.x, top: tip.y }}
          className={`pointer-events-none fixed z-50 rounded-md bg-ink text-left text-card shadow-pop transition-opacity duration-150 ${locked ? 'w-60 px-3 py-2' : 'w-max whitespace-nowrap px-2 py-1'} ${tip.alignRight ? '' : '-translate-x-1/2'} ${tip.up ? '-translate-y-full' : ''} ${shown ? 'opacity-100' : 'opacity-0'}`}
        >
          {locked ? (
            <>
              <span className="block text-small font-semibold leading-5">{lockTitle}</span>
              <span className="mt-0.5 block text-small font-normal leading-5 text-card/75">{disabledReason}</span>
            </>
          ) : (
            <span className="text-small font-medium">{label}</span>
          )}
        </span>
      )}
    </>
  );
}
