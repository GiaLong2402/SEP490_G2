import { Fragment, useEffect, useMemo, useRef, useState, type InputHTMLAttributes } from 'react';
import { useQuery } from '@tanstack/react-query';
import { ChevronRight, Pencil, Plus, Trash2 } from 'lucide-react';
import { useAction } from '@/shared/api/useAction';
import {
  shippingApi,
  type DeliveryFeeHandler,
  type DeliveryFeeRule,
  type DeliveryFeeRuleInput,
  type ShippingCarrier,
  type ShippingCarrierDriver,
  type ShippingCarrierInput,
  type ShippingCarrierStop,
  type ShippingCarrierStopInput,
} from '@/shared/api/shipping';
import { geoApi, type GeoPlaceSuggestion } from '@/shared/api/geo';
import { GoongMapPicker } from '@/shared/maps/GoongMapPicker';
import { money, num } from '@/shared/lib/format';
import {
  Button,
  Card,
  Checkbox,
  ConfirmDialog,
  ErrorState,
  Field,
  InfoTip,
  Input,
  Modal,
  PageHeader,
  PageLoading,
  RowAction,
  Select,
} from '@/shared/ui';
import { adminApi } from '../api';
import type { AppConfig } from '../types';

type ConfigItem = { key: string; label: string; unit: 'km' | '₫'; tip: string; emptyText?: string };

const CONFIG_GROUPS: { title: string; items: ConfigItem[] }[] = [
  {
    title: 'Phạm vi giao',
    items: [
      {
        key: 'max_delivery_km',
        label: 'Giao xa nhất',
        unit: 'km',
        tip: 'Xa hơn mức này khách chỉ nhận tại cửa hàng.',
        emptyText: 'Không giới hạn',
      },
      {
        key: 'bus_handoff_km',
        label: 'Gửi nhà xe từ',
        unit: 'km',
        tip: 'Từ mức này đơn gửi qua nhà xe, khách trả cước cho nhà xe.',
      },
    ],
  },
  {
    title: 'Miễn phí giao',
    items: [
      {
        key: 'always_free_ship_max_km',
        label: 'Mọi đơn trong',
        unit: 'km',
        tip: 'Trong khoảng này đơn nào cũng miễn phí giao. Nhập 0 nếu không áp dụng.',
      },
      {
        key: 'free_ship_max_km',
        label: 'Đơn lớn trong',
        unit: 'km',
        tip: 'Trong khoảng này, đơn đạt mức tiền bên cạnh được miễn phí giao.',
      },
      {
        key: 'free_ship_threshold',
        label: 'Đơn lớn từ',
        unit: '₫',
        tip: 'Tiền hàng tối thiểu để được miễn phí giao.',
      },
    ],
  },
];

const STOP_AUTOCOMPLETE_MS = 350;
const STOP_REVERSE_MS = 450;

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

type DriverForm = { name: string; phone: string; licensePlate: string };

const emptyDriverForm = (): DriverForm => ({ name: '', phone: '', licensePlate: '' });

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

/** Ô số có đơn vị ở cuối; id và aria-* từ Field rơi thẳng vào thẻ input. */
function UnitInput({ unit, ...rest }: InputHTMLAttributes<HTMLInputElement> & { unit: string }) {
  return (
    <div className="relative">
      <Input inputMode="numeric" autoComplete="off" {...rest} className="pr-10 tabular-nums" />
      <span aria-hidden className="pointer-events-none absolute inset-y-0 right-3 flex items-center text-body text-ink-muted">
        {unit}
      </span>
    </div>
  );
}

