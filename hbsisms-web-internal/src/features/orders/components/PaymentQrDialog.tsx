import { useEffect, useMemo, useState } from 'react';
import { Copy, Download, ExternalLink, Sparkles } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { money } from '@/shared/lib/format';
import { Button, Modal, useToast } from '@/shared/ui';
import type { OrderDetail } from '../types';

export type PayosQrInfo = {
  payosOrderCode: number | null;
  amount: number;
  checkoutUrl: string | null;
  qrCode: string | null;
  expiresAt: string | null;
};

export function pendingPayosFromOrder(order: OrderDetail | null | undefined): PayosQrInfo | null {
  if (!order) return null;
  const pay = order.payments.find((p) => p.method === 'payos' && p.status === 'pending');
  if (!pay) {
    if (order.paymentMethod === 'payos' && (order.paymentStatus === 'waiting' || order.paymentStatus === 'unpaid')) {
      return {
        payosOrderCode: null,
        amount: order.total - order.paidAmount,
        checkoutUrl: null,
        qrCode: null,
        expiresAt: order.holdExpiresAt,
      };
    }
    return null;
  }
  return {
    payosOrderCode: pay.payosOrderCode,
    amount: pay.amount,
    checkoutUrl: pay.checkoutUrl,
    qrCode: pay.qrCode ?? null,
    expiresAt: order.holdExpiresAt,
  };
}

function formatRemain(ms: number) {
  if (ms <= 0) return '00:00';
  const totalSec = Math.ceil(ms / 1000);
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

type Props = {
  open: boolean;
  orderCode: string;
  payos: PayosQrInfo | null;
  onClose: () => void;
  onViewOrder?: () => void;
  /** Giả lập khách đã trả — chỉ hiện khi có handler (Sale / sandbox). */
  simulating?: boolean;
  onSimulatePaid?: () => void;
};

/** Modal QR PayOS — sale copy/gửi khách qua Zalo/Facebook. */
export function PaymentQrDialog({
  open,
  orderCode,
  payos,
  onClose,
  onViewOrder,
  simulating = false,
  onSimulatePaid,
}: Props) {
  const toast = useToast();
  const expiresAt = payos?.expiresAt ? Date.parse(payos.expiresAt) : NaN;
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!open || !Number.isFinite(expiresAt)) return;
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [open, expiresAt]);

  const remainMs = Number.isFinite(expiresAt) ? expiresAt - now : null;
  const expired = remainMs != null && remainMs <= 0;
  const canSimulate = !!onSimulatePaid && !expired && payos?.payosOrderCode != null;
  const qrValue = useMemo(() => {
    if (!payos) return null;
    if (payos.qrCode && payos.qrCode.trim()) return payos.qrCode.trim();
    if (payos.checkoutUrl && payos.checkoutUrl.trim()) return payos.checkoutUrl.trim();
    return null;
  }, [payos]);

  const copyText = async (text: string, ok: string) => {
    try {
      await navigator.clipboard.writeText(text);
      toast.success(ok);
    } catch {
      toast.error('Không copy được — hãy chọn và copy thủ công');
    }
  };

  const downloadQr = () => {
    const svg = document.getElementById('sales-payos-qr');
    if (!(svg instanceof SVGSVGElement)) {
      toast.error('Không tìm thấy mã QR');
      return;
    }
    const xml = new XMLSerializer().serializeToString(svg);
    const blob = new Blob([xml], { type: 'image/svg+xml;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `QR-${orderCode}.svg`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <Modal
      open={open}
      title="QR thanh toán PayOS"
      onClose={onClose}
      width="md"
      footer={
        <>
          {canSimulate ? (
            <Button
              variant="secondary"
              icon={<Sparkles size={14} />}
              loading={simulating}
              disabled={simulating}
              onClick={onSimulatePaid}
            >
              Giả lập thanh toán
            </Button>
          ) : null}
          {onViewOrder ? (
            <Button variant="ghost" onClick={onViewOrder} disabled={simulating}>
              Xem đơn
            </Button>
          ) : null}
          <Button variant="primary" onClick={onClose} disabled={simulating}>
            Đã gửi khách
          </Button>
        </>
      }
    >
      {!payos ? (
        <p className="text-ink-muted">Không có thông tin thanh toán PayOS.</p>
      ) : (
        <div className="space-y-4">
          <div className="rounded-lg border border-line bg-rowalt px-3 py-2 text-small">
            <div className="flex justify-between gap-2">
              <span className="text-ink-muted">Mã đơn</span>
              <span className="font-medium text-ink">{orderCode}</span>
            </div>
            <div className="mt-1 flex justify-between gap-2">
              <span className="text-ink-muted">Số tiền</span>
              <span className="num font-semibold text-ink">{money(payos.amount)}</span>
            </div>
            <div className="mt-1 flex justify-between gap-2">
              <span className="text-ink-muted">Hạn thanh toán</span>
              <span className={expired ? 'font-medium text-red-fg' : 'font-medium text-ink'}>
                {remainMs == null ? '—' : expired ? 'Đã hết hạn' : formatRemain(remainMs)}
              </span>
            </div>
          </div>

          {expired ? (
            <p className="rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-small text-amber-900">
              Đã hết hạn giữ hàng — không gửi QR này nữa. Tạo đơn mới nếu khách vẫn muốn mua.
            </p>
          ) : qrValue ? (
            <div className="flex flex-col items-center gap-3">
              <div className="rounded-lg border border-line bg-white p-3">
                <QRCodeSVG id="sales-payos-qr" value={qrValue} size={200} level="M" includeMargin />
              </div>
              <p className="text-center text-small text-ink-muted">
                Gửi ảnh QR hoặc link cho khách qua Zalo / Facebook để thanh toán.
              </p>
              <div className="flex flex-wrap justify-center gap-2">
                <Button type="button" variant="ghost" icon={<Download size={14} />} onClick={downloadQr}>
                  Tải QR
                </Button>
                {payos.checkoutUrl ? (
                  <>
                    <Button
                      type="button"
                      variant="ghost"
                      icon={<Copy size={14} />}
                      onClick={() => copyText(payos.checkoutUrl!, 'Đã copy link thanh toán')}
                    >
                      Copy link
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      icon={<ExternalLink size={14} />}
                      onClick={() => window.open(payos.checkoutUrl!, '_blank', 'noopener,noreferrer')}
                    >
                      Mở link
                    </Button>
                  </>
                ) : null}
              </div>
              {canSimulate ? (
                <p className="text-center text-small text-ink-muted">
                  Sandbox: bấm «Giả lập thanh toán» để coi như khách đã chuyển khoản thành công.
                </p>
              ) : null}
            </div>
          ) : (
            <p className="text-ink-muted">
              Đơn đang chờ PayOS nhưng chưa có QR/link. Bấm «Lấy lại QR» trên chi tiết đơn.
            </p>
          )}
        </div>
      )}
    </Modal>
  );
}
