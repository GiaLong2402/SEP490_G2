import { useEffect, useMemo, useState } from 'react';
import { useAction } from '@/shared/api/useAction';
import type { ID } from '@/shared/domain/entities';
import { paymentMethodLabels, type FulfillmentMethod, type PaymentMethod } from '@/shared/domain/enums';
import { formatThousands, money, parseThousands } from '@/shared/lib/format';
import { Button, Field, Input, Modal, Select } from '@/shared/ui';
import { paymentsApi } from '../api';

interface Props {
  open: boolean;
  onClose: () => void;
  customerId: ID | null;
  customerName: string | null;
  /** Mỗi lần thu luôn gắn với một đơn (không còn thu công nợ chung). */
  order: { id: ID; code: string; outstanding: number };
  defaultMethod?: PaymentMethod;
  /** Giao đi (shop/đối tác): chỉ CK. Khách lấy tại quầy: tiền mặt + CK. */
  fulfillmentMethod?: FulfillmentMethod | null;
  /** Gọi sau khi ghi nhận thành công (trước khi đóng). */
  onSuccess?: () => void;
}

/** Sale ghi nhận: không COD. PayOS gộp vào bank_transfer. */
const STAFF_METHODS: PaymentMethod[] = ['cash', 'bank_transfer'];

function toStaffPaymentMethod(method: PaymentMethod, allowed: PaymentMethod[]): PaymentMethod {
  const mapped = method === 'payos' || method === 'cod' ? 'bank_transfer' : method;
  return allowed.includes(mapped) ? mapped : allowed[0]!;
}

function methodsForFulfillment(fulfillment?: FulfillmentMethod | null): PaymentMethod[] {
  if (fulfillment != null && fulfillment !== 'pickup') return ['bank_transfer'];
  return STAFF_METHODS;
}

export function PaymentFormModal({
  open,
  onClose,
  customerId,
  customerName,
  order,
  defaultMethod = 'bank_transfer',
  fulfillmentMethod = null,
  onSuccess,
}: Props) {
  const limit = order.outstanding;
  const allowed = useMemo(() => methodsForFulfillment(fulfillmentMethod), [fulfillmentMethod]);
  /** Chỉ chữ số; hiển thị qua formatThousands (139000 → 139.000). */
  const [digits, setDigits] = useState('');
  const [method, setMethod] = useState<PaymentMethod>(toStaffPaymentMethod(defaultMethod, allowed));
  const [reference, setReference] = useState('');
  const [touched, setTouched] = useState(false);

  useEffect(() => {
    if (!open) return;
    setDigits(limit > 0 ? String(Math.round(limit)) : '');
    setMethod(toStaffPaymentMethod(defaultMethod, allowed));
    setReference('');
    setTouched(false);
  }, [open, limit, defaultMethod, allowed]);

  const value = Number(digits) || 0;
  /** Thu theo đơn: một lần đủ phần còn lại. */
  const valid = value > 0 && value === limit;
  const create = useAction(() => paymentsApi.create({ customerId, orderId: order.id, method, amount: value, reference: reference.trim() || null, note: null }), {
    success: (p) => `Đã ghi nhận ${money(p.amount)} (${p.code})`,
    onDone: () => {
      onSuccess?.();
      onClose();
    },
  });

  return (
    <Modal
      open={open}
      title="Ghi nhận thanh toán"
      onClose={onClose}
      onSubmit={() => {
        setTouched(true);
        if (valid) create.mutate();
      }}
      footer={<><Button onClick={onClose}>Hủy bỏ</Button><Button type="submit" variant="primary" loading={create.isPending}>Ghi nhận</Button></>}
    >
      <div className="space-y-3">
        <p className="text-ink-muted">
          {customerName}
          {` · đơn ${order.code}`}. Còn phải thu <span className="num font-semibold text-ink">{money(limit)}</span>. Thu đủ một lần.
        </p>
        <Field
          label="Số tiền (₫)"
          required
          error={touched && !valid ? `Phải thu đủ ${money(limit)}` : undefined}
        >
          <Input
            inputMode="numeric"
            autoComplete="off"
            className="num text-right"
            value={formatThousands(digits)}
            readOnly
            onChange={(e) => setDigits(parseThousands(e.target.value))}
          />
        </Field>
        <Field label="Phương thức" required>
          <Select
            value={method}
            onChange={(e) => setMethod(e.target.value as PaymentMethod)}
            disabled={allowed.length === 1}
          >
            {allowed.map((m) => <option key={m} value={m}>{paymentMethodLabels[m]}</option>)}
          </Select>
        </Field>
        <Field label="Mã tham chiếu"><Input placeholder="Mã giao dịch ngân hàng..." value={reference} onChange={(e) => setReference(e.target.value)} /></Field>
      </div>
    </Modal>
  );
}
