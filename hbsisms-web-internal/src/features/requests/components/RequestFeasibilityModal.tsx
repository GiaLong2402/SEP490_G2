import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CheckCircle2, XCircle } from 'lucide-react';
import { Link } from 'react-router-dom';
import { customersApi } from '@/features/customers';
import { useAction } from '@/shared/api/useAction';
import { num, todayISO } from '@/shared/lib/format';
import { Button, DateInput, Field, Modal, Textarea } from '@/shared/ui';
import { requestsApi, type FeasibilityResult } from '../api';
import { useRequest } from '../hooks';
import type { RequestListItem } from '../types';
import { matchDistanceKm, requestProductLabel, requestShipAddress, requestTrayQty } from '../utils';

interface RequestFeasibilityModalProps {
  requestId: number | null;
  fallbackItem: RequestListItem | null;
  onClose: () => void;
}

export function RequestFeasibilityModal({ requestId, fallbackItem, onClose }: RequestFeasibilityModalProps) {
  const [touched, setTouched] = useState(false);
  const [form, setForm] = useState({ feasible: true, expectedDate: '', note: '' });

  const detailQuery = useRequest(requestId);
  const feasibility = detailQuery.data ?? fallbackItem;

  const customerAddresses = useQuery({
    queryKey: ['customer-addresses', feasibility?.customerId],
    queryFn: ({ signal }) => customersApi.addresses(feasibility!.customerId!, signal),
    enabled: requestId != null && feasibility?.customerId != null,
  });

  const shipAddressText = useMemo(
    () => (feasibility ? requestShipAddress(feasibility, customerAddresses.data ?? []) : null),
    [feasibility, customerAddresses.data],
  );

  const shipDistanceKm = useMemo(
    () => matchDistanceKm(customerAddresses.data ?? [], feasibility?.contactAddress ?? shipAddressText),
    [customerAddresses.data, feasibility?.contactAddress, shipAddressText],
  );

  useEffect(() => {
    if (requestId == null) return;
    setTouched(false);
    const seed = detailQuery.data ?? fallbackItem;
    if (seed) {
      setForm({
        feasible: seed.feasible ?? true,
        expectedDate: seed.expectedDate ?? '',
        note: seed.rejectReason ?? seed.note ?? '',
      });
    } else {
      setForm({ feasible: true, expectedDate: '', note: '' });
    }
  }, [requestId, detailQuery.data, fallbackItem]);

  const rejectReasonOk = form.note.trim().length > 0;
  const expectedDateOk = !form.feasible || (!!form.expectedDate && form.expectedDate >= todayISO());
  const expectedDateError =
    form.feasible && touched
      ? !form.expectedDate
        ? 'Chọn ngày dự kiến'
        : form.expectedDate < todayISO()
          ? 'Không chọn ngày quá khứ'
          : undefined
      : undefined;

  const saveFeasibility = useAction<void, RequestListItem | FeasibilityResult>(
    () => {
      if (!form.feasible) {
        return requestsApi.reject(requestId!, { rejectReason: form.note.trim() });
      }
      return requestsApi.feasibility(requestId!, {
        feasible: true,
        expectedDate: form.expectedDate || null,
        note: form.note || null,
        customerAccepted: false,
      });
    },
    {
      success: (r) => ('request' in r ? 'Đã ghi khả năng đáp ứng' : `Đã từ chối ${r.code}`),
      onDone: onClose,
    },
  );

  function submit() {
    setTouched(true);
    if (!form.feasible && !rejectReasonOk) return;
    if (form.feasible && !expectedDateOk) return;
    saveFeasibility.mutate();
  }

  return (
    <Modal
      open={requestId !== null}
      title={feasibility ? `Khả năng đáp ứng · ${feasibility.code}` : 'Khả năng đáp ứng'}
      onClose={onClose}
      onSubmit={submit}
      footer={
        <>
          <Button onClick={onClose}>Hủy</Button>
          <Button
            type="submit"
            variant={form.feasible ? 'primary' : 'danger'}
            loading={saveFeasibility.isPending || detailQuery.isLoading}
          >
            {form.feasible ? 'Lưu kết quả' : 'Từ chối yêu cầu'}
          </Button>
        </>
      }
    >
      <div className="space-y-3.5">
        {detailQuery.isLoading && <p className="text-small text-ink-muted">Đang tải chi tiết yêu cầu…</p>}
        {feasibility && (
          <dl className="grid gap-2 rounded-md border border-line bg-canvas px-3 py-2.5 text-small sm:grid-cols-2">
            <div className="sm:col-span-2">
              <dt className="text-ink-muted">Sản phẩm</dt>
              <dd className="font-medium text-ink">{requestProductLabel(feasibility) ?? '—'}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">Số khay</dt>
              <dd className="font-mono font-semibold tabular-nums text-ink">
                {requestTrayQty(feasibility) != null ? `${num(requestTrayQty(feasibility)!)} khay` : '—'}
              </dd>
            </div>
            <div>
              <dt className="text-ink-muted">Khách hàng</dt>
              <dd className="font-medium text-ink">{feasibility.customerName ?? '—'}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">SĐT</dt>
              <dd className="font-mono tabular-nums text-ink">{feasibility.contactPhone ?? '—'}</dd>
            </div>
            <div>
              <dt className="text-ink-muted">Khoảng cách tới shop</dt>
              <dd className="font-medium text-ink">
                {!feasibility.customerId ? (
                  '—'
                ) : customerAddresses.isLoading ? (
                  'Đang tính…'
                ) : shipDistanceKm != null ? (
                  `~${num(shipDistanceKm)} km`
                ) : (
                  <span className="space-y-1">
                    <span className="block text-ink-muted">Chưa gắn khoảng cách trên sổ địa chỉ</span>
                    <Link
                      to={`/customers/${feasibility.customerId}`}
                      className="text-small font-medium text-primary underline-offset-2 hover:underline"
                      target="_blank"
                      rel="noreferrer"
                    >
                      Mở sổ địa chỉ → sửa và chọn trên bản đồ
                    </Link>
                  </span>
                )}
              </dd>
            </div>
            <div className="sm:col-span-2">
              <dt className="text-ink-muted">Địa chỉ nhận</dt>
              <dd className="whitespace-pre-wrap text-ink">
                {shipAddressText ?? (customerAddresses.isLoading ? 'Đang tải…' : '—')}
              </dd>
            </div>
          </dl>
        )}

        <div>
          <div className="mb-1.5 text-small font-medium text-ink-muted">
            Đánh giá đáp ứng <span className="text-red-fg">*</span>
          </div>
          <div className="grid grid-cols-2 gap-2" role="radiogroup" aria-label="Đánh giá đáp ứng">
            <button
              type="button"
              role="radio"
              aria-checked={form.feasible}
              onClick={() => setForm({ ...form, feasible: true })}
              className={`flex items-center gap-2 rounded-md border px-3 py-2 text-left text-body font-medium transition-colors ${
                form.feasible
                  ? 'border-green-fg bg-green-bg text-green-fg'
                  : 'border-line bg-card text-ink-muted hover:bg-rowalt'
              }`}
            >
              <CheckCircle2 size={16} className="shrink-0" aria-hidden />
              <span>Đáp ứng được</span>
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={!form.feasible}
              onClick={() => setForm({ ...form, feasible: false })}
              className={`flex items-center gap-2 rounded-md border px-3 py-2 text-left text-body font-medium transition-colors ${
                !form.feasible
                  ? 'border-red-fg bg-red-bg text-red-fg'
                  : 'border-line bg-card text-ink-muted hover:bg-rowalt'
              }`}
            >
              <XCircle size={16} className="shrink-0" aria-hidden />
              <span>Không đáp ứng</span>
            </button>
          </div>
        </div>

        {form.feasible ? (
          <>
            <Field label="Ngày dự kiến giao" required error={expectedDateError}>
              <DateInput
                min={todayISO()}
                value={form.expectedDate}
                onChange={(v) => setForm({ ...form, expectedDate: v })}
              />
            </Field>
            <Field label="Ghi chú">
              <Textarea value={form.note} onChange={(e) => setForm({ ...form, note: e.target.value })} />
            </Field>
            <p className="text-small text-ink-muted">
              Chọn sản phẩm, số lượng và giá khi lập báo giá gửi khách.
            </p>
          </>
        ) : (
          <>
            <Field
              label="Lý do từ chối"
              required
              error={touched && !rejectReasonOk ? 'Vui lòng nhập lý do từ chối' : undefined}
            >
              <Textarea
                value={form.note}
                onChange={(e) => setForm({ ...form, note: e.target.value })}
                placeholder="VD: Hết hàng lâu / Không sản xuất kịp…"
              />
            </Field>
            <p className="text-small text-ink-muted">
              Yêu cầu sẽ chuyển sang Từ chối. Khách thấy trạng thái và lý do trên portal.
            </p>
          </>
        )}
      </div>
    </Modal>
  );
}
