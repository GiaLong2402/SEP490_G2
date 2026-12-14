import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { RotateCcw } from 'lucide-react';
import { isMockMode } from '@/shared/api/config';
import { useAction } from '@/shared/api/useAction';
import { resetMockData } from '../resetMockData';
import { dateTime } from '@/shared/lib/format';
import { Button, Card, Chip, ConfirmDialog, ErrorState, Input, PageHeader, PageLoading } from '@/shared/ui';
import { adminApi } from '../api';
import { isFractionBelowOne } from '../fraction';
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
const MIN_SHELF_LIFE_KEY = 'raw_receipt_min_shelf_life';

type GroupId = 'inventory' | 'receipt' | 'supplier' | 'sales' | 'payment' | 'other';

const GROUPS: { id: GroupId; title: string; blurb: string; keys: string[] }[] = [
  {
    id: 'inventory',
    title: 'Kho & cảnh báo',
    blurb: 'Tồn thấp và hạn sử dụng — ảnh hưởng Dashboard / Kho.',
    keys: ['low_stock_threshold', 'expiry_warning_days'],
  },
  {
    id: 'receipt',
    title: 'Lệch số lượng cho phép khi nhập kho',
    blurb: 'So với số lượng đặt. Đổi thì chỉ tính cho phiếu nhập kho từ lúc đó.',
    keys: Object.keys(TOLERANCE_TITLE),
  },
  {
    id: 'supplier',
    title: 'Quy định giao hàng của nhà cung cấp',
    blurb: 'Đổi thì áp dụng ngay, cả với phiếu đang chờ nhập kho.',
    keys: [LATE_DAYS_KEY, MIN_SHELF_LIFE_KEY],
  },
  {
    id: 'sales',
    title: 'Bán hàng',
    blurb: 'Giữ hàng quầy, duyệt giảm giá, gợi ý giá bán.',
    keys: ['sales_unpaid_hold_hours', 'sales_hold_warn_minutes', 'order_discount_approve_pct', 'sell_price_markup_percent'],
  },
  {
    id: 'payment',
    title: 'Thanh toán & giao hàng',
    blurb: 'Giữ đơn PayOS, ân hạn, miễn phí ship, nhà xe. Bảng phí theo km: Quản trị → Cài đặt giao hàng.',
    keys: [
      'payment_hold_minutes',
      'payment_grace_minutes',
      'shipping_fee_delivery',
      'always_free_ship_max_km',
      'free_ship_max_km',
      'free_ship_threshold',
      'bus_handoff_km',
      'bus_fee_notice',
      'max_delivery_km',
      'delivery_fail_refund_percent',
      'delivery_fail_refund_percent_options',
    ],
  },
  {
    id: 'other',
    title: 'Đặt trước & cọc',
    blurb: 'Ngưỡng số lượng lớn, % cọc, hạn trả cọc.',
    keys: [
      'large_order_qty_threshold',
      'large_order_value_threshold',
      'deposit_percent',
      'deposit_percent_min',
      'deposit_percent_max',
      'deposit_payment_hours',
    ],
  },
];

