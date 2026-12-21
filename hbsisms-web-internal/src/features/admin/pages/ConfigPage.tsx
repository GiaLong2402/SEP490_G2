import { useEffect, useMemo, useState, type FormEvent, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Boxes, CreditCard, PackageCheck, PiggyBank, RotateCcw, Settings2, ShoppingCart, Store, Truck, type LucideIcon } from 'lucide-react';
import { isMockMode } from '@/shared/api/config';
import { useAction } from '@/shared/api/useAction';
import { resetMockData } from '../resetMockData';
import { dateTime } from '@/shared/lib/format';
import { Button, Card, Chip, ConfirmDialog, ErrorState, InfoTip, Input, PageHeader, PageLoading } from '@/shared/ui';
import { adminApi } from '../api';
import type { AppConfig } from '../types';

/** Mức lệch số lượng cho phép khi nhập kho, theo nhóm hàng. */
const TOLERANCE_TITLE: Record<string, string> = {
  raw_receipt_tolerance_cold_percent: 'Hải sản',
  raw_receipt_tolerance_spice_percent: 'Gia vị',
  raw_receipt_tolerance_tray_percent: 'Khay',
  raw_receipt_tolerance_bag_percent: 'Túi',
};
const MAX_TOLERANCE = 10;
const LATE_DAYS_KEY = 'raw_receipt_max_late_days';
const MAX_LATE_DAYS = 30;
/** Số ngày hạn dùng tối thiểu phải còn khi hàng về, theo nhóm hàng (khay, túi không xét). */
const MIN_SHELF_LIFE_TITLE: Record<string, string> = {
  raw_receipt_min_shelf_life_cold_days: 'Hải sản',
  raw_receipt_min_shelf_life_spice_days: 'Gia vị',
};
const MAX_MIN_SHELF_LIFE = 365;

type Group = { id: string; title: string; blurb: string; icon: LucideIcon; keys: string[]; note?: ReactNode };

const GROUPS: Group[] = [
  {
    id: 'store',
    title: 'Thông tin cửa hàng',
    blurb: 'Hiện cho khách khi nhận tại cửa hàng và trên biên lai.',
    icon: Store,
    note: 'Đổi địa chỉ ở đây không đổi vị trí tính phí giao hàng — chuyển địa điểm cần báo kỹ thuật cập nhật tọa độ.',
    keys: ['store_name', 'store_address', 'store_phone', 'store_opening_hours'],
  },
  {
    id: 'inventory',
    title: 'Kho & hạn dùng',
    blurb: 'Khi nào báo tồn thấp, sắp hết hạn và ngừng bán.',
    icon: Boxes,
    keys: ['low_stock_threshold', 'online_min_shelf_life_days', 'expiry_warning_days'],
  },
  {
    id: 'receipt',
    title: 'Nhập kho',
    blurb: 'Quy định khi nhận hàng từ nhà cung cấp.',
    icon: PackageCheck,
    keys: [...Object.keys(TOLERANCE_TITLE), ...Object.keys(MIN_SHELF_LIFE_TITLE), LATE_DAYS_KEY],
  },
  {
    id: 'sales',
    title: 'Bán hàng',
    blurb: 'Giữ hàng, duyệt giảm giá và gợi ý giá bán.',
    icon: ShoppingCart,
    keys: ['sales_unpaid_hold_hours', 'sales_hold_warn_minutes', 'order_discount_approve_pct', 'sell_price_markup_percent', 'quick_return_window_hours'],
  },
  {
    id: 'payment',
    title: 'Thanh toán',
    blurb: 'Thời gian chờ khách trả tiền qua mã QR.',
    icon: CreditCard,
    keys: ['payment_hold_minutes', 'payment_grace_minutes'],
  },
  {
    id: 'delivery',
    title: 'Giao hàng',
    blurb: 'Miễn phí giao, giới hạn quãng đường, nhà xe và hoàn tiền.',
    icon: Truck,
    note: 'Bảng phí theo km chỉnh ở Quản trị → Cài đặt giao hàng.',
    keys: [
      'always_free_ship_max_km',
      'free_ship_max_km',
      'free_ship_threshold',
      'shipping_fee_delivery',
      'max_delivery_km',
      'bus_handoff_km',
      'bus_fee_notice',
      'delivery_fail_refund_percent',
      'delivery_fail_refund_percent_options',
    ],
  },
  {
    id: 'deposit',
    title: 'Đặt trước & cọc',
    blurb: 'Khi nào đơn phải đặt trước và mức cọc.',
    icon: PiggyBank,
    keys: [
      'large_order_qty_threshold',
      'large_order_value_threshold',
      'deposit_percent',
      'deposit_percent_min',
      'deposit_percent_max',
      'deposit_payment_hours',
      'settlement_payment_days',
    ],
  },
];

