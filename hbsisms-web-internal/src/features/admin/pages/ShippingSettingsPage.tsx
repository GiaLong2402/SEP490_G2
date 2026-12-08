import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Pencil, Plus, Trash2 } from 'lucide-react';
import { useAction } from '@/shared/api/useAction';
import {
  shippingApi,
  type DeliveryFeeHandler,
  type DeliveryFeeRule,
  type DeliveryFeeRuleInput,
  type ShippingCarrier,
  type ShippingCarrierInput,
} from '@/shared/api/shipping';
import { money } from '@/shared/lib/format';
import {
  Button,
  Card,
  Chip,
  ConfirmDialog,
  ErrorState,
  Input,
  Modal,
  PageHeader,
  PageLoading,
  Select,
} from '@/shared/ui';
import { adminApi } from '../api';
import type { AppConfig } from '../types';

const CONFIG_KEYS = [
  'max_delivery_km',
  'bus_handoff_km',
  'bus_quote_hours',
  'always_free_ship_max_km',
  'free_ship_max_km',
  'free_ship_threshold',
  'bus_fee_notice',
] as const;

const CONFIG_COPY: Record<string, { title: string; hint: string; unit?: string }> = {
  max_delivery_km: {
    title: 'Giao xa nhất',
    hint: 'Ngoài mức này chỉ nhận tại cửa hàng. Đồng thời là «Đến km» của bậc nhà xe (từ ngưỡng gửi nhà xe).',
    unit: 'km',
  },
  bus_handoff_km: {
    title: 'Xa hơn mức này thì gửi nhà xe',
    hint: 'Từ mức này trở đi: Nhà xe; Sales báo cước rồi khách đồng ý trước khi thanh toán.',
    unit: 'km',
  },
  bus_quote_hours: {
    title: 'Hạn đồng ý cước nhà xe',
    hint: 'Quá thời hạn này, báo giá hết hiệu lực và hệ thống giải phóng hàng đã giữ.',
    unit: 'giờ',
  },
  always_free_ship_max_km: {
    title: 'Miễn phí gần (luôn) — vd. 0–3 km',
    hint: 'Trong số km này → miễn phí mọi đơn, không cần đủ 500k. Không cần thêm dòng trong bảng phí. 0 = tắt.',
    unit: 'km',
  },
  free_ship_max_km: {
    title: 'Miễn phí trong bán kính (kèm ngưỡng tiền)',
    hint: 'Trong bán kính này và đủ ngưỡng tạm tính bên dưới → miễn phí.',
    unit: 'km',
  },
  free_ship_threshold: {
    title: 'Miễn phí giao khi đơn từ',
    hint: 'Tạm tính ≥ mức này trong bán kính free_ship_max_km → miễn phí.',
    unit: '₫',
  },
  bus_fee_notice: {
    title: 'Câu báo cước nhà xe cho khách',
    hint: 'Hiện khi đơn thuộc bậc nhà xe.',
  },
};

type RuleForm = {
  fromKm: string;
  toKm: string;
  fee: string;
  handler: DeliveryFeeHandler;
  note: string;
};

type CarrierForm = {
  name: string;
  route: string;
  phone: string;
  note: string;
  active: boolean;
};

const emptyCarrierForm = (): CarrierForm => ({
  name: '',
  route: '',
  phone: '',
  note: '',
  active: true,
});

function carrierToForm(row: ShippingCarrier): CarrierForm {
  return {
    name: row.name,
    route: row.route ?? '',
    phone: row.phone ?? '',
    note: row.note ?? '',
    active: row.active,
  };
}

function carrierToInput(form: CarrierForm, sortOrder: number): ShippingCarrierInput {
  return {
    name: form.name.trim(),
    route: form.route.trim() || null,
    phone: form.phone.trim() || null,
    note: form.note.trim() || null,
    active: form.active,
    sortOrder,
  };
}

function isFarTier(fromKm: number, handoffKm: number) {
  return Number.isFinite(fromKm) && fromKm >= handoffKm;
}