/** Tiêu đề ngắn + giải thích — tránh mô tả kỹ thuật dài từ DB. */
const COPY: Record<string, { title: string; hint: string }> = {
  low_stock_threshold: {
    title: 'Cảnh báo tồn thấp',
    hint: 'SKU còn dưới mức này (khay, tổng mọi lô) → báo trên Dashboard / Kho. Mặc định 50.',
  },
  expiry_warning_days: {
    title: 'Cảnh báo sắp hết hạn',
    hint: 'Lô còn hạn trong số ngày này → hiện “sắp hết hạn”.',
  },
  [LATE_DAYS_KEY]: {
    title: 'Số ngày nhà cung cấp được trễ',
    hint: 'Trễ quá số ngày này so với ngày hẹn thì báo cần hủy phiếu.',
  },
  [MIN_SHELF_LIFE_KEY]: {
    title: 'Hạn dùng tối thiểu khi hàng về',
    hint: 'Phần hạn sử dụng còn lại. Ít hơn thì nhắc, vẫn nhập kho được.',
  },
  sales_unpaid_hold_hours: {
    title: 'Thời gian giữ hàng (Sales)',
    hint: 'Chỉ đơn Sales không dùng PayOS QR (vd. quầy TM/CK tay). Đơn PayOS dùng «Thời gian giữ hàng (PayOS)».',
  },
  sales_hold_warn_minutes: {
    title: 'Nhắc trước khi hết giữ hàng',
    hint: 'Báo Sales trước khi hết hạn giữ đơn chưa thanh toán.',
  },
  order_discount_approve_pct: {
    title: 'Giảm giá cần Chủ duyệt',
    hint: 'Chiết khấu trên tạm tính vượt mức này → chờ Chủ duyệt.',
  },
  sell_price_markup_percent: {
    title: '% lời gợi ý giá bán',
    hint: 'Giá vốn/khay × (1 + % này). Chỉ gợi ý sau sản xuất, không tự đổi giá đang bán.',
  },
  payment_hold_minutes: {
    title: 'Thời gian giữ hàng (PayOS)',
    hint: 'Đơn web và đơn Sales gửi QR PayOS (Zalo/điện thoại/Facebook) được giữ tối đa bao lâu.',
  },
  payment_grace_minutes: {
    title: 'Ân hạn nhận thanh toán',
    hint: 'Thêm vài phút sau hết giữ hàng để nhận giao dịch đang chuyển.',
  },
  shipping_fee_delivery: {
    title: 'Phí giao flat (fallback)',
    hint: 'Chỉ dùng khi chưa có bảng bậc km. Ưu tiên delivery_fee_rule.',
  },
  always_free_ship_max_km: {
    title: 'Miễn phí gần (luôn) — vd. 0–3 km',
    hint: 'Trong số km này → free mọi đơn, không cần đủ 500k. Không cần dòng bảng phí 0đ. 0 = tắt. Mặc định 3.',
  },
  free_ship_max_km: {
    title: 'Miễn phí ship trong bán kính',
    hint: 'Đơn trong số km này và đủ ngưỡng tạm tính → miễn phí (cửa hàng chịu).',
  },
  free_ship_threshold: {
    title: 'Ngưỡng tạm tính miễn phí ship',
    hint: 'Tạm tính ≥ mức này (VND) trong bán kính free_ship_max_km → miễn phí.',
  },
  bus_handoff_km: {
    title: 'Ngưỡng gửi nhà xe',
    hint: 'Trên mức này thường gửi nhà xe (khách trả cước thẳng). Chi tiết từng bậc ở Cài đặt giao hàng.',
  },
  bus_fee_notice: {
    title: 'Câu báo cước nhà xe',
    hint: 'Hiện cho khách / sales khi đơn thuộc bậc nhà xe.',
  },
  max_delivery_km: {
    title: 'Km tối đa giao tận nơi',
    hint: 'Trống = không giới hạn. Có số → ngoài mức chỉ nhận tại cửa hàng. Mặc định 150.',
  },
  delivery_fail_refund_percent: {
    title: '% hoàn mặc định (giao fail — NV)',
    hint: 'Khi nhận hàng về sau giao thất bại (nhân viên giao): mức % hoàn trên tiền hàng. Mặc định 70. Xe khách nhập số thực tế.',
  },
  delivery_fail_refund_percent_options: {
    title: 'Các mức % hoàn (giao fail)',
    hint: 'Danh sách mức cho Chủ chọn khi hoàn tiền, cách nhau bằng dấu phẩy (vd. 50,70,100).',
  },
  large_order_qty_threshold: {
    title: 'Ngưỡng SL lớn (khay/dòng)',
    hint: 'Một dòng ≥ mức này → bắt buộc đặt trước có cọc (0 = tắt theo khay).',
  },
  large_order_value_threshold: {
    title: 'Ngưỡng SL lớn (tổng VND)',
    hint: 'Tổng đơn ≥ mức này → đặt trước có cọc (0 = tắt theo giá trị).',
  },
  deposit_percent: {
    title: '% cọc mặc định',
    hint: 'Phần trăm cọc khi tạo đơn đặt trước.',
  },
  deposit_percent_min: {
    title: '% cọc tối thiểu',
    hint: 'Sales chỉ được chỉnh % cọc từ mức này trở lên.',
  },
  deposit_percent_max: {
    title: '% cọc tối đa',
    hint: 'Sales chỉ được chỉnh % cọc đến mức này.',
  },
  deposit_payment_hours: {
    title: 'Hạn trả cọc',
    hint: 'Quá số giờ này mà chưa cọc → hủy đơn đặt trước.',
  },
  delivery_radius_km: {
    title: 'Bán kính shop tự giao',
    hint: 'Khoảng cách tối đa shop tự giao (km).',
  },
};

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

