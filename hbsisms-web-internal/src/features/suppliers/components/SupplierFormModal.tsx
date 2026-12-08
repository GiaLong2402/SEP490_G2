import { useEffect, useState } from 'react';
import { GOODS_GROUPS, goodsGroupMeta, supplierTypeMeta, type GoodsGroup, type SupplierType } from '@/shared/domain/enums';
import { useAction } from '@/shared/api/useAction';
import { Button, Checkbox, Field, InfoTip, Input, Modal, Select, Textarea } from '@/shared/ui';
import { suppliersApi } from '../api';
import type { SupplierListItem } from '../types';

const empty = { name: '', supplierType: 'other' as SupplierType, taxCode: '', contactName: '', phone: '', email: '', address: '', note: '', isActive: true, goodsGroups: [] as GoodsGroup[] };
const DRY_GROUPS = GOODS_GROUPS.filter((g) => g !== 'cold');
const TYPES = Object.keys(supplierTypeMeta) as SupplierType[];

/** Kiểm tra giống API: di động 10 số hoặc máy bàn 11 số, bắt đầu bằng 0 (cho phép +84, dấu cách, chấm, gạch). */
function phoneError(raw: string) {
  const v = raw.trim();
  if (!v) return undefined;
  let digits = v.replace(/[\s.()-]/g, '');
  if (digits.startsWith('+84')) digits = `0${digits.slice(3)}`;
  return /^0\d{9,10}$/.test(digits) ? undefined : 'Số điện thoại gồm 10 hoặc 11 số, bắt đầu bằng 0';
}

