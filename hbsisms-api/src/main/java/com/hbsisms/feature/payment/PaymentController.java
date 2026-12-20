package com.hbsisms.feature.payment;

import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.payment.dto.PaymentInputRequest;
import com.hbsisms.feature.payment.dto.PaymentListItemResponse;
import com.hbsisms.feature.payment.dto.PaymentProofRequest;
import com.hbsisms.feature.payment.dto.PaymentReconcileRequest;
import com.hbsisms.feature.payment.dto.PaymentRefundRequest;
import com.hbsisms.feature.sales.OrderRefundService;
import com.hbsisms.feature.sales.dto.RefundContextResponse;
import com.hbsisms.security.AuthUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payments API: list + thu + đối soát (#39) + ghi nhận hoàn (#40).
 * Inter 3 dòng 8: thu = orders; hoàn + đối soát = approve.
 */
@RestController
@RequestMapping("/payments")
public class PaymentController {

    private final PaymentService paymentService;
    private final OrderRefundService orderRefundService;

    public PaymentController(PaymentService paymentService, OrderRefundService orderRefundService) {
        this.paymentService = paymentService;
        this.orderRefundService = orderRefundService;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('orders', 'approve')")
    public PageResponse<PaymentListItemResponse> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String method,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) Long orderId,
            @RequestParam(required = false) String reconcileFlag,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "" + PageRequests.DEFAULT_PAGE_SIZE) int pageSize) {
        return paymentService.search(
                q, method, direction, status, channel, orderId, reconcileFlag, sort, page, pageSize);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('orders')")
    public PaymentListItemResponse create(
            @Valid @RequestBody PaymentInputRequest request, @AuthenticationPrincipal AuthUser actor) {
        return paymentService.create(request, actor == null ? null : actor.id());
    }

    /** Dữ liệu popup hoàn tiền: số đã thu / đã hoàn, phiếu trả cần hoàn, lý do chặn. */
    @GetMapping("/refund-context")
    @PreAuthorize("hasAuthority('approve')")
    public RefundContextResponse refundContext(
            @RequestParam Long orderId, @RequestParam(required = false) Long returnId) {
        return orderRefundService.context(orderId, returnId);
    }

    @PostMapping("/refund")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('approve')")
    public PaymentListItemResponse refund(
            @Valid @RequestBody PaymentRefundRequest request, @AuthenticationPrincipal AuthUser actor) {
        return orderRefundService.refund(request, actor == null ? null : actor.id());
    }

    @PatchMapping("/{id}/refund-proof")
    @PreAuthorize("hasAuthority('approve')")
    public PaymentListItemResponse attachRefundProof(
            @PathVariable Long id,
            @Valid @RequestBody PaymentProofRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return paymentService.attachRefundProof(id, request.proofUrl(), actor == null ? null : actor.id());
    }

    @PatchMapping("/{id}/reconcile")
    @PreAuthorize("hasAuthority('approve')")
    public PaymentListItemResponse reconcile(
            @PathVariable Long id,
            @Valid @RequestBody PaymentReconcileRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return paymentService.markReconcile(id, request.flag(), actor == null ? null : actor.id());
    }
}
