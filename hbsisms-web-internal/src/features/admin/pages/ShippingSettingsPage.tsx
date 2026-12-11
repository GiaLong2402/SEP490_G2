import { useEffect, useMemo, useRef, useState } from 'react';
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
  type ShippingCarrierStop,
  type ShippingCarrierStopInput,
} from '@/shared/api/shipping';
import { geoApi, type GeoPlaceSuggestion } from '@/shared/api/geo';
import { GoongMapPicker } from '@/shared/maps/GoongMapPicker';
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
  'always_free_ship_max_km',
  'free_ship_max_km',
  'free_ship_threshold',
] as const;

const STOP_AUTOCOMPLETE_MS = 350;
const STOP_REVERSE_MS = 450;

const CONFIG_COPY: Record<string, { title: string; hint: string; unit?: string }> = {
  max_delivery_km: {
    title: 'Giao xa nhất',
    hint: 'Ngoài mức này chỉ nhận tại cửa hàng. Đồng thời là «Đến km» của bậc nhà xe (từ ngưỡng gửi nhà xe).',
    unit: 'km',
  },
  bus_handoff_km: {
    title: 'Xa hơn mức này thì gửi nhà xe',
    hint: 'Từ mức này trở đi: Nhà xe; web chỉ thu tiền hàng; cước tham chiếu lấy từ bảng phí.',
    unit: 'km',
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

type StopForm = {
  name: string;
  addressText: string;
  latitude: number | null;
  longitude: number | null;
  active: boolean;
};

const emptyCarrierForm = (): CarrierForm => ({
  name: '',
  route: '',
  phone: '',
  note: '',
  active: true,
});

const emptyStopForm = (): StopForm => ({
  name: '',
  addressText: '',
  latitude: null,
  longitude: null,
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

function stopToForm(row: ShippingCarrierStop): StopForm {
  return {
    name: row.name,
    addressText: row.addressText,
    latitude: row.latitude,
    longitude: row.longitude,
    active: row.active,
  };
}

function stopToInput(form: StopForm, sortOrder: number): ShippingCarrierStopInput {
  if (form.latitude == null || form.longitude == null) {
    throw new Error('Điểm dừng cần chọn vị trí trên bản đồ');
  }
  return {
    name: form.name.trim(),
    addressText: form.addressText.trim(),
    latitude: form.latitude,
    longitude: form.longitude,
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
    fee: String(rule.fee ?? 0),
    handler: bus ? 'bus' : 'shop',
    note: rule.note ?? '',
  };
}

function parseFeeVnd(raw: string): number {
  const n = Number(String(raw).replace(/[^\d.]/g, ''));
  return Number.isFinite(n) && n >= 0 ? n : 0;
}

function formToInput(form: RuleForm, maxKm: number | null, handoffKm: number): DeliveryFeeRuleInput {
  const fromKm = Number(form.fromKm) || 0;
  const far = isFarTier(fromKm, handoffKm) || form.handler === 'bus';
  const handler: DeliveryFeeHandler = far ? 'bus' : 'shop';
  return {
    fromKm: far ? fromKm || handoffKm : fromKm,
    toKm: far ? maxKm : form.toKm.trim() === '' ? null : Number(form.toKm),
    fee: parseFeeVnd(form.fee),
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
  const [editingStop, setEditingStop] = useState<ShippingCarrierStop | 'new' | null>(null);
  const [stopForm, setStopForm] = useState<StopForm>(emptyStopForm());
  const [deletingStop, setDeletingStop] = useState<ShippingCarrierStop | null>(null);
  const [stopSuggestions, setStopSuggestions] = useState<GeoPlaceSuggestion[]>([]);
  const [stopSuggestOpen, setStopSuggestOpen] = useState(false);
  const [stopLocating, setStopLocating] = useState(false);
  const [stopGeoError, setStopGeoError] = useState<string | null>(null);
  const stopPinFromMapRef = useRef(false);
  const stopSelectedPlaceRef = useRef(false);
  const stopSuggestSeqRef = useRef(0);

  const shopQ = useQuery({
    queryKey: ['geo-shop'],
    queryFn: ({ signal }) => geoApi.shop(signal),
    staleTime: 60_000,
  });
  const shopCenter = useMemo(
    () => ({
      lat: shopQ.data?.latitude ?? 20.8449,
      lng: shopQ.data?.longitude ?? 106.6881,
    }),
    [shopQ.data],
  );

  const editingCarrierId = editingCarrier != null && editingCarrier !== 'new' ? editingCarrier.id : null;
  const stopModalOpen = editingStop != null && editingCarrierId != null;

  const stopsQ = useQuery({
    queryKey: ['admin-carrier-stops', editingCarrierId],
    queryFn: ({ signal }) => shippingApi.listStops(editingCarrierId!, signal),
    enabled: editingCarrierId != null,
  });

  // Gõ địa chỉ → gợi ý Goong Autocomplete.
  useEffect(() => {
    if (!stopModalOpen) return;
    const q = stopForm.addressText.trim();
    if (q.length < 2 || stopSelectedPlaceRef.current) {
      setStopSuggestions([]);
      return;
    }
    const seq = ++stopSuggestSeqRef.current;
    const t = window.setTimeout(async () => {
      try {
        const rows = await geoApi.autocomplete(q, {
          latitude: shopCenter.lat,
          longitude: shopCenter.lng,
        });
        if (seq !== stopSuggestSeqRef.current) return;
        setStopSuggestions(rows);
        setStopSuggestOpen(rows.length > 0);
        setStopGeoError(null);
      } catch (err) {
        if (seq !== stopSuggestSeqRef.current) return;
        setStopSuggestions([]);
        setStopGeoError(err instanceof Error ? err.message : 'Không gợi ý được địa chỉ');
      }
    }, STOP_AUTOCOMPLETE_MS);
    return () => window.clearTimeout(t);
  }, [stopModalOpen, stopForm.addressText, shopCenter.lat, shopCenter.lng]);

  // Click / kéo map → reverse địa chỉ.
  useEffect(() => {
    if (!stopModalOpen || !stopPinFromMapRef.current) return;
    if (stopForm.latitude == null || stopForm.longitude == null) return;
    const lat = stopForm.latitude;
    const lng = stopForm.longitude;
    const t = window.setTimeout(async () => {
      setStopLocating(true);
      setStopGeoError(null);
      try {
        const hit = await geoApi.reverse(lat, lng);
        const address =
          hit.formattedAddress
          || [hit.line1, hit.ward, hit.province].filter(Boolean).join(', ');
        stopSelectedPlaceRef.current = true;
        setStopForm((f) => ({
          ...f,
          addressText: address || f.addressText,
          latitude: Number(hit.latitude),
          longitude: Number(hit.longitude),
        }));
        setStopSuggestions([]);
        setStopSuggestOpen(false);
      } catch (err) {
        setStopGeoError(err instanceof Error ? err.message : 'Không đọc được địa chỉ từ bản đồ');
      } finally {
        setStopLocating(false);
        stopPinFromMapRef.current = false;
      }
    }, STOP_REVERSE_MS);
    return () => window.clearTimeout(t);
  }, [stopModalOpen, stopForm.latitude, stopForm.longitude]);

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

  // Bậc từ ngưỡng nhà xe: khóa Đến km = Giao xa nhất + handler Nhà xe (giữ fee tham chiếu).
  useEffect(() => {
    if (editing == null) return;
    if (!formIsBus || maxDeliveryKm == null) return;
    setForm((f) => {
      const next = {
        ...f,
        handler: 'bus' as const,
        toKm: String(maxDeliveryKm),
        fromKm: isFarTier(Number(f.fromKm) || 0, busHandoffKm) ? f.fromKm : String(busHandoffKm),
      };
      if (
        next.handler === f.handler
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
      onDone: () => {
        setEditing(null);
        void rulesQ.refetch();
      },
    },
  );

  const deleteRule = useAction(() => shippingApi.deleteFeeRule(deleting!.id), {
    success: 'Đã xóa bậc phí',
    onDone: () => setDeleting(null),
  });

  const openNewCarrier = () => {
    setEditingCarrier('new');
    setCarrierForm(emptyCarrierForm());
    setEditingStop(null);
    setDeletingStop(null);
  };
  const openEditCarrier = (row: ShippingCarrier) => {
    setEditingCarrier(row);
    setCarrierForm(carrierToForm(row));
    setEditingStop(null);
    setDeletingStop(null);
  };

  const closeCarrierModal = () => {
    setEditingCarrier(null);
    setEditingStop(null);
    setDeletingStop(null);
  };

  const saveCarrier = useAction(
    async () => {
      if (!carrierForm.name.trim()) {
        throw new Error('Tên nhà xe bắt buộc');
      }
      const sortOrder =
        editingCarrier === 'new'
          ? (carriersQ.data?.length ?? 0) * 10 + 10
          : (editingCarrier as ShippingCarrier).sortOrder;
      const body = carrierToInput(carrierForm, sortOrder);
      if (editingCarrier === 'new') {
        const created = await shippingApi.createCarrier(body);
        setEditingCarrier(created);
        return created;
      }
      return shippingApi.updateCarrier((editingCarrier as ShippingCarrier).id, body);
    },
    {
      success: editingCarrier === 'new' ? 'Đã thêm nhà xe — tiếp tục thêm điểm dừng' : 'Đã cập nhật nhà xe',
      onDone: (row) => {
        if (editingCarrier === 'new' && row) {
          setEditingCarrier(row);
          void carriersQ.refetch();
          return;
        }
        closeCarrierModal();
      },
    },
  );

  const deleteCarrier = useAction(() => shippingApi.deleteCarrier(deletingCarrier!.id), {
    success: 'Đã xóa nhà xe',
    onDone: () => setDeletingCarrier(null),
  });

  const resetStopGeoUi = () => {
    setStopSuggestions([]);
    setStopSuggestOpen(false);
    setStopLocating(false);
    setStopGeoError(null);
    stopPinFromMapRef.current = false;
    stopSelectedPlaceRef.current = false;
  };

  const openNewStop = () => {
    resetStopGeoUi();
    setEditingStop('new');
    setStopForm(emptyStopForm());
  };
  const openEditStop = (row: ShippingCarrierStop) => {
    resetStopGeoUi();
    stopSelectedPlaceRef.current = true;
    setEditingStop(row);
    setStopForm(stopToForm(row));
  };

  const pickStopSuggestion = async (row: GeoPlaceSuggestion) => {
    setStopSuggestOpen(false);
    setStopSuggestions([]);
    setStopLocating(true);
    setStopGeoError(null);
    try {
      const detail = await geoApi.placeDetail(row.placeId);
      stopSelectedPlaceRef.current = true;
      stopPinFromMapRef.current = false;
      setStopForm((f) => ({
        ...f,
        name: f.name.trim() || detail.name || row.mainText || f.name,
        addressText: detail.formattedAddress || row.description,
        latitude: Number(detail.latitude),
        longitude: Number(detail.longitude),
      }));
    } catch (err) {
      setStopGeoError(err instanceof Error ? err.message : 'Không lấy được tọa độ địa điểm');
    } finally {
      setStopLocating(false);
    }
  };

  const saveStop = useAction(
    () => {
      if (editingCarrierId == null) {
        return Promise.reject(new Error('Lưu nhà xe trước khi thêm điểm dừng'));
      }
      if (!stopForm.name.trim() || !stopForm.addressText.trim()) {
        return Promise.reject(new Error('Tên và địa chỉ điểm dừng bắt buộc'));
      }
      const sortOrder =
        editingStop === 'new'
          ? (stopsQ.data?.length ?? 0) * 10 + 10
          : (editingStop as ShippingCarrierStop).sortOrder;
      let body: ShippingCarrierStopInput;
      try {
        body = stopToInput(stopForm, sortOrder);
      } catch (err) {
        return Promise.reject(err instanceof Error ? err : new Error('Thiếu tọa độ điểm dừng'));
      }
      return editingStop === 'new'
        ? shippingApi.createStop(editingCarrierId, body)
        : shippingApi.updateStop(editingCarrierId, (editingStop as ShippingCarrierStop).id, body);
    },
    {
      success: editingStop === 'new' ? 'Đã thêm điểm dừng' : 'Đã cập nhật điểm dừng',
      onDone: () => {
        setEditingStop(null);
        void stopsQ.refetch();
        void carriersQ.refetch();
      },
    },
  );

  const deleteStop = useAction(
    () => shippingApi.deleteStop(editingCarrierId!, deletingStop!.id),
    {
      success: 'Đã xóa điểm dừng',
      onDone: () => {
        setDeletingStop(null);
        void stopsQ.refetch();
        void carriersQ.refetch();
      },
    },
  );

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
            {maxDeliveryKm != null ? ` (${maxDeliveryKm} km)` : ''}. Phí bậc nhà xe là cước tham chiếu
            (khách trả ngoài; web không thu). Không cần dòng 0–{alwaysFreeKm ?? 3} km phí 0 — free gần lấy từ
            cấu hình phía trên.
          </p>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[640px] text-left text-small">
              <thead className="border-b border-line text-micro uppercase tracking-wide text-ink-faint">
                <tr>
                  <th className="py-2 pr-3 font-medium">Từ km</th>
                  <th className="py-2 pr-3 font-medium">Đến km</th>
                  <th className="py-2 pr-3 font-medium">Phí / cước tham chiếu</th>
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
                            {money(rule.fee)}
                            <span className="ml-1 text-micro text-ink-muted">(trả nhà xe ngoài)</span>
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
            Dùng khi «Bắt đầu giao» chọn loại Nhà xe. Mỗi nhà xe cần điểm dừng có tọa độ để gợi ý điểm nhận gần khách.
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
                    <th className="py-2 pr-3 font-medium">Điểm dừng</th>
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
                      <td className="py-2.5 pr-3 tabular-nums text-ink-muted">
                        {(row.stops ?? []).filter((s) => s.active).length}
                        <span className="text-ink-faint"> / {(row.stops ?? []).length}</span>
                      </td>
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
                      <td colSpan={6} className="py-6 text-center text-ink-muted">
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
                  fromKm: handler === 'bus' ? String(busHandoffKm) : f.fromKm,
                  toKm: handler === 'bus' ? String(maxDeliveryKm ?? '') : f.toKm,
                  note:
                    handler === 'bus' && !f.note
                      ? 'Người nhận trả cước thẳng cho nhà xe khi nhận hàng.'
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
          <label className="block text-small">
            <span className="text-ink-muted">
              {formIsBus ? 'Cước tham chiếu nhà xe (₫)' : 'Phí cửa hàng thu (₫)'}
            </span>
            <Input
              className="mt-1"
              type="number"
              min={0}
              step="1000"
              value={form.fee}
              onChange={(e) => setForm((f) => ({ ...f, fee: e.target.value }))}
              required
            />
            {formIsBus && (
              <p className="mt-1 text-micro text-ink-muted">
                Hiện cho khách trước khi đặt. Web không thu — khách trả nhà xe khi nhận hàng. «Đến km» =
                Giao xa nhất
                {maxDeliveryKm != null ? ` (${maxDeliveryKm} km)` : ''}.
              </p>
            )}
          </label>
          <label className="block text-small">
            <span className="text-ink-muted">Ghi chú nội bộ</span>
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
        onClose={closeCarrierModal}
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

          {editingCarrierId != null && (
            <div className="space-y-2 border-t border-line pt-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <p className="text-small font-medium text-ink">Điểm dừng trên tuyến</p>
                  <p className="text-micro text-ink-muted">
                    Bắt buộc tọa độ — hệ thống so với địa chỉ khách để gợi ý điểm nhận.
                  </p>
                </div>
                <Button type="button" variant="ghost" icon={<Plus size={14} />} onClick={openNewStop}>
                  Thêm điểm
                </Button>
              </div>
              {stopsQ.isLoading ? (
                <p className="text-small text-ink-muted">Đang tải điểm dừng…</p>
              ) : (stopsQ.data ?? []).length === 0 ? (
                <p className="text-small text-ink-muted">Chưa có điểm dừng.</p>
              ) : (
                <ul className="divide-y divide-line rounded-md border border-line">
                  {(stopsQ.data ?? []).map((stop) => (
                    <li key={stop.id} className="flex flex-wrap items-start justify-between gap-2 px-3 py-2">
                      <div className="min-w-0">
                        <p className="text-small font-medium text-ink">
                          {stop.name}{' '}
                          <Chip tone={stop.active ? 'green' : 'neutral'}>
                            {stop.active ? 'Dùng' : 'Tắt'}
                          </Chip>
                        </p>
                        <p className="text-micro text-ink-muted">{stop.addressText}</p>
                      </div>
                      <div className="shrink-0">
                        <Button type="button" variant="ghost" icon={<Pencil size={14} />} onClick={() => openEditStop(stop)}>
                          Sửa
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          icon={<Trash2 size={14} />}
                          onClick={() => setDeletingStop(stop)}
                        >
                          Xóa
                        </Button>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="ghost" onClick={closeCarrierModal}>
              {editingCarrier === 'new' ? 'Hủy' : 'Đóng'}
            </Button>
            <Button type="submit" loading={saveCarrier.isPending}>
              {editingCarrier === 'new' ? 'Lưu nhà xe' : 'Lưu thông tin'}
            </Button>
          </div>
        </form>
      </Modal>

      <Modal
        open={stopModalOpen}
        onClose={() => {
          resetStopGeoUi();
          setEditingStop(null);
        }}
        title={editingStop === 'new' ? 'Thêm điểm dừng' : 'Sửa điểm dừng'}
      >
        <form
          className="space-y-3"
          onSubmit={(e) => {
            e.preventDefault();
            saveStop.mutate();
          }}
        >
          <label className="block text-small">
            <span className="text-ink-muted">Tên điểm</span>
            <Input
              className="mt-1"
              value={stopForm.name}
              onChange={(e) => setStopForm((f) => ({ ...f, name: e.target.value }))}
              placeholder="VD: Bến xe Mỹ Đình"
              required
            />
          </label>
          <div className="relative block text-small">
            <span className="text-ink-muted">Địa chỉ</span>
            <Input
              className="mt-1"
              value={stopForm.addressText}
              onChange={(e) => {
                stopSelectedPlaceRef.current = false;
                setStopForm((f) => ({ ...f, addressText: e.target.value }));
              }}
              onFocus={() => {
                if (stopSuggestions.length > 0) setStopSuggestOpen(true);
              }}
              onBlur={() => {
                window.setTimeout(() => setStopSuggestOpen(false), 150);
              }}
              placeholder="Gõ để gợi ý — vd. Bến xe Mỹ Đình, Hà Nội"
              autoComplete="off"
              required
            />
            <p className="mt-1 text-micro text-ink-muted">
              Chọn một gợi ý để gắn tọa độ; hoặc bấm/kéo trên bản đồ.
            </p>
            {stopSuggestOpen && stopSuggestions.length > 0 && (
              <ul
                className="absolute z-20 mt-1 max-h-56 w-full overflow-auto rounded-md border border-line bg-card shadow-md"
                role="listbox"
              >
                {stopSuggestions.map((s) => (
                  <li key={s.placeId}>
                    <button
                      type="button"
                      className="w-full px-3 py-2 text-left hover:bg-rowalt"
                      onMouseDown={(e) => e.preventDefault()}
                      onClick={() => void pickStopSuggestion(s)}
                    >
                      <div className="font-medium text-ink">{s.mainText || s.description}</div>
                      {s.secondaryText ? (
                        <div className="text-micro text-ink-muted">{s.secondaryText}</div>
                      ) : null}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div className="space-y-1">
            <p className="text-small text-ink-muted">Vị trí trên bản đồ (bắt buộc)</p>
            {stopLocating ? (
              <p className="text-micro text-ink-muted">Đang lấy vị trí…</p>
            ) : stopForm.latitude != null && stopForm.longitude != null ? (
              <p className="text-micro tabular-nums text-ink-muted">
                {stopForm.latitude.toFixed(6)}, {stopForm.longitude.toFixed(6)}
              </p>
            ) : (
              <p className="text-micro text-red-fg">Chưa có tọa độ — chọn gợi ý địa chỉ hoặc bấm trên bản đồ.</p>
            )}
            {stopGeoError ? <p className="text-micro text-red-fg">{stopGeoError}</p> : null}
            <GoongMapPicker
              open={stopModalOpen}
              latitude={stopForm.latitude}
              longitude={stopForm.longitude}
              fallbackCenter={shopCenter}
              onChange={(pos) => {
                stopPinFromMapRef.current = true;
                stopSelectedPlaceRef.current = false;
                setStopForm((f) => ({ ...f, latitude: pos.lat, longitude: pos.lng }));
              }}
            />
          </div>
          <label className="flex items-center gap-2 text-small">
            <input
              type="checkbox"
              checked={stopForm.active}
              onChange={(e) => setStopForm((f) => ({ ...f, active: e.target.checked }))}
            />
            <span>Đang dùng (đưa vào gợi ý giao hàng)</span>
          </label>
          <div className="flex justify-end gap-2 pt-2">
            <Button
              type="button"
              variant="ghost"
              onClick={() => {
                resetStopGeoUi();
                setEditingStop(null);
              }}
            >
              Hủy
            </Button>
            <Button type="submit" loading={saveStop.isPending || stopLocating}>
              Lưu điểm dừng
            </Button>
          </div>
        </form>
      </Modal>

      <ConfirmDialog
        open={deletingCarrier != null}
        danger
        title="Xóa nhà xe?"
        message={deletingCarrier ? `Xóa «${deletingCarrier.displayName}» và toàn bộ điểm dừng?` : ''}
        confirmLabel="Xóa"
        onConfirm={() => deleteCarrier.mutate()}
        onClose={() => setDeletingCarrier(null)}
      />

      <ConfirmDialog
        open={deletingStop != null}
        danger
        title="Xóa điểm dừng?"
        message={deletingStop ? `Xóa «${deletingStop.name}»?` : ''}
        confirmLabel="Xóa"
        onConfirm={() => deleteStop.mutate()}
        onClose={() => setDeletingStop(null)}
      />
    </>
  );
}
