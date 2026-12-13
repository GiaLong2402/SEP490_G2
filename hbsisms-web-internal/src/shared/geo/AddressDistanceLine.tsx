import { useQuery } from '@tanstack/react-query';
import { MapPin } from 'lucide-react';
import { shippingApi, type ShippingQuote } from '@/shared/api/shipping';

type Mode = 'shop' | 'bus' | 'blocked';

const MODE_LABEL: Record<Mode, string> = {
  shop: 'Nhân viên của cửa hàng giao',
  bus: 'Giao qua nhà xe',
  blocked: 'Ngoài vùng giao tận nơi',
};

/** Cách giao theo đúng bảng phí backend (ngưỡng nhà xe / giới hạn km) — giống web khách. */
export function deliveryMode(quote: Pick<ShippingQuote, 'allowed' | 'customerPaysCarrier' | 'handler'>): Mode {
  if (quote.allowed === false) return 'blocked';
  if (quote.customerPaysCarrier || quote.handler === 'bus') return 'bus';
  return 'shop';
}

/** < 10 km: 1 chữ số thập phân (7,2); từ 10 km: làm tròn số nguyên (133). */
export function formatKm(km: number) {
  return km < 10
    ? km.toLocaleString('vi-VN', { maximumFractionDigits: 1 })
    : Math.round(km).toLocaleString('vi-VN');
}

/**
 * Dòng "Cách cửa hàng 133 km (Giao qua nhà xe)" — km là số đã lưu / vừa tính,
 * cách giao hỏi /shipping/quote theo đúng km đó.
 */
export function AddressDistanceLine({
  km,
  estimated = false,
  showIcon = true,
  className = '',
}: {
  km: number | null | undefined;
  estimated?: boolean | null;
  /** Tắt khi dòng nằm trong thẻ đã có icon ghim ở địa chỉ. */
  showIcon?: boolean;
  className?: string;
}) {
  const valid = km != null && Number.isFinite(Number(km));
  const { data: quote } = useQuery({
    queryKey: ['shipping-quote-km', valid ? Number(km) : null],
    queryFn: ({ signal }) => shippingApi.quote({ distanceKm: Number(km), subtotal: 0 }, signal),
    enabled: valid,
    staleTime: 60_000,
  });
  if (!valid) return null;
  const mode = quote ? deliveryMode(quote) : null;
  return (
    <span
      className={`inline-flex items-start gap-1.5 text-small text-ink-muted ${className}`}
      title={estimated ? 'Ước tính theo đường thẳng, quãng đường thực tế có thể xa hơn' : 'Khoảng cách đường đi từ cửa hàng'}
    >
      {showIcon && <MapPin size={13} aria-hidden className={`mt-[3px] shrink-0 ${mode === 'blocked' ? 'text-red-fg' : 'text-primary'}`} />}
      <span>
        Cách cửa hàng{' '}
        <strong className="font-semibold text-ink">
          {estimated ? 'khoảng ' : ''}
          {formatKm(Number(km))} km
        </strong>
        {mode && (
          <>
            {' '}
            <span className={`whitespace-nowrap font-medium ${mode === 'blocked' ? 'text-red-fg' : 'text-primary'}`}>({MODE_LABEL[mode]})</span>
          </>
        )}
      </span>
    </span>
  );
}