/** Câu hỏi ngắn cho người dùng; `tip` là chi tiết phụ hiện khi rê chuột vào (i). */
const COPY: Record<string, { title: string; hint?: string; tip?: string }> = {
  store_name: {
    title: 'Tên cửa hàng',
    hint: 'In trên đầu biên lai.',
  },
  store_address: {
    title: 'Địa chỉ cửa hàng',
    hint: 'Khách chọn nhận tại cửa hàng sẽ thấy địa chỉ này.',
  },
  store_phone: {
    title: 'Số điện thoại cửa hàng',
    hint: 'Để trống nếu chưa có.',
  },
  store_opening_hours: {
    title: 'Giờ mở cửa',
    hint: 'Ví dụ: 7:00 – 20:00 hằng ngày. Để trống để ẩn.',
  },
  low_stock_threshold: {
    title: 'Báo tồn thấp khi còn dưới',
    hint: 'Chỉ đếm hàng còn bán được.',
    tip: 'Hàng còn ít hạn hơn mức “Chỉ bán hàng còn hạn ít nhất” không được tính. Mặc định 50 khay.',
  },
  online_min_shelf_life_days: {
    title: 'Chỉ bán hàng còn hạn ít nhất',
    hint: 'Áp dụng cho web, quầy và Sales.',
    tip: 'Lô còn ít hạn hơn sẽ ngừng bán và không tính vào tồn. Mặc định 15 ngày.',
  },
  expiry_warning_days: {
    title: 'Báo sắp hết hạn trước',
    hint: 'Nên bằng số ngày ở dòng trên.',
    tip: 'Lô còn hạn trong số ngày này hiện ở tab “Sắp hết hạn” để ưu tiên xử lý.',
  },
  [LATE_DAYS_KEY]: {
    title: 'Nhà cung cấp được giao trễ tối đa',
    hint: 'Trễ hơn sẽ nhắc hủy phiếu.',
  },
  sales_unpaid_hold_hours: {
    title: 'Giữ hàng cho đơn chưa thanh toán',
    hint: 'Đơn quầy / Sales trả tiền mặt hoặc chuyển khoản tay.',
    tip: 'Đơn gửi mã QR PayOS dùng mục “Giữ hàng chờ quét QR” ở phần Thanh toán.',
  },
  sales_hold_warn_minutes: {
    title: 'Nhắc Sales trước khi hết giữ hàng',
  },
  order_discount_approve_pct: {
    title: 'Giảm giá trên mức này cần Chủ duyệt',
  },
  sell_price_markup_percent: {
    title: 'Mức lãi gợi ý khi đặt giá bán',
    hint: 'Chỉ gợi ý, không tự đổi giá đang bán.',
    tip: 'Giá gợi ý = giá vốn mỗi khay × (1 + % này), hiện sau khi sản xuất xong.',
  },
  quick_return_window_hours: {
    title: 'Nút “Hoàn hàng” trên đơn hiện trong',
    hint: 'Tính từ lúc giao thành công. Nhập 0 để luôn hiện.',
    tip: 'Quá hạn chỉ ẩn nút trên trang đơn. Khách khiếu nại muộn vẫn tạo phiếu ở menu Hoàn hàng.',
  },
  payment_hold_minutes: {
    title: 'Giữ hàng chờ quét QR',
    hint: 'Đơn web và đơn Sales gửi mã QR PayOS.',
  },
  payment_grace_minutes: {
    title: 'Chờ thêm sau khi hết giữ hàng',
    hint: 'Để kịp nhận tiền khách đang chuyển.',
  },
  always_free_ship_max_km: {
    title: 'Miễn phí giao mọi đơn trong',
    hint: 'Nhập 0 để tắt.',
  },
  free_ship_max_km: {
    title: 'Miễn phí giao đơn lớn trong',
    hint: 'Khi đơn đạt mức tiền ở dòng dưới.',
  },
  free_ship_threshold: {
    title: 'Đơn từ mức này được miễn phí giao',
  },
  shipping_fee_delivery: {
    title: 'Phí giao dự phòng',
    hint: 'Chỉ dùng khi chưa có bảng phí theo km.',
  },
  max_delivery_km: {
    title: 'Giao tận nơi xa nhất',
    hint: 'Để trống nếu không giới hạn.',
    tip: 'Xa hơn mức này khách chỉ nhận tại cửa hàng.',
  },
  bus_handoff_km: {
    title: 'Gửi nhà xe khi xa hơn',
    hint: 'Khách trả cước trực tiếp cho nhà xe.',
  },
  bus_fee_notice: {
    title: 'Lời nhắn về cước nhà xe',
    hint: 'Hiện cho khách và Sales.',
  },
  delivery_fail_refund_percent: {
    title: 'Hoàn tiền mặc định khi giao thất bại',
    hint: 'Đơn do nhân viên cửa hàng giao.',
    tip: 'Đơn gửi nhà xe thì nhập số tiền hoàn thực tế.',
  },
  delivery_fail_refund_percent_options: {
    title: 'Các mức hoàn để chọn nhanh',
    hint: 'Cách nhau bằng dấu phẩy, ví dụ 50,70,100.',
  },
  large_order_qty_threshold: {
    title: 'Phải đặt trước khi một dòng từ',
    hint: 'Nhập 0 để tắt.',
  },
  large_order_value_threshold: {
    title: 'Hoặc khi tổng đơn từ',
    hint: 'Nhập 0 để tắt.',
  },
  deposit_percent: { title: 'Cọc mặc định' },
  deposit_percent_min: { title: 'Sales được đặt cọc thấp nhất' },
  deposit_percent_max: { title: 'Sales được đặt cọc cao nhất' },
  deposit_payment_hours: {
    title: 'Hủy đơn đặt trước nếu chưa cọc sau',
  },
  settlement_payment_days: {
    title: 'Hủy đơn đã cọc nếu chưa tất toán sau',
    hint: 'Tính từ lúc hàng sẵn sàng. Nhập 0 để tắt.',
    tip: 'Quá hạn đơn tự hủy, cửa hàng giữ tiền cọc, hàng trả về kho. Khách được nhắc trước hạn 24 giờ.',
  },
  delivery_radius_km: {
    title: 'Cửa hàng tự giao trong bán kính',
  },
};

