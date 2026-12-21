import { Check, CheckCircle2, Printer } from 'lucide-react';
import { useLocation, useNavigate } from 'react-router-dom';
import { dateTime, receiptDateText } from '@/shared/lib/format';
import { moneyToWords } from '@/shared/lib/numberToWords';
import { Button, Modal } from '@/shared/ui';
import { posPaymentLabels, type Receipt } from '../types';
import './SalesReceipt.css';

const STORE_FALLBACK = {
  name: 'Hải sản Hòa Bình',
  address: 'Hải Phòng',
  phone: 'Đang cập nhật',
};

function storeInfo(receipt: Receipt) {
  return {
    name: (receipt.storeName || STORE_FALLBACK.name).toLocaleUpperCase('vi-VN'),
    address: receipt.storeAddress || STORE_FALLBACK.address,
    phone: receipt.storePhone || STORE_FALLBACK.phone,
  };
}

/** Giống formatPrice bên external: 165000 → "165.000đ" */
function formatPrice(amount: number | null | undefined) {
  if (amount == null || Number.isNaN(Number(amount))) return '—';
  return `${Number(amount).toLocaleString('vi-VN')}đ`;
}

function paymentLabel(method: string) {
  if (method === 'cash') return posPaymentLabels.cash;
  if (method === 'bank_transfer') return 'PayOS';
  if (method === 'credit_net') return 'Công nợ';
  return posPaymentLabels[method as keyof typeof posPaymentLabels] ?? method;
}

function channelHint(receipt: Receipt) {
  if (receipt.fulfillmentMethod === 'pickup' || (!receipt.fulfillmentMethod && !receipt.shipAddressText)) {
    return 'Chả hải sản đóng khay · Bán tại quầy';
  }
  return 'Chả hải sản đóng khay · Bán online';
}

function addressLine(receipt: Receipt) {
  if (receipt.shipAddressText) {
    const who = [receipt.shipRecipientName, receipt.shipPhone].filter(Boolean).join(' · ');
    return who ? `${receipt.shipAddressText} (${who})` : receipt.shipAddressText;
  }
  const label = receipt.fulfillmentLabel || 'Nhận tại cửa hàng';
  if (receipt.fulfillmentMethod === 'pickup' && receipt.storeAddress) {
    return `${label}: ${receipt.storeAddress}`;
  }
  return label;
}