export function SupplierFormModal({ open, supplier, initialName, onClose, onSaved }: { open: boolean; supplier?: SupplierListItem; /** Tạo mới: điền sẵn tên (vd. chữ vừa gõ ở ô chọn nhà cung cấp). */ initialName?: string; onClose: () => void; onSaved?: (supplier: SupplierListItem) => void }) {
  const [form, setForm] = useState(empty);
  const [touched, setTouched] = useState(false);
  useEffect(() => {
    if (!open) return;
    setTouched(false);
    setForm(
      supplier
        ? { name: supplier.name, supplierType: supplier.supplierType ?? 'other', taxCode: supplier.taxCode ?? '', contactName: supplier.contactName ?? '', phone: supplier.phone ?? '', email: supplier.email ?? '', address: supplier.address ?? '', note: supplier.note ?? '', isActive: supplier.isActive, goodsGroups: supplier.goodsGroups ?? [] }
        : { ...empty, name: initialName ?? '' },
    );
  }, [open, supplier, initialName]);
  const set = <K extends keyof typeof empty>(key: K, value: (typeof empty)[K]) => setForm((f) => ({ ...f, [key]: value }));
  const toggleGroup = (g: GoodsGroup) =>
    setForm((f) => ({ ...f, goodsGroups: f.goodsGroups.includes(g) ? f.goodsGroups.filter((x) => x !== g) : [...f.goodsGroups, g] }));

  const errors = {
    name: !form.name.trim() ? 'Vui lòng nhập tên nhà cung cấp' : undefined,
    phone: phoneError(form.phone),
    email: form.email.trim() && !/^\S+@\S+\.\S+$/.test(form.email.trim()) ? 'Email không hợp lệ' : undefined,
    taxCode: form.taxCode.trim() && !/^\d{10}(-\d{3})?$/.test(form.taxCode.trim()) ? 'Mã số thuế gồm 10 số, hoặc 10 số kèm đuôi -xxx' : undefined,
  };
  const save = useAction(
    () => {
      const clean = (value: string) => value.trim() || null;
      const body = { name: form.name.trim(), supplierType: form.supplierType, taxCode: clean(form.taxCode), contactName: clean(form.contactName), phone: clean(form.phone), email: clean(form.email), address: clean(form.address), note: clean(form.note), isActive: form.isActive, goodsGroups: GOODS_GROUPS.filter((g) => form.goodsGroups.includes(g)) };
      return supplier ? suppliersApi.update(supplier.id, body) : suppliersApi.create(body);
    },
    {
      success: (s) => `Đã lưu nhà cung cấp ${s.name}`,
      onDone: (s) => {
        onClose();
        onSaved?.(s);
      },
    },
  );
  const err = (key: keyof typeof errors) => (touched ? errors[key] : undefined);

  return (
    <Modal
      open={open}
      title={supplier ? `Sửa nhà cung cấp ${supplier.code}` : 'Thêm nhà cung cấp'}
      width="lg"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (!Object.values(errors).some(Boolean)) save.mutate();
      }}
      footer={<><Button onClick={onClose}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={save.isPending}>Lưu</Button></>}
    >
      <div className="grid gap-3 sm:grid-cols-2">
        <Field label="Tên nhà cung cấp" required error={err('name')}>
          <Input value={form.name} onChange={(e) => set('name', e.target.value)} maxLength={160} />
        </Field>
        <Field label="Loại">
          <Select value={form.supplierType} onChange={(e) => set('supplierType', e.target.value as SupplierType)}>
            {TYPES.map((t) => <option key={t} value={t}>{supplierTypeMeta[t].label}</option>)}
          </Select>
        </Field>
        <fieldset className="rounded-md border border-line px-3 pb-2.5 pt-1.5 sm:col-span-2">
          <legend className="flex items-center gap-1 px-1 text-small font-medium text-ink">
            Nhóm hàng bán
            <InfoTip label="Nhóm hàng là gì">
              <span className="block">Tick những nhóm nhà cung cấp này bán. Khi lập phiếu nhập, nhà cung cấp đúng nhóm sẽ hiện lên trước, chọn khác nhóm sẽ có cảnh báo.</span>
              <span className="block">Kho lạnh gồm mọi hải sản (cá, mực, tôm…). Bán cả khay và túi thì tick cả hai.</span>
            </InfoTip>
          </legend>
          <div className="grid grid-cols-[5rem_1fr] items-center gap-x-3 gap-y-2">
            <span className="text-small text-ink-muted">Kho lạnh</span>
            <div className="flex flex-wrap items-center gap-x-6 gap-y-2">
              <Checkbox label="Hải sản" checked={form.goodsGroups.includes('cold')} onChange={() => toggleGroup('cold')} />
            </div>
            <span className="text-small text-ink-muted">Kho khô</span>
            <div className="flex flex-wrap items-center gap-x-6 gap-y-2">
              {DRY_GROUPS.map((g) => (
                <Checkbox key={g} label={goodsGroupMeta[g].label} checked={form.goodsGroups.includes(g)} onChange={() => toggleGroup(g)} />
              ))}
            </div>
          </div>
        </fieldset>
        <Field label="Người liên hệ"><Input value={form.contactName} onChange={(e) => set('contactName', e.target.value)} maxLength={120} /></Field>
        <Field label="Điện thoại" error={err('phone')}><Input inputMode="tel" value={form.phone} onChange={(e) => set('phone', e.target.value)} maxLength={20} /></Field>
        <Field label="Email" error={err('email')}><Input type="email" value={form.email} onChange={(e) => set('email', e.target.value)} maxLength={120} /></Field>
        <Field label="Mã số thuế" error={err('taxCode')}><Input inputMode="numeric" value={form.taxCode} onChange={(e) => set('taxCode', e.target.value)} maxLength={20} /></Field>
        <Field label="Địa chỉ" className="sm:col-span-2"><Input value={form.address} onChange={(e) => set('address', e.target.value)} maxLength={300} /></Field>
        <Field label="Ghi chú" className="sm:col-span-2"><Textarea value={form.note} onChange={(e) => set('note', e.target.value)} maxLength={2000} /></Field>
        <div className="sm:col-span-2">
          <Checkbox label="Đang hợp tác" checked={form.isActive} onChange={(e) => set('isActive', e.target.checked)} />
          {!form.isActive && <p className="mt-1 text-small text-ink-faint">Phiếu nhập cũ vẫn giữ nguyên, nhưng không chọn được nhà cung cấp này cho phiếu mới.</p>}
        </div>
      </div>
    </Modal>
  );
}
