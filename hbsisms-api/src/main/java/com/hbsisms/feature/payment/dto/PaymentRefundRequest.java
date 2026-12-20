package com.hbsisms.feature.payment.dto;

import com.hbsisms.feature.payment.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * Body of POST /payments/refund (Excel #40).
 *
 * <p>{@code returnId}: hoàn theo phiếu trả — mức hoàn do phiếu quyết định. {@code proofUrl}: ảnh bill
 * (bắt buộc khi chuyển khoản). {@code reference}: không còn nhập tay trên FE; backend tự điền.
 */
public record PaymentRefundRequest(
        @NotNull(message = "orderId là bắt buộc") Long orderId,
        Long sourcePaymentId,

        @NotNull(message = "method là bắt buộc") PaymentMethod method,

        @NotNull(message = "Số tiền là bắt buộc")
                @DecimalMin(value = "0.01", message = "Số tiền phải lớn hơn 0")
                BigDecimal amount,

        String reference,
        String note,
        Long returnId,

        @Size(max = 1000, message = "URL minh chứng quá dài") String proofUrl) {

    public PaymentRefundRequest(
            Long orderId,
            Long sourcePaymentId,
            PaymentMethod method,
            BigDecimal amount,
            String reference,
            String note) {
        this(orderId, sourcePaymentId, method, amount, reference, note, null, null);
    }
}