function ruleToForm(rule: DeliveryFeeRule, maxKm: number | null, handoffKm: number): RuleForm {
  const from = Number(rule.fromKm) || 0;
  const bus = rule.handler === 'bus' || rule.customerPaysCarrier || isFarTier(from, handoffKm);
  return {
    fromKm: String(rule.fromKm ?? 0),
    toKm: bus && maxKm != null ? String(maxKm) : rule.toKm == null ? '' : String(rule.toKm),
    fee: bus ? '0' : String(rule.fee ?? 0),
    handler: bus ? 'bus' : 'shop',
    note: rule.note ?? '',
  };
}

function formToInput(form: RuleForm, maxKm: number | null, handoffKm: number): DeliveryFeeRuleInput {
  const fromKm = Number(form.fromKm) || 0;
  const far = isFarTier(fromKm, handoffKm) || form.handler === 'bus';
  const handler: DeliveryFeeHandler = far ? 'bus' : 'shop';
  return {
    fromKm: far ? fromKm || handoffKm : fromKm,
    toKm: far ? maxKm : form.toKm.trim() === '' ? null : Number(form.toKm),
    fee: far ? 0 : Number(form.fee) || 0,
    perKmOver: 0,
    handler,
    customerPaysCarrier: far,
    note: form.note.trim() || null,
    active: true,
    // Backend cũng tự suy; gửi theo fromKm để bảng sắp đúng.
    sortOrder: Math.round((far ? fromKm || handoffKm : fromKm) * 10),
  };
}

function ConfigRow({
  row,
  onSaved,
}: {
  row: AppConfig;
  onSaved?: (key: string, value: string) => void;
}) {
  const [value, setValue] = useState(row.value ?? '');
  useEffect(() => setValue(row.value ?? ''), [row.value]);
  const save = useAction(() => adminApi.updateConfig(row.key, value), {
    success: 'Đã lưu cấu hình',
    onDone: () => onSaved?.(row.key, value),
  });
  const copy = CONFIG_COPY[row.key];
  const dirty = value !== (row.value ?? '');
  const isInt = row.valueType === 'int';
  const invalid = isInt && value !== '' && !/^\d+$/.test(value);

  return (
    <form
      className="rounded-md border border-line bg-canvas/40 p-3"
      onSubmit={(e) => {
        e.preventDefault();
        if (!invalid && dirty) save.mutate();
      }}
    >
      <label className="block text-small font-medium text-ink" htmlFor={`ship-cfg-${row.key}`}>
        {copy?.title ?? row.description ?? row.key}
      </label>
      {copy?.hint && <p className="mt-0.5 text-micro leading-snug text-ink-muted">{copy.hint}</p>}
      <div className="mt-2 flex items-center gap-2">
        <div className="relative min-w-0 flex-1">
          <Input
            id={`ship-cfg-${row.key}`}
            type={isInt || row.key === 'max_delivery_km' ? 'number' : 'text'}
            min={0}
            value={value}
            onChange={(e) => setValue(e.target.value)}
            className={copy?.unit ? 'pr-12' : undefined}
          />
          {copy?.unit && (
            <span className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-micro text-ink-faint">
              {copy.unit}
            </span>
          )}
        </div>
        <Button type="submit" disabled={!dirty || invalid} loading={save.isPending}>
          Lưu
        </Button>
      </div>
    </form>
  );
}