/** Tham số còn trong DB nhưng không phải cài đặt người dùng chỉnh — không hiện trên trang. */
const HIDDEN_KEYS = new Set(['net_default', 'low_stock_alert_last_date', 'raw_receipt_min_shelf_life']);

function unitFor(key: string): string | null {
  if (key.endsWith('_days') || key.includes('warning_days')) return 'ngày';
  if (key.endsWith('_hours')) return 'giờ';
  if (key.endsWith('_minutes')) return 'phút';
  if (key.endsWith('_pct') || key.endsWith('_percent')) return '%';
  if (key === 'bus_fee_notice') return null;
  if (key.includes('fee') || key.includes('shipping') || key === 'free_ship_threshold') return '₫';
  if (key.endsWith('_km')) return 'km';
  if (key === 'low_stock_threshold' || key === 'large_order_qty_threshold') return 'khay';
  if (key === 'large_order_value_threshold') return '₫';
  return null;
}

/** Ô nhập + nút Lưu của một tham số. Lưu bằng Enter hoặc nút. */
function useConfigField(row: AppConfig) {
  const [value, setValue] = useState(row.value ?? '');
  useEffect(() => setValue(row.value ?? ''), [row.value]);
  const save = useAction(() => adminApi.updateConfig(row.key, value), { success: 'Đã lưu' });
  const max = row.key in TOLERANCE_TITLE ? MAX_TOLERANCE : row.key in MIN_SHELF_LIFE_TITLE ? MAX_MIN_SHELF_LIFE : row.key === LATE_DAYS_KEY ? MAX_LATE_DAYS : undefined;
  const invalid = row.valueType === 'int' && (!/^\d+$/.test(value) || (max !== undefined && Number(value) > max));
  const error = !invalid
    ? null
    : max === undefined
      ? 'Nhập số nguyên từ 0 trở lên'
      : `Nhập số từ 0 đến ${max}`;
  const dirty = value !== (row.value ?? '');
  return { value, setValue, save, max, invalid, error, dirty };
}

function ValueInput({ row, field, label }: { row: AppConfig; field: ReturnType<typeof useConfigField>; label?: string }) {
  const unit = unitFor(row.key);
  return (
    <div className="relative min-w-0 flex-1">
      <Input
        id={`cfg-${row.key}`}
        aria-label={label}
        type={row.valueType === 'int' ? 'number' : 'text'}
        min={0}
        max={field.max}
        value={field.value}
        onChange={(e) => field.setValue(e.target.value)}
        className={`${row.valueType === 'int' ? 'text-right' : ''} ${unit ? 'pr-14' : ''}`}
        aria-invalid={field.invalid || undefined}
      />
      {unit && (
        <span className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-small text-ink-faint">{unit}</span>
      )}
    </div>
  );
}

