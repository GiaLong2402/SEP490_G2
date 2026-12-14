import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { dateTime } from '@/shared/lib/format';
import { Button, Chip, LinkButton } from '@/shared/ui';
import type { ReceiptListItem } from '../types';
import { compensationUrl, excessText, shortText } from '../variance';

/** Phiếu nhập trong danh sách Chờ duyệt: chờ Chủ quyết phần giao thiếu hay phần giao dư. */
export interface PendingVariance { kind: 'short' | 'excess'; receipt: ReceiptListItem }

/** Lúc bắt đầu chờ Chủ = lúc kho nhập phiếu. */
export const varianceSince = ({ receipt: r }: PendingVariance) => r.completedAt ?? r.receivedAt;

/** Các ô của một phiếu còn phần giao thiếu / giao dư trong danh sách Chờ duyệt. */
export const pendingVarianceCells = (
  unitLabel: (unit: string) => string,
  open: (dialog: 'accept' | 'take' | 'reject', receipt: ReceiptListItem) => void,
): Record<string, (v: PendingVariance) => ReactNode> => ({
  type: ({ kind }) => <Chip tone="neutral">{kind === 'short' ? 'Phần giao thiếu' : 'Phần giao dư'}</Chip>,
  title: ({ kind, receipt: r }) => (
    <div className="min-w-[240px] max-w-[420px]">
      <Link to={`/receipts/${r.id}`} className="font-medium text-primary hover:underline">{r.code} · {r.supplierName}</Link>
      <div className="mt-0.5 text-small text-ink-muted">{kind === 'short' ? `Thiếu ${shortText(r, unitLabel)}` : `Dư ${excessText(r, unitLabel)}, chưa vào kho`}</div>
    </div>
  ),
  by: ({ receipt }) => receipt.completerName ?? '—',
  at: (v) => <span className="whitespace-nowrap">{dateTime(varianceSince(v))}</span>,
  actions: ({ kind, receipt: r }) => (
    <div className="flex justify-end gap-1.5">
      {kind === 'short' ? (
        <>
          <Button onClick={() => open('accept', r)}>Chấp nhận thiếu</Button>
          <LinkButton to={compensationUrl(r)} variant="primary">Lập phiếu bù</LinkButton>
        </>
      ) : (
        <>
          <Button onClick={() => open('reject', r)}>Không lấy</Button>
          <Button variant="primary" onClick={() => open('take', r)}>Nhập thêm</Button>
        </>
      )}
    </div>
  ),
});