function ConfigRow({ row }: { row: AppConfig }) {
  const [value, setValue] = useState(row.value ?? '');
  useEffect(() => setValue(row.value ?? ''), [row.value]);
  const save = useAction(() => adminApi.updateConfig(row.key, value), { success: 'Đã lưu cấu hình' });
  const max = row.key in TOLERANCE_TITLE ? MAX_TOLERANCE : row.key === LATE_DAYS_KEY ? MAX_LATE_DAYS : undefined;
  const badFraction = row.key === MIN_SHELF_LIFE_KEY && !isFractionBelowOne(value);
  const invalid = badFraction || (row.valueType === 'int' && (!/^\d+$/.test(value) || (max !== undefined && Number(value) > max)));
  const dirty = value !== (row.value ?? '');
  const unit = unitFor(row.key);
  const copy = COPY[row.key];
  const title = copy?.title ?? TOLERANCE_TITLE[row.key] ?? row.description ?? row.key;
  const hint = copy?.hint;

  return (
    <form
      className="rounded-md border border-line bg-canvas/40 p-3"
      onSubmit={(event) => {
        event.preventDefault();
        if (!invalid && dirty) save.mutate();
      }}
    >
      <label className="block text-small font-medium text-ink" htmlFor={`cfg-${row.key}`} title={row.key}>
        {title}
      </label>
      {hint && <p className="mt-0.5 text-micro leading-snug text-ink-muted">{hint}</p>}
      <div className="mt-2 flex items-center gap-2">
        <div className="relative min-w-0 flex-1">
          <Input
            id={`cfg-${row.key}`}
            type={row.valueType === 'int' ? 'number' : 'text'}
            min={0}
            max={max}
            value={value}
            onChange={(e) => setValue(e.target.value)}
            className={unit ? 'pr-12' : undefined}
            aria-invalid={invalid || undefined}
          />
          {unit && (
            <span className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-micro text-ink-faint">{unit}</span>
          )}
        </div>
        <Button type="submit" disabled={!dirty || invalid} loading={save.isPending}>
          Lưu
        </Button>
      </div>
      {invalid ? (
        <p className="mt-1.5 text-micro text-red-fg">{badFraction ? 'Phải là phân số nhỏ hơn 1, ví dụ 1/3' : max === undefined ? 'Phải là số nguyên không âm' : `Phải là số nguyên từ 0 đến ${max}`}</p>
      ) : (
        <p className="mt-1.5 text-micro text-ink-faint">Cập nhật {dateTime(row.updatedAt)}</p>
      )}
    </form>
  );
}

/** Tham số còn trong DB nhưng tính năng đã bỏ (công nợ) — không hiện trên trang. */
const RETIRED_KEYS = new Set(['net_default']);

function groupSettings(all: AppConfig[]) {
  const settings = all.filter((s) => !RETIRED_KEYS.has(s.key));
  const used = new Set<string>();
  const sections = GROUPS.map((g) => {
    const rows = g.keys.map((k) => settings.find((s) => s.key === k)).filter((r): r is AppConfig => Boolean(r));
    rows.forEach((r) => used.add(r.key));
    return { ...g, rows };
  }).filter((g) => g.rows.length > 0);

  const rest = settings.filter((s) => !used.has(s.key));
  if (rest.length) {
    sections.push({
      id: 'other',
      title: 'Khác',
      blurb: 'Tham số bổ sung.',
      keys: rest.map((r) => r.key),
      rows: rest,
    });
  }
  return sections;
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
      <PageHeader title="Cấu hình hệ thống" subtitle="Ngưỡng cảnh báo, giữ hàng và phí — sửa từng mục rồi Lưu" />

      <div className="space-y-4">
        {sections.map((section) => (
          <Card
            key={section.id}
            title={
              <span className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
                <span>{section.title}</span>
                <span className="text-small font-normal text-ink-muted">{section.blurb}</span>
              </span>
            }
          >
            <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">{section.rows.map((row) => <ConfigRow key={row.key} row={row} />)}</div>
          </Card>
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