function SaveButton({ field }: { field: ReturnType<typeof useConfigField> }) {
  return (
    <Button type="submit" variant={field.dirty && !field.invalid ? 'primary' : undefined} disabled={!field.dirty || field.invalid} loading={field.save.isPending}>
      Lưu
    </Button>
  );
}

function submitHandler(field: ReturnType<typeof useConfigField>) {
  return (event: FormEvent) => {
    event.preventDefault();
    if (!field.invalid && field.dirty) field.save.mutate();
  };
}

function ConfigRow({ row }: { row: AppConfig }) {
  const field = useConfigField(row);
  const copy = COPY[row.key];
  const title = copy?.title ?? row.description ?? row.key;
  const wide = row.valueType !== 'int';

  return (
    <form
      onSubmit={submitHandler(field)}
      className="flex flex-col gap-2 py-3 first:pt-0 last:pb-0 sm:flex-row sm:items-center sm:justify-between sm:gap-6"
    >
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-1.5">
          <label className="text-body font-medium text-ink" htmlFor={`cfg-${row.key}`} title={`Cập nhật ${dateTime(row.updatedAt)}`}>
            {title}
          </label>
          {copy?.tip && <InfoTip label={`Giải thích: ${title}`}>{copy.tip}</InfoTip>}
        </div>
        {field.error ? (
          <p className="mt-0.5 text-small text-red-fg">{field.error}</p>
        ) : (
          copy?.hint && <p className="mt-0.5 text-small text-ink-muted">{copy.hint}</p>
        )}
      </div>
      <div className={`flex shrink-0 items-center gap-2 ${wide ? 'sm:w-96' : 'sm:w-60'}`}>
        <ValueInput row={row} field={field} />
        <SaveButton field={field} />
      </div>
    </form>
  );
}

function GroupCell({ row, name }: { row: AppConfig; name: string }) {
  const field = useConfigField(row);
  return (
    <form onSubmit={submitHandler(field)} className="min-w-0">
      <label className="mb-1 block text-small text-ink-muted" htmlFor={`cfg-${row.key}`}>
        {name}
      </label>
      <div className="flex items-center gap-2">
        <ValueInput row={row} field={field} />
        <SaveButton field={field} />
      </div>
      {field.error && <p className="mt-1 text-micro text-red-fg">{field.error}</p>}
    </form>
  );
}

/** Các mức của cùng một câu hỏi, khác nhóm hàng, gộp thành một dòng. */
function GroupRow({ rows, names, title, tip, hint }: { rows: AppConfig[]; names: Record<string, string>; title: string; tip: string; hint: string }) {
  return (
    <div className="py-3 first:pt-0 last:pb-0">
      <div className="flex items-center gap-1.5">
        <span className="text-body font-medium text-ink">{title}</span>
        <InfoTip label={`Giải thích: ${title}`}>{tip}</InfoTip>
      </div>
      <p className="mt-0.5 text-small text-ink-muted">{hint}</p>
      <div className="mt-2 grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        {rows.map((row) => (
          <GroupCell key={row.key} row={row} name={names[row.key]} />
        ))}
      </div>
    </div>
  );
}

function groupSettings(all: AppConfig[]) {
  const settings = all.filter((s) => !HIDDEN_KEYS.has(s.key));
  const used = new Set<string>();
  const sections = GROUPS.map((g) => {
    const rows = g.keys.map((k) => settings.find((s) => s.key === k)).filter((r): r is AppConfig => Boolean(r));
    rows.forEach((r) => used.add(r.key));
    return { ...g, rows };
  }).filter((g) => g.rows.length > 0);

  const rest = settings.filter((s) => !used.has(s.key));
  if (rest.length) {
    sections.push({ id: 'other', title: 'Khác', blurb: 'Các tham số bổ sung.', icon: Settings2, keys: rest.map((r) => r.key), rows: rest });
  }
  return sections;
}

function SectionBody({ rows }: { rows: AppConfig[] }) {
  const tolerance = rows.filter((r) => r.key in TOLERANCE_TITLE);
  const shelfLife = rows.filter((r) => r.key in MIN_SHELF_LIFE_TITLE);
  const others = rows.filter((r) => !(r.key in TOLERANCE_TITLE) && !(r.key in MIN_SHELF_LIFE_TITLE));
  return (
    <div className="divide-y divide-line">
      {tolerance.length > 0 && (
        <GroupRow
          rows={tolerance}
          names={TOLERANCE_TITLE}
          title="Cho phép nhận lệch so với số đặt"
          tip="Nhận nhiều hoặc ít hơn số đặt trong mức này vẫn hợp lệ. Thay đổi áp dụng cho phiếu nhập tạo sau khi lưu."
          hint={`Theo từng nhóm hàng, tối đa ${MAX_TOLERANCE}%.`}
        />
      )}
      {shelfLife.length > 0 && (
        <GroupRow
          rows={shelfLife}
          names={MIN_SHELF_LIFE_TITLE}
          title="Hạn dùng tối thiểu khi hàng về"
          tip="Tính từ ngày hàng về đến hạn sử dụng. Lô còn ít hơn thì không nhập kho được. Phiếu đã nhập kho giữ mức cũ."
          hint="Khay và túi không xét hạn dùng."
        />
      )}
      {others.map((row) => (
        <ConfigRow key={row.key} row={row} />
      ))}
    </div>
  );
}