/** Các ngưỡng giao hàng, lưu chung một lần — chỉ gửi những ô đã đổi. */
function ThresholdCard({ rows, onSaved }: { rows: AppConfig[]; onSaved: () => Promise<unknown> }) {
  const [draft, setDraft] = useState<Record<string, string>>({});
  const saved = (key: string) => rows.find((r) => r.key === key)?.value?.trim() ?? '';
  const valueOf = (key: string) => draft[key] ?? saved(key);
  const items = CONFIG_GROUPS.flatMap((g) => g.items).filter((item) => rows.some((r) => r.key === item.key));
  const changed = items.filter((item) => valueOf(item.key) !== saved(item.key));
  const errorOf = (item: ConfigItem) => {
    const value = valueOf(item.key);
    if (value === saved(item.key)) return undefined;
    if (value === '') return item.emptyText ? undefined : 'Vui lòng nhập số';
    return /^\d+$/.test(value) ? undefined : 'Chỉ nhập số nguyên';
  };
  const invalid = changed.some((item) => errorOf(item));

  const save = useAction(
    async () => {
      try {
        for (const item of changed) await adminApi.updateConfig(item.key, valueOf(item.key));
      } catch (err) {
        // Có thể đã lưu được vài ô trước ô lỗi: tải lại để ô nào chưa lưu vẫn còn hiện là đang sửa.
        await onSaved();
        throw err;
      }
      await onSaved();
    },
    { success: 'Đã lưu', onDone: () => setDraft({}) },
  );

  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        if (changed.length > 0 && !invalid && !save.isPending) save.mutate();
      }}
    >
      <Card
        title="Phạm vi & miễn phí giao"
        actions={
          <>
            {changed.length > 0 && (
              <Button variant="ghost" disabled={save.isPending} onClick={() => setDraft({})}>
                Hoàn tác
              </Button>
            )}
            <Button type="submit" variant="primary" disabled={changed.length === 0 || invalid} loading={save.isPending}>
              Lưu
            </Button>
          </>
        }
        flush
      >
        {items.length === 0 ? (
          <p className="py-8 text-center text-body text-ink-muted">Chưa có cấu hình giao hàng</p>
        ) : (
          <div className="grid divide-y divide-line lg:grid-cols-[2fr_3fr] lg:divide-x lg:divide-y-0">
            {CONFIG_GROUPS.map((group) => {
              const groupItems = group.items.filter((item) => items.includes(item));
              return (
                <section key={group.title} className="px-4 pb-5 pt-3.5">
                  <h3 className="mb-3 text-body font-semibold text-ink">{group.title}</h3>
                  <div className={`grid gap-4 ${group.items.length === 3 ? 'sm:grid-cols-3' : 'sm:grid-cols-2'}`}>
                    {groupItems.map((item) => {
                      const value = valueOf(item.key);
                      return (
                        <Field key={item.key} label={item.label} tip={item.tip} error={errorOf(item)}>
                          <UnitInput
                            unit={item.unit}
                            placeholder={item.emptyText}
                            disabled={save.isPending}
                            value={item.unit === '₫' && /^\d+$/.test(value) ? num(Number(value)) : value}
                            onChange={(e) => {
                              const raw = e.target.value.trim();
                              const next = item.unit === '₫' ? raw.replace(/[.\s]/g, '') : raw;
                              setDraft((d) => ({ ...d, [item.key]: next }));
                            }}
                          />
                        </Field>
                      );
                    })}
                  </div>
                </section>
              );
            })}
          </div>
        )}
      </Card>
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
  const [expandedCarrierId, setExpandedCarrierId] = useState<number | null>(null);
  const [editingDriver, setEditingDriver] = useState<ShippingCarrierDriver | 'new' | null>(null);
  const [driverForm, setDriverForm] = useState<DriverForm>(emptyDriverForm);
  const [deletingDriver, setDeletingDriver] = useState<ShippingCarrierDriver | null>(null);
  const [stopSuggestions, setStopSuggestions] = useState<GeoPlaceSuggestion[]>([]);
  const [stopSuggestOpen, setStopSuggestOpen] = useState(false);
  const [stopLocating, setStopLocating] = useState(false);
  const [stopGeoError, setStopGeoError] = useState<string | null>(null);
  // Chỉ báo ô thiếu sau khi đã bấm Lưu.
  const [ruleTouched, setRuleTouched] = useState(false);
  const [carrierTouched, setCarrierTouched] = useState(false);
  const [stopTouched, setStopTouched] = useState(false);
  const [driverTouched, setDriverTouched] = useState(false);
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

  const driversQ = useQuery({
    queryKey: ['admin-carrier-drivers', editingCarrierId],
    queryFn: ({ signal }) => shippingApi.listDrivers(editingCarrierId!, signal),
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
    setRuleTouched(false);
    setForm({ fromKm: '0', toKm: '', fee: '0', handler: 'shop', note: '' });
  };
  const openEdit = (rule: DeliveryFeeRule) => {
    setEditing(rule);
    setRuleTouched(false);
    setForm(ruleToForm(rule, maxDeliveryKm, busHandoffKm));
  };

  const saveRule = useAction(
    () => {
      if (formIsBus && maxDeliveryKm == null) {
        return Promise.reject(new Error('Vui lòng nhập «Giao xa nhất» trước khi lưu mức phí nhà xe'));
      }
      const body = formToInput(form, maxDeliveryKm, busHandoffKm);
      return editing === 'new'
        ? shippingApi.createFeeRule(body)
        : shippingApi.updateFeeRule((editing as DeliveryFeeRule).id, body);
    },
    {
      success: editing === 'new' ? 'Đã thêm mức phí' : 'Đã cập nhật mức phí',
      onDone: () => {
        setEditing(null);
        void rulesQ.refetch();
      },
    },
  );

  const deleteRule = useAction(() => shippingApi.deleteFeeRule(deleting!.id), {
    success: 'Đã xóa mức phí',
    onDone: () => setDeleting(null),
  });

  const openNewCarrier = () => {
    setEditingCarrier('new');
    setCarrierForm(emptyCarrierForm());
    setCarrierTouched(false);
    setEditingStop(null);
    setDeletingStop(null);
  };
  const openEditCarrier = (row: ShippingCarrier) => {
    setEditingCarrier(row);
    setCarrierForm(carrierToForm(row));
    setCarrierTouched(false);
    setEditingStop(null);
    setDeletingStop(null);
  };

  const closeCarrierModal = () => {
    setEditingCarrier(null);
    setEditingDriver(null);
    setDeletingDriver(null);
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
      success: editingCarrier === 'new' ? 'Đã thêm nhà xe' : 'Đã cập nhật nhà xe',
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
    setStopTouched(false);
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

  const openNewDriver = () => {
    setDriverForm(emptyDriverForm());
    setDriverTouched(false);
    setEditingDriver('new');
  };
  const openEditDriver = (row: ShippingCarrierDriver) => {
    setDriverForm({ name: row.name, phone: row.phone, licensePlate: row.licensePlate ?? '' });
    setDriverTouched(false);
    setEditingDriver(row);
  };

  const saveDriver = useAction(
    () => {
      const body = {
        name: driverForm.name.trim(),
        phone: driverForm.phone.trim(),
        licensePlate: driverForm.licensePlate.trim() || null,
      };
      return editingDriver === 'new'
        ? shippingApi.createDriver(editingCarrierId!, body)
        : shippingApi.updateDriver(editingCarrierId!, (editingDriver as ShippingCarrierDriver).id, body);
    },
    {
      success: editingDriver === 'new' ? 'Đã thêm tài xế' : 'Đã cập nhật tài xế',
      onDone: () => {
        setEditingDriver(null);
        void driversQ.refetch();
        void carriersQ.refetch();
      },
    },
  );

  const deleteDriver = useAction(
    () => shippingApi.deleteDriver(editingCarrierId!, deletingDriver!.id),
    {
      success: 'Đã xóa tài xế',
      onDone: () => {
        setDeletingDriver(null);
        void driversQ.refetch();
        void carriersQ.refetch();
      },
    },
  );

  const isAmount = (raw: string) => raw.trim() !== '' && Number(raw) >= 0;
  const ruleErrors = {
    fromKm: isAmount(form.fromKm) ? undefined : 'Vui lòng nhập số km',
    toKm: !formIsBus && form.toKm.trim() !== '' && !isAmount(form.toKm) ? 'Số km không hợp lệ' : undefined,
    fee: isAmount(form.fee) ? undefined : 'Vui lòng nhập phí',
  };
  const submitRule = () => {
    setRuleTouched(true);
    if (!ruleErrors.fromKm && !ruleErrors.toKm && !ruleErrors.fee) saveRule.mutate();
  };

  const submitCarrier = () => {
    setCarrierTouched(true);
    if (carrierForm.name.trim()) saveCarrier.mutate();
  };
  const stopHasPin = stopForm.latitude != null && stopForm.longitude != null;
  const submitStop = () => {
    setStopTouched(true);
    if (stopForm.name.trim() && stopForm.addressText.trim() && stopHasPin) saveStop.mutate();
  };
  const submitDriver = () => {
    setDriverTouched(true);
    if (driverForm.name.trim() && driverForm.phone.trim()) saveDriver.mutate();
  };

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
  const rangeText = (rule: DeliveryFeeRule) => {
    const to = displayHandlerBus(rule) ? (maxDeliveryKm ?? rule.toKm) : rule.toKm;
    return to == null ? `Từ ${num(rule.fromKm)} km` : `${num(rule.fromKm)} – ${num(to)} km`;
  };
  const displayHandlerBus = (rule: DeliveryFeeRule) =>
    rule.handler === 'bus' || rule.customerPaysCarrier || isFarTier(Number(rule.fromKm) || 0, busHandoffKm);

  return (
    <>
      <PageHeader title="Cài đặt giao hàng" />

      <div className="space-y-4">
        <ThresholdCard
          rows={configQ.data ?? []}
          onSaved={() => Promise.all([configQ.refetch(), rulesQ.refetch()])}
        />

        <Card
          title="Bảng phí giao"
          actions={
            <Button type="button" icon={<Plus size={14} />} onClick={openNew}>
              Thêm mức phí
            </Button>
          }
          flush
        >
          {rules.length === 0 ? (
            <p className="py-8 text-center text-body text-ink-muted">Chưa có mức phí</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[720px] table-fixed text-left text-body">
                <thead className="bg-thead text-small text-ink-muted">
                  <tr>
                    <th className="w-[20%] py-2.5 pl-4 pr-3 font-semibold">Khoảng cách</th>
                    <th className="w-[18%] px-3 py-2.5 font-semibold">
                      <span className="inline-flex items-center gap-1">
                        Phí giao
                        <InfoTip label="Ghi chú: Phí giao">
                          Với nhà xe đây là cước tham khảo, khách trả thẳng cho nhà xe khi nhận hàng.
                        </InfoTip>
                      </span>
                    </th>
                    <th className="w-[16%] px-3 py-2.5 font-semibold">Người giao</th>
                    <th className="px-3 py-2.5 font-semibold">Ghi chú</th>
                    <th className="w-[96px] py-2.5 pr-4"><span className="sr-only">Thao tác</span></th>
                  </tr>
                </thead>
                <tbody>
                  {rules.map((rule) => {
                    const range = rangeText(rule);
                    return (
                      <tr key={rule.id} className="border-t border-line transition-colors hover:bg-canvas">
                        <td className="whitespace-nowrap py-3.5 pl-4 pr-3 text-[14px] font-semibold leading-5 tabular-nums">{range}</td>
                        <td className="whitespace-nowrap px-3 py-3.5 tabular-nums">{money(rule.fee)}</td>
                        <td className="px-3 py-3.5">{displayHandlerBus(rule) ? 'Nhà xe' : 'Nhân viên'}</td>
                        <td className="truncate px-3 py-3.5 text-ink-muted" title={rule.note ?? undefined}>{rule.note || '—'}</td>
                        <td className="whitespace-nowrap py-2 pr-4 text-right">
                          <RowAction label="Sửa" aria-label={`Sửa mức phí ${range}`} onClick={() => openEdit(rule)}>
                            <Pencil size={15} aria-hidden />
                          </RowAction>
                          <RowAction label="Xóa" danger aria-label={`Xóa mức phí ${range}`} onClick={() => setDeleting(rule)}>
                            <Trash2 size={15} aria-hidden />
                          </RowAction>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </Card>

        <Card
          title="Danh bạ nhà xe"
          actions={
            <Button type="button" icon={<Plus size={14} />} onClick={openNewCarrier}>
              Thêm nhà xe
            </Button>
          }
          flush
        >
          {carriersQ.isLoading ? (
            <p className="py-8 text-center text-body text-ink-muted">Đang tải…</p>
          ) : carriersError ? (
            <ErrorState error={carriersError} onRetry={() => void carriersQ.refetch()} />
          ) : carriers.length === 0 ? (
            <p className="py-8 text-center text-body text-ink-muted">Chưa có nhà xe</p>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[940px] table-fixed text-left text-body">
                <thead className="bg-thead text-small text-ink-muted">
                  <tr>
                    <th className="w-[22%] py-2.5 pl-4 pr-3 font-semibold">Nhà xe</th>
                    <th className="w-[14%] px-3 py-2.5 font-semibold">Tuyến</th>
                    <th className="w-[13%] px-3 py-2.5 font-semibold">Hotline</th>
                    <th className="w-[13%] px-3 py-2.5 font-semibold">Trạng thái</th>
                    <th className="w-[9%] px-3 py-2.5 font-semibold">Tài xế</th>
                    <th className="w-[10%] whitespace-nowrap px-3 py-2.5 font-semibold">Điểm dừng</th>
                    <th className="px-3 py-2.5 font-semibold">Ghi chú</th>
                    <th className="w-[96px] py-2.5 pr-4"><span className="sr-only">Thao tác</span></th>
                  </tr>
                </thead>
                <tbody>
                  {carriers.map((row) => {
                    const drivers = row.drivers ?? [];
                    const stops = (row.stops ?? []).filter((s) => s.active);
                    const expanded = expandedCarrierId === row.id;
                    const toggle = () => setExpandedCarrierId(expanded ? null : row.id);
                    return (
                      <Fragment key={row.id}>
                        <tr
                          className={`cursor-pointer border-t border-line transition-colors ${expanded ? 'bg-canvas' : 'hover:bg-canvas'}`}
                          onClick={(e) => {
                            if (!(e.target as HTMLElement).closest('button')) toggle();
                          }}
                        >
                          <td className="py-3.5 pl-4 pr-3">
                            <button
                              type="button"
                              className="flex max-w-full items-center gap-2.5 text-left hover:text-primary"
                              aria-expanded={expanded}
                              onClick={toggle}
                            >
                              <ChevronRight
                                size={16}
                                aria-hidden
                                className={`shrink-0 text-ink-muted transition-transform ${expanded ? 'rotate-90' : ''}`}
                              />
                              <span className={`truncate text-[14px] font-semibold leading-5 ${row.active ? '' : 'text-ink-muted'}`} title={row.name}>
                                {row.name}
                              </span>
                            </button>
                          </td>
                          <td className="truncate px-3 py-3.5" title={row.route ?? undefined}>{row.route || '—'}</td>
                          <td className="whitespace-nowrap px-3 py-3.5 tabular-nums">{row.phone || '—'}</td>
                          <td className="px-3 py-3.5">
                            <span
                              className={`inline-flex items-center gap-2 whitespace-nowrap font-semibold ${row.active ? 'text-green-fg' : 'text-red-fg'}`}
                            >
                              <span aria-hidden className="h-2 w-2 shrink-0 rounded-full bg-current" />
                              {row.active ? 'Đang dùng' : 'Ngừng dùng'}
                            </span>
                          </td>
                          <td className="px-3 py-3.5 tabular-nums">
                            {drivers.length || <span className="text-ink-faint">Chưa có</span>}
                          </td>
                          <td className="px-3 py-3.5 tabular-nums">
                            {stops.length || <span className="text-ink-faint">Chưa có</span>}
                          </td>
                          <td className="truncate px-3 py-3.5 text-ink-muted" title={row.note ?? undefined}>{row.note || '—'}</td>
                          <td className="whitespace-nowrap py-2 pr-4 text-right">
                            <RowAction label="Sửa" aria-label={`Sửa ${row.displayName}`} onClick={() => openEditCarrier(row)}>
                              <Pencil size={15} aria-hidden />
                            </RowAction>
                            <RowAction
                              label="Xóa"
                              danger
                              aria-label={`Xóa ${row.displayName}`}
                              disabledReason={row.hasDeliveries ? 'Nhà xe đã có chuyến giao, bạn chuyển sang Ngừng dùng nhé' : undefined}
                              onClick={() => setDeletingCarrier(row)}
                            >
                              <Trash2 size={15} aria-hidden />
                            </RowAction>
                          </td>
                        </tr>
                        {expanded && (
                          <tr className="bg-canvas">
                            <td colSpan={8} className="pb-4 pl-[42px] pr-4">
                              <div className="grid grid-cols-2 divide-x divide-line rounded-md border border-line bg-card">
                                <div className="px-4 py-3">
                                  <p className="mb-1 text-small font-semibold text-ink-muted">Tài xế ({drivers.length})</p>
                                  {drivers.length === 0 ? (
                                    <p className="py-2 text-ink-faint">Chưa có tài xế</p>
                                  ) : (
                                    <ul className="divide-y divide-line">
                                      {drivers.map((driver) => (
                                        <li key={driver.id} className="grid grid-cols-[1.5fr_1fr_1fr] items-center gap-3 py-2.5 tabular-nums">
                                          <span className="truncate font-medium" title={driver.name}>{driver.name}</span>
                                          <span>{driver.phone}</span>
                                          <span className="text-ink-muted">{driver.licensePlate || '—'}</span>
                                        </li>
                                      ))}
                                    </ul>
                                  )}
                                </div>
                                <div className="px-4 py-3">
                                  <p className="mb-1 text-small font-semibold text-ink-muted">Điểm dừng ({stops.length})</p>
                                  {stops.length === 0 ? (
                                    <p className="py-2 text-ink-faint">Chưa có điểm dừng</p>
                                  ) : (
                                    <ul className="divide-y divide-line">
                                      {stops.map((stop) => (
                                        <li key={stop.id} className="grid grid-cols-[1fr_1.6fr] items-center gap-3 py-2.5">
                                          <span className="truncate font-medium" title={stop.name}>{stop.name}</span>
                                          <span className="truncate text-ink-muted" title={stop.addressText}>{stop.addressText}</span>
                                        </li>
                                      ))}
                                    </ul>
                                  )}
                                </div>
                              </div>
                            </td>
                          </tr>
                        )}
                      </Fragment>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      </div>

      <Modal
        open={editing != null}
        onClose={() => setEditing(null)}
        title={editing === 'new' ? 'Thêm mức phí' : 'Sửa mức phí'}
        onSubmit={submitRule}
        footer={
          <>
            <Button onClick={() => setEditing(null)}>Hủy</Button>
            <Button type="submit" variant="primary" loading={saveRule.isPending}>
              Lưu
            </Button>
          </>
        }
      >
        <div className="grid gap-x-4 gap-y-3.5 sm:grid-cols-2">
          <Field label="Từ km" required error={ruleTouched ? ruleErrors.fromKm : undefined}>
            <Input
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
                  ...(far ? { handler: 'bus' as const, toKm: String(maxDeliveryKm ?? '') } : {}),
                }));
              }}
            />
          </Field>
          <Field
            label="Đến km"
            tip={formIsBus ? 'Với nhà xe, mức này luôn bằng «Giao xa nhất».' : 'Bỏ trống nếu không giới hạn.'}
            error={ruleTouched ? ruleErrors.toKm : undefined}
          >
            <Input
              type="number"
              min={0}
              step="0.01"
              value={formIsBus ? String(maxDeliveryKm ?? '') : form.toKm}
              onChange={(e) => setForm((f) => ({ ...f, toKm: e.target.value }))}
              disabled={formIsBus}
            />
          </Field>
          <Field
            label="Người giao"
            tip={formIsBus ? `Từ ${busHandoffKm} km trở đi luôn gửi nhà xe.` : undefined}
          >
            <Select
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
          </Field>
          <Field
            label={formIsBus ? 'Cước tham khảo (₫)' : 'Phí giao (₫)'}
            required
            tip={formIsBus ? 'Khách xem trước khi đặt và trả thẳng cho nhà xe khi nhận hàng.' : undefined}
            error={ruleTouched ? ruleErrors.fee : undefined}
          >
            <Input
              type="number"
              min={0}
              step="1000"
              value={form.fee}
              onChange={(e) => setForm((f) => ({ ...f, fee: e.target.value }))}
            />
          </Field>
          <Field label="Ghi chú" className="sm:col-span-2">
            <Input value={form.note} onChange={(e) => setForm((f) => ({ ...f, note: e.target.value }))} />
          </Field>
        </div>
      </Modal>

      <ConfirmDialog
        open={deleting != null}
        danger
        title="Xóa mức phí?"
        message={deleting && <span className="font-medium text-ink">{rangeText(deleting)}</span>}
        confirmLabel="Xóa"
        onConfirm={() => deleteRule.mutate()}
        onClose={() => setDeleting(null)}
      />

      <Modal
        open={editingCarrier != null}
        onClose={closeCarrierModal}
        title={editingCarrier === 'new' ? 'Thêm nhà xe' : 'Sửa nhà xe'}
        width={editingCarrier === 'new' ? 'md' : 'lg'}
        onSubmit={submitCarrier}
        footer={
          <>
            <Button onClick={closeCarrierModal}>{editingCarrier === 'new' ? 'Hủy' : 'Đóng'}</Button>
            <Button type="submit" variant="primary" loading={saveCarrier.isPending}>
              Lưu
            </Button>
          </>
        }
      >
        <div className="grid gap-x-4 gap-y-3.5 sm:grid-cols-2">
          <Field
            label="Tên nhà xe"
            required
            error={carrierTouched && !carrierForm.name.trim() ? 'Vui lòng nhập tên nhà xe' : undefined}
          >
            <Input value={carrierForm.name} onChange={(e) => setCarrierForm((f) => ({ ...f, name: e.target.value }))} />
          </Field>
          <Field label="Tuyến">
            <Input value={carrierForm.route} onChange={(e) => setCarrierForm((f) => ({ ...f, route: e.target.value }))} />
          </Field>
          <Field label="Hotline">
            <Input
              type="tel"
              value={carrierForm.phone}
              onChange={(e) => setCarrierForm((f) => ({ ...f, phone: e.target.value }))}
            />
          </Field>
          <Field label="Ghi chú">
            <Input value={carrierForm.note} onChange={(e) => setCarrierForm((f) => ({ ...f, note: e.target.value }))} />
          </Field>
          {editingCarrierId != null && (
            <div className="sm:col-span-2">
              <Checkbox
                label="Đang dùng"
                checked={carrierForm.active}
                onChange={(e) => setCarrierForm((f) => ({ ...f, active: e.target.checked }))}
              />
            </div>
          )}
        </div>

        {editingCarrierId != null && (
          <>
            <section className="mt-5 border-t border-line pt-3">
              <div className="flex items-center justify-between gap-3">
                <h3 className="text-h2 text-ink">Tài xế</h3>
                <Button variant="ghost" icon={<Plus size={14} />} onClick={openNewDriver}>
                  Thêm tài xế
                </Button>
              </div>
              {driversQ.isLoading ? (
                <p className="py-2 text-body text-ink-muted">Đang tải…</p>
              ) : driversQ.error ? (
                <ErrorState error={driversQ.error} onRetry={() => void driversQ.refetch()} />
              ) : (driversQ.data ?? []).length === 0 ? (
                <p className="py-2 text-body text-ink-muted">Chưa có tài xế</p>
              ) : (
                <ul className="divide-y divide-line">
                  {(driversQ.data ?? []).map((driver) => (
                    <li key={driver.id} className="flex items-center gap-3 py-2 text-body">
                      <div className="grid min-w-0 flex-1 gap-x-3 gap-y-0.5 sm:grid-cols-[1.4fr_1fr_1fr]">
                        <span className="font-medium text-ink">{driver.name}</span>
                        <span className="tabular-nums text-ink-muted">{driver.phone}</span>
                        <span className="tabular-nums text-ink-muted">{driver.licensePlate}</span>
                      </div>
                      <div className="shrink-0">
                        <RowAction label="Sửa" aria-label={`Sửa tài xế ${driver.name}`} onClick={() => openEditDriver(driver)}>
                          <Pencil size={15} aria-hidden />
                        </RowAction>
                        <RowAction label="Xóa" danger aria-label={`Xóa tài xế ${driver.name}`} onClick={() => setDeletingDriver(driver)}>
                          <Trash2 size={15} aria-hidden />
                        </RowAction>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </section>

            <section className="mt-3 border-t border-line pt-3">
              <div className="flex items-center justify-between gap-3">
                <h3 className="text-h2 text-ink">Điểm dừng</h3>
                <Button variant="ghost" icon={<Plus size={14} />} onClick={openNewStop}>
                  Thêm điểm dừng
                </Button>
              </div>
              {stopsQ.isLoading ? (
                <p className="py-2 text-body text-ink-muted">Đang tải…</p>
              ) : stopsQ.error ? (
                <ErrorState error={stopsQ.error} onRetry={() => void stopsQ.refetch()} />
              ) : (stopsQ.data ?? []).length === 0 ? (
                <p className="py-2 text-body text-ink-muted">Chưa có điểm dừng</p>
              ) : (
                <ul className="divide-y divide-line">
                  {(stopsQ.data ?? []).map((stop) => (
                    <li key={stop.id} className="flex items-center gap-3 py-2 text-body">
                      <div className="min-w-0 flex-1">
                        <p className={`font-medium ${stop.active ? 'text-ink' : 'text-ink-muted'}`}>
                          {stop.name}
                          {!stop.active && <span className="ml-2 font-normal">Ngừng dùng</span>}
                        </p>
                        <p className="mt-0.5 truncate text-ink-muted" title={stop.addressText}>
                          {stop.addressText}
                        </p>
                      </div>
                      <div className="shrink-0">
                        <RowAction label="Sửa" aria-label={`Sửa điểm dừng ${stop.name}`} onClick={() => openEditStop(stop)}>
                          <Pencil size={15} aria-hidden />
                        </RowAction>
                        <RowAction label="Xóa" danger aria-label={`Xóa điểm dừng ${stop.name}`} onClick={() => setDeletingStop(stop)}>
                          <Trash2 size={15} aria-hidden />
                        </RowAction>
                      </div>
                    </li>
                  ))}
                </ul>
              )}
            </section>
          </>
        )}
      </Modal>

      <Modal
        open={stopModalOpen}
        onClose={() => {
          resetStopGeoUi();
          setEditingStop(null);
        }}
        title={editingStop === 'new' ? 'Thêm điểm dừng' : 'Sửa điểm dừng'}
        onSubmit={submitStop}
        footer={
          <>
            <Button
              onClick={() => {
                resetStopGeoUi();
                setEditingStop(null);
              }}
            >
              Hủy
            </Button>
            <Button type="submit" variant="primary" loading={saveStop.isPending || stopLocating}>
              Lưu
            </Button>
          </>
        }
      >
        <div className="space-y-3.5">
          <Field
            label="Tên điểm"
            required
            error={stopTouched && !stopForm.name.trim() ? 'Vui lòng nhập tên điểm' : undefined}
          >
            <Input value={stopForm.name} onChange={(e) => setStopForm((f) => ({ ...f, name: e.target.value }))} />
          </Field>
          <div className="relative">
            <Field
              label="Địa chỉ"
              required
              error={stopTouched && !stopForm.addressText.trim() ? 'Vui lòng nhập địa chỉ' : undefined}
            >
              <Input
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
                autoComplete="off"
              />
            </Field>
            {stopSuggestOpen && stopSuggestions.length > 0 && (
              <ul
                className="absolute z-20 mt-1 max-h-56 w-full overflow-auto rounded-md border border-line bg-card shadow-pop"
                role="listbox"
              >
                {stopSuggestions.map((s) => (
                  <li key={s.placeId}>
                    <button
                      type="button"
                      className="w-full px-3 py-2 text-left text-body hover:bg-rowalt"
                      onMouseDown={(e) => e.preventDefault()}
                      onClick={() => void pickStopSuggestion(s)}
                    >
                      <div className="font-medium text-ink">{s.mainText || s.description}</div>
                      {s.secondaryText ? <div className="text-small text-ink-muted">{s.secondaryText}</div> : null}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div>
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
            {stopGeoError || (stopTouched && !stopHasPin) ? (
              <p className="mt-1 text-small text-red-fg" role="alert">
                {stopGeoError ?? 'Chọn địa chỉ trong gợi ý hoặc bấm vào bản đồ'}
              </p>
            ) : null}
          </div>
          {editingStop !== 'new' && (
            <Checkbox
              label="Đang dùng"
              checked={stopForm.active}
              onChange={(e) => setStopForm((f) => ({ ...f, active: e.target.checked }))}
            />
          )}
        </div>
      </Modal>

      <Modal
        open={editingDriver != null && editingCarrierId != null}
        onClose={() => setEditingDriver(null)}
        title={editingDriver === 'new' ? 'Thêm tài xế' : 'Sửa tài xế'}
        onSubmit={submitDriver}
        footer={
          <>
            <Button onClick={() => setEditingDriver(null)}>Hủy</Button>
            <Button type="submit" variant="primary" loading={saveDriver.isPending}>
              Lưu
            </Button>
          </>
        }
      >
        <div className="grid gap-x-4 gap-y-3.5 sm:grid-cols-2">
          <Field
            label="Tên tài xế"
            required
            className="sm:col-span-2"
            error={driverTouched && !driverForm.name.trim() ? 'Vui lòng nhập tên tài xế' : undefined}
          >
            <Input
              value={driverForm.name}
              maxLength={120}
              onChange={(e) => setDriverForm((f) => ({ ...f, name: e.target.value }))}
            />
          </Field>
          <Field
            label="Số điện thoại"
            required
            error={driverTouched && !driverForm.phone.trim() ? 'Vui lòng nhập số điện thoại' : undefined}
          >
            <Input
              type="tel"
              value={driverForm.phone}
              maxLength={20}
              onChange={(e) => setDriverForm((f) => ({ ...f, phone: e.target.value }))}
            />
          </Field>
          <Field label="Biển số xe">
            <Input
              value={driverForm.licensePlate}
              maxLength={20}
              onChange={(e) => setDriverForm((f) => ({ ...f, licensePlate: e.target.value }))}
            />
          </Field>
        </div>
      </Modal>

      <ConfirmDialog
        open={deletingDriver != null}
        danger
        title="Xóa tài xế?"
        message={deletingDriver && <span className="font-medium text-ink">{deletingDriver.name}</span>}
        confirmLabel="Xóa"
        onConfirm={() => deleteDriver.mutate()}
        onClose={() => setDeletingDriver(null)}
      />

      <ConfirmDialog
        open={deletingCarrier != null}
        danger
        title="Xóa nhà xe?"
        message={
          deletingCarrier && (
            <>
              <span className="font-medium text-ink">{deletingCarrier.displayName}</span>
              {((deletingCarrier.drivers ?? []).length > 0 || (deletingCarrier.stops ?? []).length > 0) && (
                <p className="mt-1">Tài xế và điểm dừng của nhà xe cũng bị xóa.</p>
              )}
            </>
          )
        }
        confirmLabel="Xóa"
        onConfirm={() => deleteCarrier.mutate()}
        onClose={() => setDeletingCarrier(null)}
      />

      <ConfirmDialog
        open={deletingStop != null}
        danger
        title="Xóa điểm dừng?"
        message={deletingStop && <span className="font-medium text-ink">{deletingStop.name}</span>}
        confirmLabel="Xóa"
        onConfirm={() => deleteStop.mutate()}
        onClose={() => setDeletingStop(null)}
      />
    </>
  );
}