export function ReceiptDialog({ receipt, onClose }: { receipt: Receipt | null; onClose: () => void }) {
  const location = useLocation();
  const navigate = useNavigate();
  const orderPath = receipt ? `/orders/${receipt.orderId}` : '';

  /** Đóng biên lai; nếu đang ở trang khác (vd. POS) thì chuyển sang chi tiết đơn. */
  const viewOrderDetail = () => {
    onClose();
    if (receipt && location.pathname !== orderPath) {
      navigate(orderPath);
    }
  };

  const customerLine = receipt
    ? [receipt.customerName, receipt.shipPhone].filter(Boolean).join(' · ')
    : '';
  const paidAt = receipt?.paidAt || receipt?.placedAt;
  const store = receipt ? storeInfo(receipt) : STORE_FALLBACK;
  const payLine = receipt
    ? `${paymentLabel(receipt.paymentMethod)} · ${dateTime(paidAt)} · Đã xác minh`
    : '';

  return (
    <Modal
      open={!!receipt}
      width="xl"
      title={
        <span className="flex items-center gap-2">
          <CheckCircle2 size={18} className="text-green-fg" aria-hidden />
          Biên lai bán hàng
        </span>
      }
      onClose={onClose}
      footer={
        <>
          <Button icon={<Printer size={14} />} onClick={() => window.print()}>
            In biên lai
          </Button>
          <Button variant="primary" autoFocus onClick={onClose}>
            Đóng
          </Button>
        </>
      }
    >
      {receipt && (
        <>
          <article className="print-receipt sales-receipt" aria-label="Biên lai bán hàng">
            <header className="sales-receipt__top">
              <div className="sales-receipt__store">
                <strong>{store.name}</strong>
                <span>
                  <b>Địa chỉ:</b> {store.address}
                </span>
                <span>
                  <b>ĐT:</b> {store.phone}
                </span>
              </div>
              <div className="sales-receipt__title">
                <h2>BIÊN LAI BÁN HÀNG</h2>
                <span>
                  Số: <b>#{receipt.code}</b>
                </span>
                <span>Mặt hàng: {channelHint(receipt)}</span>
              </div>
            </header>

            <dl className="sales-receipt__fields">
              <div>
                <dt>Tên khách hàng:</dt>
                <dd>{customerLine}</dd>
              </div>
              <div>
                <dt>Địa chỉ:</dt>
                <dd>{addressLine(receipt)}</dd>
              </div>
              <div>
                <dt>Thanh toán:</dt>
                <dd>{payLine}</dd>
              </div>
            </dl>

            <table className="sales-receipt__table">
              <thead>
                <tr>
                  <th>STT</th>
                  <th>TÊN HÀNG</th>
                  <th>SỐ LƯỢNG</th>
                  <th>ĐƠN GIÁ</th>
                  <th>THÀNH TIỀN</th>
                </tr>
              </thead>
              <tbody>
                {receipt.lines.map((line, i) => (
                  <tr key={`${line.variantId}-${i}`}>
                    <td className="is-center">{i + 1}</td>
                    <td className="is-bold">
                      {line.productName}
                      {line.packLabel ? ` · ${line.packLabel}` : ''}
                    </td>
                    <td className="is-center">{line.qtyLabel}</td>
                    <td className="is-right">{formatPrice(line.unitPrice)}</td>
                    <td className="is-right is-bold">{formatPrice(line.lineTotal)}</td>
                  </tr>
                ))}
                {receipt.discountTotal > 0 && (
                  <tr>
                    <td className="is-center">{receipt.lines.length + 1}</td>
                    <td className="is-bold">Giảm giá</td>
                    <td className="is-center">1</td>
                    <td className="is-right">−{formatPrice(receipt.discountTotal)}</td>
                    <td className="is-right is-bold">−{formatPrice(receipt.discountTotal)}</td>
                  </tr>
                )}
              </tbody>
              <tfoot>
                <tr>
                  <td colSpan={4} className="is-center is-bold">
                    CỘNG
                  </td>
                  <td className="is-right is-bold">{formatPrice(receipt.total)}</td>
                </tr>
              </tfoot>
            </table>

            <div className="sales-receipt__amount">
              <p>
                Thành tiền: <strong>{formatPrice(receipt.total)}</strong>
              </p>
              <em>Bằng chữ: {moneyToWords(receipt.total)}.</em>
              {receipt.tendered != null && (
                <p className="mt-1 text-small text-ink-muted">
                  Khách đưa: {formatPrice(receipt.tendered)}
                  {receipt.change != null ? ` · Tiền thối: ${formatPrice(receipt.change)}` : ''}
                </p>
              )}
            </div>

            <p className="sales-receipt__date">{receiptDateText(paidAt)}</p>
            <div className="sales-receipt__sign">
              <div>
                <strong>KHÁCH HÀNG</strong>
                <span>(Ký, ghi rõ họ tên)</span>
              </div>
              <div>
                <strong>NGƯỜI BÁN HÀNG</strong>
                <span>(Ký, ghi rõ họ tên)</span>
                <span className="sales-receipt__verified">
                  <Check size={14} aria-hidden /> Đã xác nhận trên hệ thống
                </span>
              </div>
            </div>

            <footer className="sales-receipt__foot">
              Đây là biên lai bán lẻ, không phải hóa đơn điện tử thuế. Bán theo khay cố định, không cân lại khi nhận
              hàng. Cảm ơn bạn đã mua hàng!
            </footer>
          </article>

          <p className="mt-3 text-center text-small">
            <button type="button" onClick={viewOrderDetail} className="text-primary hover:underline">
              Xem chi tiết đơn
            </button>
          </p>
        </>
      )}
    </Modal>
  );
}
