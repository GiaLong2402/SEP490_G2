package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentService;
import com.hbsisms.feature.payment.dto.PaymentListItemResponse;
import com.hbsisms.feature.payment.dto.PaymentRefundRequest;
import com.hbsisms.feature.sales.dto.RefundContextResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Điểm vào duy nhất để hoàn tiền cho khách (POST /payments/refund) — Hoàn hàng, Thanh toán, Chi tiết đơn
 * cùng dùng.
 *
 * <ul>
 *   <li>Có {@code returnId}: mức hoàn theo phiếu trả ({@link SalesReturnService#refund}).
 *   <li>Không có: chặn nếu đơn còn phiếu trả chưa hoàn / giao thất bại chưa nhận về, rồi hoàn tự do.
 * </ul>
 */
@Service
public class OrderRefundService {

    private final SalesOrderRepository salesOrderRepository;
    private final SalesReturnService salesReturnService;
    private final PaymentService paymentService;

    public OrderRefundService(
            SalesOrderRepository salesOrderRepository,
            SalesReturnService salesReturnService,
            PaymentService paymentService) {
        this.salesOrderRepository = salesOrderRepository;
        this.salesReturnService = salesReturnService;
        this.paymentService = paymentService;
    }

    @Transactional(readOnly = true)
    public RefundContextResponse context(Long orderId, Long returnId) {
        if (orderId == null) {
            throw ApiException.badRequest("orderId là bắt buộc");
        }
        return salesReturnService.refundContext(orderId, returnId);
    }

    @Transactional
    public PaymentListItemResponse refund(PaymentRefundRequest request, Long actorId) {
        // Khóa đơn: hai người cùng bấm hoàn không vượt số đã thu.
        salesOrderRepository
                .findByIdForUpdate(request.orderId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));

        if (request.method() != PaymentMethod.CASH && request.method() != PaymentMethod.BANK_TRANSFER) {
            throw ApiException.badRequest("Phương thức hoàn chỉ hỗ trợ tiền mặt hoặc chuyển khoản");
        }
        if (request.method() == PaymentMethod.BANK_TRANSFER && Strings.trimToNull(request.proofUrl()) == null) {
            throw ApiException.badRequest("Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền");
        }
        if (request.method() == PaymentMethod.CASH && Strings.trimToNull(request.note()) == null) {
            throw ApiException.badRequest("Hoàn tiền mặt: ghi rõ đã trả cho ai, ở đâu để làm bằng chứng");
        }

        if (request.returnId() != null) {
            return salesReturnService.refund(
                    request.returnId(),
                    request.orderId(),
                    request.method(),
                    request.amount(),
                    request.proofUrl(),
                    request.note(),
                    actorId);
        }
        salesReturnService.assertCanRefundWithoutReturn(request.orderId());
        return paymentService.recordRefund(request, actorId);
    }
}