export default function ConfigPage() {
  const { data, isLoading, error, refetch } = useQuery({ queryKey: ['admin-config'], queryFn: adminApi.config });
  const [resetting, setResetting] = useState(false);

  const { sections, integrations } = useMemo(() => {
    if (!data) return { sections: [], integrations: [] as { key: string; description: string | null; status?: string; name?: string }[] };
    const settings = data.filter((c) => c.valueType !== 'json');
    const integrations = data
      .filter((c) => c.valueType === 'json')
      .map((c) => ({ key: c.key, description: c.description, ...(JSON.parse(c.value ?? '{}') as { status?: string; name?: string }) }));
    return { sections: groupSettings(settings), integrations };
  }, [data]);

  if (isLoading) return <PageLoading />;
  if (error || !data) return <ErrorState error={error} onRetry={refetch} />;

  return (
    <>
      <PageHeader title="Cấu hình hệ thống" subtitle="Sửa giá trị rồi bấm Lưu (hoặc Enter). Thay đổi có hiệu lực ngay." />

      <nav aria-label="Nhóm cấu hình" className="sticky top-0 z-10 mb-4 flex flex-wrap gap-2 bg-canvas/95 py-2 backdrop-blur">
        {sections.map((s) => (
          <button
            key={s.id}
            type="button"
            onClick={() => document.getElementById(`cfg-section-${s.id}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })}
            className="inline-flex shrink-0 items-center gap-1.5 rounded-full border border-line bg-card px-3 py-1.5 text-small text-ink-muted transition-colors hover:border-primary hover:text-primary focus-visible:border-primary focus-visible:text-primary"
          >
            <s.icon size={14} aria-hidden />
            {s.title}
          </button>
        ))}
      </nav>

      <div className="space-y-4">
        {sections.map((section) => (
          <div key={section.id} id={`cfg-section-${section.id}`} className="scroll-mt-16">
            <Card
              title={
                <span className="flex items-center gap-2.5">
                  <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md bg-primary/10 text-primary">
                    <section.icon size={16} aria-hidden />
                  </span>
                  <span className="min-w-0">
                    <span className="block">{section.title}</span>
                    <span className="block text-small font-normal text-ink-muted">{section.blurb}</span>
                  </span>
                </span>
              }
            >
              <SectionBody rows={section.rows} />
              {section.note && <p className="mt-3 border-t border-line pt-3 text-small text-ink-faint">{section.note}</p>}
            </Card>
          </div>
        ))}

        {integrations.length > 0 && (
          <Card title="Tích hợp">
            <ul className="divide-y divide-line">
              {integrations.map((item) => (
                <li key={item.key} className="flex items-start justify-between gap-3 py-3 first:pt-0 last:pb-0">
                  <div>
                    <div className="font-medium text-ink">{item.name}</div>
                    <div className="text-small text-ink-faint">{item.description}</div>
                  </div>
                  <Chip tone={item.status === 'connected' ? 'green' : 'neutral'}>
                    {item.status === 'connected' ? 'Đã kết nối' : 'Sắp có'}
                  </Chip>
                </li>
              ))}
            </ul>
          </Card>
        )}

        {isMockMode && (
          <Card title="Dữ liệu demo">
            <p className="mb-3 text-ink-muted">Đang chạy bằng dữ liệu giả lập lưu trong trình duyệt này.</p>
            <Button icon={<RotateCcw size={14} />} onClick={() => setResetting(true)}>
              Khôi phục dữ liệu demo
            </Button>
          </Card>
        )}
      </div>

      <ConfirmDialog
        open={resetting}
        danger
        title="Khôi phục dữ liệu demo?"
        message="Mọi thay đổi bạn đã thực hiện trong bản demo trên trình duyệt này sẽ mất."
        confirmLabel="Khôi phục"
        onConfirm={() => void resetMockData()}
        onClose={() => setResetting(false)}
      />
    </>
  );
}
