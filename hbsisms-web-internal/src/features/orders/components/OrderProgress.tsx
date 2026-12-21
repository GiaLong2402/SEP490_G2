import { Check } from 'lucide-react';
import { orderStateMeta, type OrderState } from '@/shared/domain/enums';

/** Luồng giao một lần (mặc định). Chỉ chèn “Giao một phần” khi đơn đang ở trạng thái đó. */
const BASE_FLOW: OrderState[] = ['pending', 'confirmed', 'preparing', 'to_ship', 'delivered', 'completed'];
/** Nhận tại quầy: khách lấy tận tay → hoàn tất ngay, không có bước “Đã giao”. */
const PICKUP_FLOW: OrderState[] = ['pending', 'confirmed', 'preparing', 'to_ship', 'completed'];

export function OrderProgress({ state, pickup = false }: { state: OrderState; pickup?: boolean }) {
  if (state === 'cancelled' || state === 'expired') return null;
  const flow: OrderState[] =
    state === 'partial'
      ? ['pending', 'confirmed', 'preparing', 'to_ship', 'partial', 'delivered', 'completed']
      : pickup && state !== 'delivered'
        ? PICKUP_FLOW
        : BASE_FLOW;
  const current = flow.indexOf(state);
  return (
    <ol className="mb-4 flex overflow-x-auto rounded-md border border-line bg-card p-3 shadow-card">
      {flow.map((step, i) => {
        const done = i < current;
        const active = i === current;
        return (
          <li key={step} aria-current={active ? 'step' : undefined} className="flex min-w-[112px] flex-1 items-center gap-2">
            <span className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-micro ${done ? 'bg-primary text-white' : active ? 'border-2 border-primary text-primary' : 'border border-field text-ink-faint'}`}>
              {done ? <Check size={12} aria-hidden /> : i + 1}
            </span>
            <span className={`whitespace-nowrap text-small ${active ? 'font-semibold text-ink' : done ? 'text-ink-muted' : 'text-ink-faint'}`}>{pickup && step === 'to_ship' ? 'Chờ khách lấy' : orderStateMeta[step].label}</span>
            {i < flow.length - 1 && <span className={`mx-1.5 h-px min-w-3 flex-1 ${done ? 'bg-primary' : 'bg-line'}`} />}
          </li>
        );
      })}
    </ol>
  );
}