export default function ShippingSettingsPage() {
  const configQ = useQuery({ queryKey: ['admin-shipping-config'], queryFn: adminApi.config });
  const rulesQ = useQuery({ queryKey: ['admin-fee-rules'], queryFn: ({ signal }) => shippingApi.feeRules(signal) });
  const carriersQ = useQuery({
    queryKey: ['admin-shipping-carriers'],
    queryFn: ({ signal }) => shippingApi.carriers(false, signal),
  });

  const [editing, setEditing] = useState<DeliveryFeeRule | 'new' | null>(null);
  const [form, setForm] = useState<RuleForm>({
    fromKm: '0',
    toKm: '',
    fee: '0',
    handler: 'shop',
    note: '',
  });
  const [deleting, setDeleting] = useState<DeliveryFeeRule | null>(null);

  const [editingCarrier, setEditingCarrier] = useState<ShippingCarrier | 'new' | null>(null);
  const [carrierForm, setCarrierForm] = useState<CarrierForm>(emptyCarrierForm);
  const [deletingCarrier, setDeletingCarrier] = useState<ShippingCarrier | null>(null);

  const configRows = useMemo(() => {
    const all = configQ.data ?? [];
    return CONFIG_KEYS.map((k) => all.find((c) => c.key === k)).filter((r): r is AppConfig => Boolean(r));
  }, [configQ.data]);

  const maxDeliveryKm = useMemo(() => {
    const raw = configQ.data?.find((c) => c.key === 'max_delivery_km')?.value?.trim();
    if (!raw) return null;
    const n = Number(raw);
    return Number.isFinite(n) && n > 0 ? n : null;
  }, [configQ.data]);

  const busHandoffKm = useMemo(() => {
    const raw = configQ.data?.find((c) => c.key === 'bus_handoff_km')?.value?.trim();
    const n = Number(raw);
    return Number.isFinite(n) && n > 0 ? n : 30;
  }, [configQ.data]);

  const alwaysFreeKm = useMemo(() => {
    const raw = configQ.data?.find((c) => c.key === 'always_free_ship_max_km')?.value?.trim();
    const n = Number(raw);
    return Number.isFinite(n) && n > 0 ? n : null;
  }, [configQ.data]);

  const formFromKm = Number(form.fromKm) || 0;
  const formIsBus = form.handler === 'bus' || isFarTier(formFromKm, busHandoffKm);

  // Bậc từ ngưỡng nhà xe: khóa Đến km = Giao xa nhất + handler Nhà xe.
  useEffect(() => {
    if (editing == null) return;
    if (!formIsBus || maxDeliveryKm == null) return;
    setForm((f) => {
      const next = {
        ...f,
        handler: 'bus' as const,
        fee: '0',
        toKm: String(maxDeliveryKm),
        fromKm: isFarTier(Number(f.fromKm) || 0, busHandoffKm) ? f.fromKm : String(busHandoffKm),
      };
      if (
        next.handler === f.handler
        && next.fee === f.fee
        && next.toKm === f.toKm
        && next.fromKm === f.fromKm
      ) {
        return f;
      }
      return next;
    });
  }, [editing, formIsBus, maxDeliveryKm, busHandoffKm, form.fromKm, form.handler]);

  const openNew = () => {
    setEditing('new');
    setForm({ fromKm: '0', toKm: '', fee: '0', handler: 'shop', note: '' });
  };
  const openEdit = (rule: DeliveryFeeRule) => {
    setEditing(rule);
    setForm(ruleToForm(rule, maxDeliveryKm, busHandoffKm));
  };

  const saveRule = useAction(
    () => {
      if (formIsBus && maxDeliveryKm == null) {
        return Promise.reject(new Error('Cần cấu hình «Giao xa nhất» trước khi lưu bậc nhà xe'));
      }
      const body = formToInput(form, maxDeliveryKm, busHandoffKm);
      return editing === 'new'
        ? shippingApi.createFeeRule(body)
        : shippingApi.updateFeeRule((editing as DeliveryFeeRule).id, body);
    },
    {
      success: editing === 'new' ? 'Đã thêm bậc phí' : 'Đã cập nhật bậc phí',
      onDone: () => setEditing(null),
    },
  );

  const deleteRule = useAction(() => shippingApi.deleteFeeRule(deleting!.id), {
    success: 'Đã xóa bậc phí',
    onDone: () => setDeleting(null),
  });

  const openNewCarrier = () => {
    setEditingCarrier('new');
    setCarrierForm(emptyCarrierForm());
  };
  const openEditCarrier = (row: ShippingCarrier) => {
    setEditingCarrier(row);
    setCarrierForm(carrierToForm(row));
  };

  const saveCarrier = useAction(
    () => {
      if (!carrierForm.name.trim()) {
        return Promise.reject(new Error('Tên nhà xe bắt buộc'));
      }
      const sortOrder =
        editingCarrier === 'new'
          ? (carriersQ.data?.length ?? 0) * 10 + 10
          : (editingCarrier as ShippingCarrier).sortOrder;
      const body = carrierToInput(carrierForm, sortOrder);
      return editingCarrier === 'new'
        ? shippingApi.createCarrier(body)
        : shippingApi.updateCarrier((editingCarrier as ShippingCarrier).id, body);
    },
    {
      success: editingCarrier === 'new' ? 'Đã thêm nhà xe' : 'Đã cập nhật nhà xe',
      onDone: () => setEditingCarrier(null),
    },
  );

  const deleteCarrier = useAction(() => shippingApi.deleteCarrier(deletingCarrier!.id), {
    success: 'Đã xóa nhà xe',
    onDone: () => setDeletingCarrier(null),
  });

  if (configQ.isLoading || rulesQ.isLoading) return <PageLoading />;
  if (configQ.error || rulesQ.error) {
    return (
      <ErrorState
        error={configQ.error ?? rulesQ.error}
        onRetry={() => {
          void configQ.refetch();
          void rulesQ.refetch();
        }}
      />
    );
  }

  const rules = rulesQ.data ?? [];
  const carriers = carriersQ.data ?? [];
  const carriersError = carriersQ.error;
  const displayToKm = (rule: DeliveryFeeRule) => {
    const from = Number(rule.fromKm) || 0;
    if (rule.handler === 'bus' || rule.customerPaysCarrier || isFarTier(from, busHandoffKm)) {
      return maxDeliveryKm ?? rule.toKm ?? '∞';
    }
    return rule.toKm ?? '∞';
  };
  const displayHandlerBus = (rule: DeliveryFeeRule) =>
    rule.handler === 'bus' || rule.customerPaysCarrier || isFarTier(Number(rule.fromKm) || 0, busHandoffKm);

  return (
    <>
      <PageHeader
        title="Cài đặt giao hàng"
        subtitle="Ngưỡng miễn phí, bảng phí theo km và danh bạ nhà xe để gán khi giao hàng"
      />

      <div className="space-y-4">
        <Card title="Ngưỡng giao & miễn phí">
          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {configRows.map((row) => (
              <ConfigRow
                key={row.key}
                row={row}
                onSaved={() => {
                  void configQ.refetch();
                  void rulesQ.refetch();
                }}
              />
            ))}
          </div>
          {configRows.length === 0 && (
            <p className="text-small text-ink-muted">
              Chưa có cấu hình giao hàng trên hệ thống. Khởi động lại API để seed.
            </p>
          )}
          {alwaysFreeKm != null && (
            <p className="mt-3 rounded-md border border-line bg-canvas/60 px-3 py-2 text-small text-ink-muted">
              Free ship gần: đơn ≤ <span className="font-medium text-ink">{alwaysFreeKm} km</span> luôn miễn
              phí (cấu hình «Miễn phí gần»). Bảng phí bên dưới chỉ là giá trước khi miễn phí.
            </p>
          )}
        </Card>

        <Card
          title={
            <span className="flex flex-wrap items-center justify-between gap-2">
              <span>Bảng phí giao</span>
              <Button type="button" icon={<Plus size={14} />} onClick={openNew}>
                Thêm dòng
              </Button>
            </span>
          }
        >
          <p className="mb-3 text-small text-ink-muted">
            Dòng từ {busHandoffKm} km trở đi tự gắn Nhà xe và «Đến km» = Giao xa nhất
            {maxDeliveryKm != null ? ` (${maxDeliveryKm} km)` : ''}. Không cần dòng 0–{alwaysFreeKm ?? 3} km
            phí 0 — free gần lấy từ cấu hình phía trên.
          </p>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[640px] text-left text-small">
              <thead className="border-b border-line text-micro uppercase tracking-wide text-ink-faint">
                <tr>
                  <th className="py-2 pr-3 font-medium">Từ km</th>
                  <th className="py-2 pr-3 font-medium">Đến km</th>
                  <th className="py-2 pr-3 font-medium">Phí khách trả shop</th>
                  <th className="py-2 pr-3 font-medium">Người giao</th>
                  <th className="py-2 pr-3 font-medium">Ghi chú</th>
                  <th className="py-2 font-medium" />
                </tr>
              </thead>
              <tbody className="divide-y divide-line">
                {rules.map((rule) => {
                  const bus = displayHandlerBus(rule);
                  return (
                    <tr key={rule.id}>
                      <td className="py-2.5 pr-3 tabular-nums">{rule.fromKm}</td>
                      <td className="py-2.5 pr-3 tabular-nums">{displayToKm(rule)}</td>
                      <td className="py-2.5 pr-3">
                        {bus ? (
                          <span>
                            0đ
                            <span className="ml-1 text-micro text-ink-muted">(trả nhà xe)</span>
                          </span>
                        ) : (
                          money(rule.fee)
                        )}
                      </td>
                      <td className="py-2.5 pr-3">
                        <Chip tone={bus ? 'amber' : 'green'}>{bus ? 'Nhà xe' : 'Nhân viên'}</Chip>
                      </td>
                      <td className="py-2.5 pr-3 text-ink-muted">{rule.note || '—'}</td>
                      <td className="py-2.5 whitespace-nowrap text-right">
                        <Button type="button" variant="ghost" icon={<Pencil size={14} />} onClick={() => openEdit(rule)}>
                          Sửa
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          icon={<Trash2 size={14} />}
                          onClick={() => setDeleting(rule)}
                        >
                          Xóa
                        </Button>
                      </td>
                    </tr>
                  );
                })}
                {rules.length === 0 && (
                  <tr>
                    <td colSpan={6} className="py-6 text-center text-ink-muted">
                      Chưa có bậc phí. Bấm Thêm dòng hoặc khởi động lại API để seed mặc định.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </Card>

        <Card
          title={
            <span className="flex flex-wrap items-center justify-between gap-2">
              <span>Danh bạ nhà xe</span>
              <Button type="button" icon={<Plus size={14} />} onClick={openNewCarrier}>
                Thêm nhà xe
              </Button>
            </span>
          }
        >
          <p className="mb-3 text-small text-ink-muted">
            Dùng khi «Bắt đầu giao» chọn loại Nhà xe — ví dụ «Nhà xe Hải Âu (HN - HP)».
          </p>
          {carriersQ.isLoading ? (
            <p className="py-6 text-center text-small text-ink-muted">Đang tải danh bạ…</p>
          ) : carriersError ? (
            <ErrorState error={carriersError} onRetry={() => void carriersQ.refetch()} />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[560px] text-left text-small">
                <thead className="border-b border-line text-micro uppercase tracking-wide text-ink-faint">
                  <tr>
                    <th className="py-2 pr-3 font-medium">Tên hiển thị</th>
                    <th className="py-2 pr-3 font-medium">SĐT</th>
                    <th className="py-2 pr-3 font-medium">Trạng thái</th>
                    <th className="py-2 pr-3 font-medium">Ghi chú</th>
                    <th className="py-2 font-medium" />
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {carriers.map((row) => (
                    <tr key={row.id}>
                      <td className="py-2.5 pr-3 font-medium text-ink">{row.displayName}</td>
                      <td className="py-2.5 pr-3 tabular-nums text-ink-muted">{row.phone || '—'}</td>
                      <td className="py-2.5 pr-3">
                        <Chip tone={row.active ? 'green' : 'neutral'}>{row.active ? 'Đang dùng' : 'Tắt'}</Chip>
                      </td>
                      <td className="py-2.5 pr-3 text-ink-muted">{row.note || '—'}</td>
                      <td className="py-2.5 whitespace-nowrap text-right">
                        <Button type="button" variant="ghost" icon={<Pencil size={14} />} onClick={() => openEditCarrier(row)}>
                          Sửa
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          icon={<Trash2 size={14} />}
                          onClick={() => setDeletingCarrier(row)}
                        >
                          Xóa
                        </Button>
                      </td>
                    </tr>
                  ))}
                  {carriers.length === 0 && (
                    <tr>
                      <td colSpan={5} className="py-6 text-center text-ink-muted">
                        Chưa có nhà xe. Bấm Thêm nhà xe để tạo danh bạ.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      </div>

      <Modal open={editing != null} onClose={() => setEditing(null)} title={editing === 'new' ? 'Thêm bậc phí' : 'Sửa bậc phí'}>
        <form
          className="space-y-3"
          onSubmit={(e) => {
            e.preventDefault();
            saveRule.mutate();
          }}
        >
          <div className="grid grid-cols-2 gap-3">
            <label className="block text-small">
              <span className="text-ink-muted">Từ km</span>
              <Input
                className="mt-1"
                type="number"
                min={0}
                step="0.01"
                value={form.fromKm}
                onChange={(e) => {
                  const fromKm = e.target.value;
                  const far = isFarTier(Number(fromKm) || 0, busHandoffKm);
                  setForm((f) => ({
                    ...f,
                    fromKm,
                    ...(far
                      ? {
                          handler: 'bus' as const,
                          fee: '0',
                          toKm: String(maxDeliveryKm ?? ''),
                        }
                      : {}),
                  }));
                }}
                required
              />
            </label>
            <label className="block text-small">
              <span className="text-ink-muted">
                {formIsBus ? 'Đến km (= Giao xa nhất)' : 'Đến km (trống = không giới hạn)'}
              </span>
              <Input
                className="mt-1"
                type="number"
                min={0}
                step="0.01"
                value={formIsBus ? String(maxDeliveryKm ?? '') : form.toKm}
                onChange={(e) => setForm((f) => ({ ...f, toKm: e.target.value }))}
                disabled={formIsBus}
                required={formIsBus}
              />
              {formIsBus && (
                <p className="mt-1 text-micro text-ink-muted">
                  Tự lấy từ «Giao xa nhất»
                  {maxDeliveryKm != null ? ` (${maxDeliveryKm} km)` : ' — hãy cấu hình phía trên'}.
                </p>
              )}
            </label>
          </div>
          <label className="block text-small">
            <span className="text-ink-muted">Người giao</span>
            <Select
              className="mt-1"
              value={formIsBus ? 'bus' : form.handler}
              disabled={formIsBus}
              onChange={(e) => {
                const handler = e.target.value as DeliveryFeeHandler;
                setForm((f) => ({
                  ...f,
                  handler,
                  fee: handler === 'bus' ? '0' : f.fee,
                  fromKm: handler === 'bus' ? String(busHandoffKm) : f.fromKm,
                  toKm: handler === 'bus' ? String(maxDeliveryKm ?? '') : f.toKm,
                  note:
                    handler === 'bus' && !f.note
                      ? 'Đơn giao xa — cửa hàng sẽ báo giá cước xe khách; bạn thanh toán tiền hàng + cước sau khi đồng ý.'
                      : f.note,
                }));
              }}
            >
              <option value="shop">Nhân viên</option>
              <option value="bus">Nhà xe</option>
            </Select>
            {formIsBus && (
              <p className="mt-1 text-micro text-ink-muted">
                Từ {busHandoffKm} km trở đi hệ thống gắn Nhà xe (không chọn Nhân viên).
              </p>
            )}
          </label>
          {!formIsBus && (
            <label className="block text-small">
              <span className="text-ink-muted">Phí cửa hàng thu (₫)</span>
              <Input
                className="mt-1"
                type="number"
                min={0}
                step="1000"
                value={form.fee}
                onChange={(e) => setForm((f) => ({ ...f, fee: e.target.value }))}
                required
              />
            </label>
          )}
          {formIsBus && (
            <p className="rounded-md bg-amber-50 px-3 py-2 text-small text-amber-900">
              Bậc nhà xe: phí trên đơn tạm 0đ — Sale báo cước rồi khách đồng ý mới thanh toán hàng +
              ship. «Đến km» = Giao xa nhất
              {maxDeliveryKm != null ? ` (${maxDeliveryKm} km)` : ''}.
            </p>
          )}
          <label className="block text-small">
            <span className="text-ink-muted">Ghi chú (hiện khách / sales)</span>
            <Input className="mt-1" value={form.note} onChange={(e) => setForm((f) => ({ ...f, note: e.target.value }))} />
          </label>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="ghost" onClick={() => setEditing(null)}>
              Hủy
            </Button>
            <Button type="submit" loading={saveRule.isPending} disabled={formIsBus && maxDeliveryKm == null}>
              Lưu
            </Button>
          </div>
        </form>
      </Modal>

      <ConfirmDialog
        open={deleting != null}
        danger
        title="Xóa bậc phí?"
        message={deleting ? `Xóa khoảng ${deleting.fromKm}–${displayToKm(deleting)} km?` : ''}
        confirmLabel="Xóa"
        onConfirm={() => deleteRule.mutate()}
        onClose={() => setDeleting(null)}
      />

      <Modal
        open={editingCarrier != null}
        onClose={() => setEditingCarrier(null)}
        title={editingCarrier === 'new' ? 'Thêm nhà xe' : 'Sửa nhà xe'}
      >
        <form
          className="space-y-3"
          onSubmit={(e) => {
            e.preventDefault();
            saveCarrier.mutate();
          }}
        >
          <label className="block text-small">
            <span className="text-ink-muted">Tên nhà xe</span>
            <Input
              className="mt-1"
              value={carrierForm.name}
              onChange={(e) => setCarrierForm((f) => ({ ...f, name: e.target.value }))}
              placeholder="VD: Nhà xe Hải Âu"
              required
            />
          </label>
          <label className="block text-small">
            <span className="text-ink-muted">Tuyến (tuỳ chọn)</span>
            <Input
              className="mt-1"
              value={carrierForm.route}
              onChange={(e) => setCarrierForm((f) => ({ ...f, route: e.target.value }))}
              placeholder="VD: HN - HP"
            />
            <p className="mt-1 text-micro text-ink-muted">
              Hiện thành «Tên (Tuyến)» khi chọn lúc bắt đầu giao.
            </p>
          </label>
          <label className="block text-small">
            <span className="text-ink-muted">Số điện thoại</span>
            <Input
              className="mt-1"
              value={carrierForm.phone}
              onChange={(e) => setCarrierForm((f) => ({ ...f, phone: e.target.value }))}
              placeholder="VD: 0912345678"
            />
          </label>
          <label className="block text-small">
            <span className="text-ink-muted">Ghi chú</span>
            <Input
              className="mt-1"
              value={carrierForm.note}
              onChange={(e) => setCarrierForm((f) => ({ ...f, note: e.target.value }))}
            />
          </label>
          <label className="flex items-center gap-2 text-small">
            <input
              type="checkbox"
              checked={carrierForm.active}
              onChange={(e) => setCarrierForm((f) => ({ ...f, active: e.target.checked }))}
            />
            <span>Đang dùng (hiện trong form giao hàng)</span>
          </label>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="ghost" onClick={() => setEditingCarrier(null)}>
              Hủy
            </Button>
            <Button type="submit" loading={saveCarrier.isPending}>
              Lưu
            </Button>
          </div>
        </form>
      </Modal>

      <ConfirmDialog
        open={deletingCarrier != null}
        danger
        title="Xóa nhà xe?"
        message={deletingCarrier ? `Xóa «${deletingCarrier.displayName}» khỏi danh bạ?` : ''}
        confirmLabel="Xóa"
        onConfirm={() => deleteCarrier.mutate()}
        onClose={() => setDeletingCarrier(null)}
      />
    </>
  );
}
