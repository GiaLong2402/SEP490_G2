import { useEffect, useMemo, useRef, useState } from 'react';
import { toBlob } from 'html-to-image';
import { ClipboardCopy, Clock, HelpCircle, MapPin, Package, QrCode, Sparkles, Store, Truck } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { fulfillmentLabels, type FulfillmentMethod } from '@/shared/domain/enums';
import { money } from '@/shared/lib/format';
import { Button, Modal, useToast } from '@/shared/ui';
import type { OrderDetail } from '../types';

/** Số dòng SP hiện trong ảnh gửi khách — còn lại gom thành “+N sản phẩm khác”. */
const MAX_VISIBLE_LINES = 3;

export type PayosQrInfo = {
  payosOrderCode: number | null;
  amount: number;
  checkoutUrl: string | null;
  qrCode: string | null;
  expiresAt: string | null;
};

/** Thông tin đơn gắn kèm QR (để sale chụp/sao chép gửi khách). */
export type PaymentQrOrderInfo = {
  code: string;
  fulfillmentMethod: FulfillmentMethod;
  address: {
    line1: string;
    ward: string | null;
    district: string | null;
    province: string | null;
  } | null;
  lines: Array<{
    id: number;
    productName: string;
    packLabel: string;
    qtyKhay: number;
  }>;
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

export function orderInfoFromDetail(order: OrderDetail | null | undefined): PaymentQrOrderInfo | null {
  if (!order) return null;
  return {
    code: order.code,
    fulfillmentMethod: order.fulfillmentMethod,
    address: order.address
      ? {
          line1: order.address.line1,
          ward: order.address.ward,
          district: order.address.district,
          province: order.address.province,
        }
      : null,
    lines: order.lines.map((l) => ({
      id: l.id,
      productName: l.productName,
      packLabel: l.packLabel,
      qtyKhay: l.qtyKhay,
    })),
  };
}

function formatRemain(ms: number) {
  if (ms <= 0) return '00:00';
  const totalSec = Math.ceil(ms / 1000);
  const m = Math.floor(totalSec / 60);
  const s = totalSec % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function formatAddressText(
  address: PaymentQrOrderInfo['address'],
  fulfillmentMethod: FulfillmentMethod,
) {
  if (fulfillmentMethod === 'pickup') return 'Nhận tại cửa hàng';
  if (!address) return '—';
  const parts = [address.line1, address.ward, address.province || address.district].filter(Boolean);
  return parts.join(', ') || '—';
}

/** PayOS trả chuỗi VietQR/EMV hoặc URL ảnh QR. */
function PaymentQr({ value }: { value: string }) {
  if (/^(https?:|data:image)/i.test(value)) {
    return (
      <img
        src={value}
        alt="Mã QR thanh toán PayOS"
        className="h-[180px] w-[180px] object-contain"
      />
    );
  }
  return <QRCodeSVG id="sales-payos-qr" value={value} size={180} level="M" includeMargin />;
}

type Props = {
  open: boolean;
  orderCode: string;
  payos: PayosQrInfo | null;
  /** Tóm tắt đơn hiện cạnh QR — ảnh copy sẽ gồm block này. */
  orderInfo?: PaymentQrOrderInfo | null;
  onClose: () => void;
  onViewOrder?: () => void;
  /** Giả lập khách đã trả — chỉ hiện khi có handler (Sale / sandbox). */
  simulating?: boolean;
  onSimulatePaid?: () => void;
};

/** Modal QR PayOS — sale sao chép ảnh gửi khách qua Zalo/Facebook. */
export function PaymentQrDialog({
  open,
  orderCode,
  payos,
  orderInfo = null,
  onClose,
  onViewOrder,
  simulating = false,
  onSimulatePaid,
}: Props) {
  const toast = useToast();
  const cardRef = useRef<HTMLDivElement>(null);
  const [copying, setCopying] = useState(false);
  const [tipOpen, setTipOpen] = useState(false);
  const expiresAt = payos?.expiresAt ? Date.parse(payos.expiresAt) : NaN;
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!open || !Number.isFinite(expiresAt)) return;
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [open, expiresAt]);

  useEffect(() => {
    if (!open) setTipOpen(false);
  }, [open]);

  const remainMs = Number.isFinite(expiresAt) ? expiresAt - now : null;
  const expired = remainMs != null && remainMs <= 0;
  const closingSoon = remainMs != null && !expired && remainMs <= 60_000;
  const canSimulate = !!onSimulatePaid && !expired && payos?.payosOrderCode != null;
  const qrValue = useMemo(() => {
    if (!payos) return null;
    if (payos.qrCode && payos.qrCode.trim()) return payos.qrCode.trim();
    if (payos.checkoutUrl && payos.checkoutUrl.trim()) return payos.checkoutUrl.trim();
    return null;
  }, [payos]);

  const displayCode = orderInfo?.code || orderCode;
  const isDelivery = orderInfo != null && orderInfo.fulfillmentMethod !== 'pickup';
  const visibleLines = orderInfo?.lines.slice(0, MAX_VISIBLE_LINES) ?? [];
  const hiddenLineCount = Math.max(0, (orderInfo?.lines.length ?? 0) - MAX_VISIBLE_LINES);
  const addressText = orderInfo
    ? formatAddressText(orderInfo.address, orderInfo.fulfillmentMethod)
    : null;
  const receiveLabel = orderInfo
    ? fulfillmentLabels[orderInfo.fulfillmentMethod] ?? orderInfo.fulfillmentMethod
    : null;

  const copyCardImage = async () => {
    const el = cardRef.current;
    if (!el) {
      toast.error('Không tìm thấy khung thanh toán');
      return;
    }
    setCopying(true);
    try {
      const blob = await toBlob(el, {
        pixelRatio: 2,
        backgroundColor: '#ffffff',
        cacheBust: true,
        filter: (node) => !(node instanceof HTMLElement && node.dataset.captureIgnore === 'true'),
      });
      if (!blob) throw new Error('empty');
      await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })]);
      toast.success('Đã sao chép ảnh thanh toán — dán gửi khách qua Zalo / Facebook');
    } catch {
      toast.error('Không sao chép được ảnh — hãy thử lại hoặc dùng trình duyệt khác');
    } finally {
      setCopying(false);
    }
  };

  return (
    <Modal
      open={open}
      title="Quét mã để thanh toán"
      onClose={onClose}
      width="xl"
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
        <div className="space-y-3">
          {expired ? (
            <p className="rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-small text-amber-900">
              Đã hết hạn giữ hàng — không gửi QR này nữa. Tạo đơn mới nếu khách vẫn muốn mua.
            </p>
          ) : null}

          {qrValue && !expired ? (
            <>
              {/* Khối chụp ảnh gửi khách — QR + tóm tắt đơn */}
              <div
                ref={cardRef}
                className="overflow-hidden rounded-lg border border-line bg-card"
              >
                <div className="grid min-w-[680px] grid-cols-[1.15fr_0.85fr]">
                  {/* ===== Trái: quét mã ===== */}
                  <div className="flex flex-col border-r border-line">
                    <div className="flex items-center gap-3 border-b border-line px-4 py-3">
                      <span className="grid h-10 w-10 shrink-0 place-items-center rounded-lg bg-primary-soft text-primary">
                        <QrCode size={22} aria-hidden />
                      </span>
                      <div className="min-w-0 flex-1">
                        <p className="text-[15px] font-bold leading-tight text-primary">Quét mã để thanh toán</p>
                        <p className="mt-0.5 text-small text-ink-muted">
                          Dùng ứng dụng ngân hàng hoặc ví điện tử hỗ trợ QR
                        </p>
                      </div>
                      <span className="shrink-0 border-l border-line pl-3 text-[13px] font-extrabold tracking-wide text-[#00a85e]">
                        PayOS
                      </span>
                    </div>

                    <div className="flex flex-1 flex-col items-center gap-3 px-4 py-4">
                      <div className="text-center">
                        <p className="text-[11px] font-bold uppercase tracking-wider text-ink-muted">
                          Số tiền thanh toán
                        </p>
                        <p className="num mt-0.5 text-[28px] font-extrabold leading-tight text-primary">
                          {money(payos.amount)}
                        </p>
                      </div>

                      <div className="relative p-1">
                        <span
                          aria-hidden
                          className="pointer-events-none absolute -inset-1.5 rounded-[14px]"
                          style={{
                            background: [
                              'linear-gradient(var(--primary), var(--primary)) top left / 22px 2.5px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) top left / 2.5px 22px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) top right / 22px 2.5px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) top right / 2.5px 22px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) bottom left / 22px 2.5px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) bottom left / 2.5px 22px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) bottom right / 22px 2.5px no-repeat',
                              'linear-gradient(var(--primary), var(--primary)) bottom right / 2.5px 22px no-repeat',
                            ].join(','),
                          }}
                        />
                        <div className="rounded-xl bg-white p-3 shadow-[0_6px_18px_rgba(8,72,95,0.08)]">
                          <PaymentQr value={qrValue} />
                        </div>
                      </div>

                      <div className="relative flex w-full items-start justify-center gap-1.5 rounded-md bg-rowalt px-3 py-2.5 text-center text-small text-ink">
                        <p className="font-semibold text-ink">
                          Vui lòng quét mã QR và giữ nguyên số tiền, nội dung chuyển khoản.
                        </p>
                        <span className="relative shrink-0" data-capture-ignore="true">
                          <button
                            type="button"
                            aria-label="Vì sao cần giữ nguyên?"
                            aria-expanded={tipOpen}
                            className="mt-0.5 text-primary hover:text-primary-hover"
                            onClick={() => setTipOpen((v) => !v)}
                            onBlur={() => setTipOpen(false)}
                          >
                            <HelpCircle size={15} />
                          </button>
                          {tipOpen ? (
                            <span
                              role="tooltip"
                              className="absolute bottom-[calc(100%+8px)] right-0 z-10 w-[240px] rounded-md bg-sidebar px-2.5 py-2 text-left text-[12px] font-normal leading-snug text-white shadow-pop"
                            >
                              Nếu tự nhập số tài khoản để chuyển, hệ thống sẽ không nhận được thanh toán.
                              Nếu lỡ chuyển sai số tiền, cửa hàng sẽ liên hệ để xử lý.
                            </span>
                          ) : null}
                        </span>
                      </div>
                    </div>
                  </div>

                  {/* ===== Phải: thời gian + thông tin đơn ===== */}
                  <div className="flex flex-col gap-3 bg-rowalt/40 p-3">
                    <div
                      className={`rounded-lg border px-3 py-3 ${
                        closingSoon
                          ? 'border-amber-200 bg-amber-50 text-amber-900'
                          : 'border-primary/20 bg-primary-soft text-ink'
                      }`}
                    >
                      <div className="flex items-start gap-2.5">
                        <Clock
                          size={20}
                          className={`mt-0.5 shrink-0 ${closingSoon ? 'text-amber-fg' : 'text-primary'}`}
                          aria-hidden
                        />
                        <div className="min-w-0 flex-1">
                          <p className="text-[11px] font-medium text-ink-muted">
                            {closingSoon ? 'Sắp hết hạn thanh toán' : 'Thời gian thanh toán còn lại'}
                          </p>
                          <p
                            className={`num text-[22px] font-bold leading-tight ${
                              closingSoon ? 'text-amber-fg' : 'text-primary'
                            }`}
                          >
                            {remainMs == null ? '—' : formatRemain(remainMs)}
                          </p>
                        </div>
                      </div>
                      <p className="mt-2 text-small text-ink-muted">
                        Hòa Bình đang giữ hàng cho bạn.
                      </p>
                    </div>

                    <div className="flex flex-1 flex-col rounded-lg border border-line bg-card px-3 py-3">
                      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-line pb-2.5">
                        <h3 className="text-[13px] font-bold text-ink">Thông tin đơn hàng</h3>
                        <span className="rounded-full bg-primary-soft px-2.5 py-0.5 text-[12px] font-semibold text-primary">
                          #{displayCode}
                        </span>
                      </div>

                      {orderInfo ? (
                        <dl className="mt-2.5 space-y-2.5 text-small">
                          <div className="flex gap-2">
                            <dt className="flex w-[88px] shrink-0 items-start gap-1.5 text-ink-muted">
                              {isDelivery ? <Truck size={14} className="mt-0.5" aria-hidden /> : <Store size={14} className="mt-0.5" aria-hidden />}
                              Nhận hàng
                            </dt>
                            <dd className="min-w-0 flex-1 font-medium text-ink">{receiveLabel}</dd>
                          </div>
                          <div className="flex gap-2">
                            <dt className="flex w-[88px] shrink-0 items-start gap-1.5 text-ink-muted">
                              <MapPin size={14} className="mt-0.5" aria-hidden />
                              Địa chỉ
                            </dt>
                            <dd className="min-w-0 flex-1 leading-snug text-ink">{addressText}</dd>
                          </div>
                          <div className="flex gap-2">
                            <dt className="flex w-[88px] shrink-0 items-start gap-1.5 text-ink-muted">
                              <Package size={14} className="mt-0.5" aria-hidden />
                              Sản phẩm
                            </dt>
                            <dd className="min-w-0 flex-1">
                              <ul className="space-y-1.5">
                                {visibleLines.map((line) => (
                                  <li key={line.id} className="flex items-start justify-between gap-2">
                                    <span className="min-w-0 leading-snug text-ink">
                                      {line.productName}
                                      {line.packLabel ? ` · ${line.packLabel}` : ''}
                                    </span>
                                    <span className="num shrink-0 text-ink-muted">{line.qtyKhay} khay</span>
                                  </li>
                                ))}
                                {hiddenLineCount > 0 ? (
                                  <li className="text-ink-muted">+{hiddenLineCount} sản phẩm khác</li>
                                ) : null}
                              </ul>
                            </dd>
                          </div>
                        </dl>
                      ) : (
                        <p className="mt-2.5 text-small text-ink-muted">Mã đơn {displayCode}</p>
                      )}

                      <div className="mt-auto flex items-center justify-between gap-2 border-t border-line pt-2.5">
                        <span className="text-small font-medium text-ink-muted">Tổng thanh toán</span>
                        <span className="num text-[18px] font-extrabold text-primary">{money(payos.amount)}</span>
                      </div>
                    </div>
                  </div>
                </div>
              </div>

              <div className="flex flex-col items-center gap-2">
                <Button
                  type="button"
                  variant="secondary"
                  icon={<ClipboardCopy size={14} />}
                  loading={copying}
                  disabled={copying || simulating}
                  onClick={copyCardImage}
                  className="w-full sm:w-auto"
                >
                  Sao chép ảnh
                </Button>
                <p className="text-center text-small text-ink-muted">
                  Sao chép ảnh khung thanh toán rồi dán gửi khách qua Zalo / Facebook.
                </p>
                {canSimulate ? (
                  <p className="text-center text-small text-ink-faint">
                    Sandbox: bấm «Giả lập thanh toán» để coi như khách đã chuyển khoản thành công.
                  </p>
                ) : null}
              </div>
            </>
          ) : !expired ? (
            <p className="text-ink-muted">
              Đơn đang chờ PayOS nhưng chưa có QR. Bấm «Lấy lại QR» trên chi tiết đơn.
            </p>
          ) : (
            <div className="rounded-lg border border-line bg-rowalt px-3 py-2 text-small">
              <div className="flex justify-between gap-2">
                <span className="text-ink-muted">Mã đơn</span>
                <span className="font-medium text-ink">{displayCode}</span>
              </div>
              <div className="mt-1 flex justify-between gap-2">
                <span className="text-ink-muted">Số tiền</span>
                <span className="num font-semibold text-ink">{money(payos.amount)}</span>
              </div>
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
