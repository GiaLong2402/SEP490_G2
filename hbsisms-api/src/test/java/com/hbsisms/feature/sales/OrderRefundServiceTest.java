package com.hbsisms.feature.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentService;
import com.hbsisms.feature.payment.dto.PaymentListItemResponse;
import com.hbsisms.feature.payment.dto.PaymentRefundRequest;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class OrderRefundServiceTest {

    private static final String BILL = "https://cdn.example/bill.jpg";

    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private SalesReturnService salesReturnService;
    @Mock
    private PaymentService paymentService;

    private OrderRefundService service;

    @BeforeEach
    void setUp() {
        service = new OrderRefundService(salesOrderRepository, salesReturnService, paymentService);
    }

    @Test
    void refund_withReturnId_delegatesToSlip() {
        lockOrder();
        PaymentListItemResponse payment = Mockito.mock(PaymentListItemResponse.class);
        when(salesReturnService.refund(
                        50L, 100L, PaymentMethod.BANK_TRANSFER, new BigDecimal("140000"), BILL, null, 7L))
                .thenReturn(payment);

        PaymentListItemResponse result = service.refund(
                request(PaymentMethod.BANK_TRANSFER, "140000", null, 50L, BILL), 7L);

        assertThat(result).isSameAs(payment);
        verify(salesReturnService, never()).assertCanRefundWithoutReturn(any());
        verify(paymentService, never()).recordRefund(any(), any());
    }

    @Test
    void refund_withoutReturnId_checksOpenSlipsThenRecords() {
        lockOrder();
        PaymentRefundRequest req = request(PaymentMethod.BANK_TRANSFER, "300000", null, null, BILL);

        service.refund(req, 7L);

        verify(salesReturnService).assertCanRefundWithoutReturn(100L);
        verify(paymentService).recordRefund(req, 7L);
    }

    @Test
    void refund_withoutReturnId_openSlip_blocksFullRefund() {
        lockOrder();
        doThrow(ApiException.conflict("Đơn có phiếu trả TH-2026-0001 chưa hoàn — hoàn theo phiếu"))
                .when(salesReturnService)
                .assertCanRefundWithoutReturn(100L);

        assertThatThrownBy(() -> service.refund(
                        request(PaymentMethod.BANK_TRANSFER, "300000", null, null, BILL), 7L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(paymentService, never()).recordRefund(any(), any());
    }

    @Test
    void refund_bankTransferWithoutProof_returns400() {
        lockOrder();

        assertThatThrownBy(() -> service.refund(
                        request(PaymentMethod.BANK_TRANSFER, "100000", "ghi chú", null, null), 7L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("ảnh bill");
        verify(paymentService, never()).recordRefund(any(), any());
    }

    @Test
    void refund_cashWithoutNote_returns400() {
        lockOrder();

        assertThatThrownBy(() -> service.refund(request(PaymentMethod.CASH, "100000", "  ", null, null), 7L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("tiền mặt");
    }

    @Test
    void refund_cashWithNoteWithoutProof_isAllowed() {
        lockOrder();
        PaymentRefundRequest req = request(PaymentMethod.CASH, "100000", "Trả chị Lan tại quầy", null, null);

        service.refund(req, 7L);

        verify(paymentService).recordRefund(req, 7L);
    }

    @Test
    void refund_orderNotFound_returns404() {
        when(salesOrderRepository.findByIdForUpdate(100L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refund(
                        request(PaymentMethod.BANK_TRANSFER, "100000", null, null, BILL), 7L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private void lockOrder() {
        when(salesOrderRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(new SalesOrder()));
    }

    private static PaymentRefundRequest request(
            PaymentMethod method, String amount, String note, Long returnId, String proofUrl) {
        return new PaymentRefundRequest(100L, null, method, new BigDecimal(amount), null, note, returnId, proofUrl);
    }
}
