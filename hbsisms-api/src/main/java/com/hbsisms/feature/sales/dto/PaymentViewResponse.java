package com.hbsisms.feature.sales.dto;

import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentPurpose;
import com.hbsisms.feature.payment.PayTxnStatus;
import java.math.BigDecimal;
import java.time.Instant;

/** Matches FE {@code Payment} nested on order detail. */
public record PaymentViewResponse(
        Long id,
        String code,
        Long orderId,
        Long customerId,
        PaymentMethod method,
        PayDirection direction,
        PaymentPurpose purpose,
        BigDecimal amount,
        PayTxnStatus status,
        String reference,
        String gateway,
        Long payosOrderCode,
        String checkoutUrl,
        String qrCode,
        Instant paidAt,
        Long receivedBy,
        String note,
        String proofUrl,
        Long salesReturnId,
        String salesReturnCode) {

    public static PaymentViewResponse from(Payment payment) {
        var salesReturn = payment.getSalesReturn();
        return new PaymentViewResponse(
                payment.getId(),
                payment.getCode(),
                payment.getOrder() == null ? null : payment.getOrder().getId(),
                payment.getCustomer() == null ? null : payment.getCustomer().getId(),
                payment.getMethod(),
                payment.getDirection(),
                payment.getPurpose() == null ? PaymentPurpose.ORDER : payment.getPurpose(),
                payment.getAmount(),
                payment.getStatus(),
                payment.getReference(),
                payment.getGateway(),
                payment.getPayosOrderCode(),
                payment.getCheckoutUrl(),
                qrFrom(payment),
                payment.getPaidAt(),
                payment.getReceivedBy() == null ? null : payment.getReceivedBy().getId(),
                payment.getNote(),
                payment.getProofUrl(),
                salesReturn == null ? null : salesReturn.getId(),
                salesReturn == null ? null : salesReturn.getCode());
    }

    private static String qrFrom(Payment payment) {
        if (payment.getRawPayload() == null || payment.getRawPayload().get("qrCode") == null) {
            return null;
        }
        String qr = String.valueOf(payment.getRawPayload().get("qrCode"));
        return qr.isBlank() ? null : qr;
    }
}
