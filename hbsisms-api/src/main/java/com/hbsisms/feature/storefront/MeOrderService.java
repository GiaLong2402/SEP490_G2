package com.hbsisms.feature.storefront;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.dto.AddressResponse;
import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentPurpose;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosCancelIds;
import com.hbsisms.feature.payment.payos.PayosClient;
import com.hbsisms.feature.payment.payos.PayosLinkService;
import com.hbsisms.feature.payment.payos.dto.PayosLinkResponse;
import com.hbsisms.feature.production.LinkedProductionCanceller;
import com.hbsisms.feature.production.MaterialIssueStatus;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.FulfillmentMethod;
import com.hbsisms.feature.sales.OrderAllocationService;
import com.hbsisms.feature.sales.OrderEvent;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesOrderLine;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.ShippingFeeService;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse.MeCustomer;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse.MeDelivery;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse.MeEvent;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse.MeLine;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.storefront.dto.MeOrderDetailResponse.MePayment;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inter 2 #29 list/detail + #30 cancel — B2C {@code /me/orders}.
 * Hủy khi chờ thanh toán; đã cọc thì hủy theo duyệt SX (chưa duyệt → hoàn cọc, đã duyệt → mất cọc).
 */
@Service
public class MeOrderService {

    private static final Sort LIST_SORT = Sort.by(Sort.Direction.DESC, "placedAt", "id");
    private static final BigDecimal ZERO = BigDecimal.ZERO;
    static final String DEPOSIT_CANCEL_NONE = "NONE";
    static final String DEPOSIT_CANCEL_FORFEIT = "FORFEIT";
    static final String DEPOSIT_CANCEL_REFUND = "REFUND";

    private final SalesOrderRepository salesOrderRepository;
    private final DeliveryRepository deliveryRepository;
    private final PaymentRepository paymentRepository;
    private final OrderEventRepository orderEventRepository;
    private final OrderAllocationService orderAllocationService;
    private final ShippingFeeService shippingFeeService;
    private final PayosClient payosClient;
    private final PayosLinkService payosLinkService;
    private final ProductionOrderRepository productionOrderRepository;
    private RealtimeEventService realtimeEvents;
    private LinkedProductionCanceller linkedProductionCanceller;

    @Autowired
    void setLinkedProductionCanceller(LinkedProductionCanceller linkedProductionCanceller) {
        this.linkedProductionCanceller = linkedProductionCanceller;
    }

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    public MeOrderService(
            SalesOrderRepository salesOrderRepository,
            DeliveryRepository deliveryRepository,
            PaymentRepository paymentRepository,
            OrderEventRepository orderEventRepository,
            OrderAllocationService orderAllocationService,
            ShippingFeeService shippingFeeService,
            PayosClient payosClient,
            PayosLinkService payosLinkService,
            ProductionOrderRepository productionOrderRepository) {
        this.salesOrderRepository = salesOrderRepository;
        this.deliveryRepository = deliveryRepository;
        this.paymentRepository = paymentRepository;
        this.orderEventRepository = orderEventRepository;
        this.shippingFeeService = shippingFeeService;
        this.orderAllocationService = orderAllocationService;
        this.payosClient = payosClient;
        this.payosLinkService = payosLinkService;
        this.productionOrderRepository = productionOrderRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<MeOrderDetailResponse> listMine(Customer customer, int page, int pageSize) {
        var result = salesOrderRepository.findByCustomer_IdOrderByPlacedAtDescIdDesc(
                customer.getId(), PageRequests.of(page, pageSize, LIST_SORT));
        return PageResponse.from(result.map(o -> toMeDetail(requireDetailed(o.getId()))));
    }

    @Transactional(readOnly = true)
    public MeOrderDetailResponse getMine(Customer customer, String code) {
        return toMeDetail(requireOwned(customer, code));
    }

    /**
     * Tạo / lấy lại link PayOS đúng số tiền cọc cho đơn đặt trước của khách.
     */
    @Transactional
    public PayosLinkResponse createDepositPayosLink(Customer customer, String code) {
        SalesOrder order = requireOwned(customer, code);
        if (!order.isPreorder()) {
            throw ApiException.badRequest("Đơn này không phải đơn đặt trước có cọc");
        }
        if (order.getPaymentStatus() != PaymentStatus.UNPAID
                && order.getPaymentStatus() != PaymentStatus.WAITING) {
            throw ApiException.conflict("Đơn đã nhận cọc hoặc đã thanh toán");
        }
        // Tái dùng link PENDING còn hạn nếu đã tạo trước đó.
        Payment existing = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId()).stream()
                .filter(p -> p.getMethod() == PaymentMethod.PAYOS
                        && p.getStatus() == PayTxnStatus.PENDING
                        && p.getPurpose() == PaymentPurpose.DEPOSIT
                        && p.getCheckoutUrl() != null
                        && !p.getCheckoutUrl().isBlank())
                .reduce((first, second) -> second)
                .orElse(null);
        if (existing != null && existing.getPayosOrderCode() != null) {
            return payosLinkService.getActiveLink(existing.getPayosOrderCode(), customer.getAccountUser() == null
                    ? null
                    : customer.getAccountUser().getId());
        }
        Payment payment = payosLinkService.createDepositLink(order);
        if (order.getPaymentStatus() != PaymentStatus.WAITING) {
            order.setPaymentStatus(PaymentStatus.WAITING);
            salesOrderRepository.save(order);
        }
        String qr = null;
        if (payment.getRawPayload() != null && payment.getRawPayload().get("qrCode") != null) {
            String raw = String.valueOf(payment.getRawPayload().get("qrCode"));
            if (!raw.isBlank()) {
                qr = raw;
            }
        }
        return new PayosLinkResponse(
                payment.getPayosOrderCode(),
                payment.getAmount(),
                payment.getCheckoutUrl(),
                qr,
                order.getDepositDueAt(),
                null);
    }

    /**
     * Tạo / lấy lại link PayOS thanh toán đủ (đơn thường từ báo giá / checkout — không đặt trước).
     */
    @Transactional
    public PayosLinkResponse createOrderPayosLink(Customer customer, String code) {
        SalesOrder order = requireOwned(customer, code);
        if (order.isPreorder()) {
            throw ApiException.badRequest("Đơn đặt trước: dùng link cọc hoặc tất toán");
        }
        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            throw ApiException.conflict("Đơn đã thanh toán đủ");
        }
        if (order.getPaymentStatus() != PaymentStatus.UNPAID
                && order.getPaymentStatus() != PaymentStatus.WAITING) {
            throw ApiException.conflict("Đơn không còn ở trạng thái chờ thanh toán");
        }
        if (order.getState() != OrderState.PENDING && order.getState() != OrderState.CONFIRMED) {
            throw ApiException.conflict("Đơn không thể thanh toán ở trạng thái hiện tại");
        }

        Payment existing = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId()).stream()
                .filter(p -> p.getMethod() == PaymentMethod.PAYOS
                        && p.getStatus() == PayTxnStatus.PENDING
                        && (p.getPurpose() == PaymentPurpose.ORDER || p.getPurpose() == null)
                        && p.getCheckoutUrl() != null
                        && !p.getCheckoutUrl().isBlank())
                .reduce((first, second) -> second)
                .orElse(null);
        if (existing != null && payosLinkService.isCheckoutLinkActive(existing)) {
            return payosLinkService.toActiveLinkResponse(existing);
        }

        Instant holdExpires = order.getHoldExpiresAt();
        if (holdExpires == null || !Instant.now().isBefore(holdExpires)) {
            throw ApiException.conflict("Hết hạn giữ hàng — không tạo được link thanh toán");
        }
        if (order.getPaymentMethod() != PaymentMethod.PAYOS) {
            order.setPaymentMethod(PaymentMethod.PAYOS);
            salesOrderRepository.save(order);
        }
        Payment payment = payosLinkService.createForCheckout(order, customer, holdExpires);
        String qr = null;
        if (payment.getRawPayload() != null && payment.getRawPayload().get("qrCode") != null) {
            String raw = String.valueOf(payment.getRawPayload().get("qrCode"));
            if (!raw.isBlank()) {
                qr = raw;
            }
        }
        return new PayosLinkResponse(
                payment.getPayosOrderCode(),
                payment.getAmount(),
                payment.getCheckoutUrl(),
                qr,
                holdExpires,
                null);
    }

    /**
     * Tạo / lấy lại link PayOS tất toán phần còn lại (đơn đặt trước đã đủ hàng).
     */
    @Transactional
    public PayosLinkResponse createBalancePayosLink(Customer customer, String code) {
        SalesOrder order = requireOwned(customer, code);
        if (!order.isPreorder()) {
            throw ApiException.badRequest("Đơn này không phải đơn đặt trước");
        }
        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            throw ApiException.conflict("Đơn đã thanh toán đủ");
        }
        if (order.getState() != OrderState.AWAITING_SETTLEMENT) {
            throw ApiException.conflict("Đơn chưa đến bước tất toán (chưa đủ hàng)");
        }

        BigDecimal netPaid = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId()).stream()
                .filter(p -> p.getStatus() == PayTxnStatus.SUCCESS)
                .map(p -> p.getDirection() == PayDirection.IN ? p.getAmount() : p.getAmount().negate())
                .reduce(ZERO, BigDecimal::add);
        BigDecimal outstanding = order.getTotal().subtract(netPaid);
        if (outstanding.compareTo(ZERO) <= 0) {
            throw ApiException.conflict("Không còn số tiền cần tất toán");
        }

        Payment existing = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId()).stream()
                .filter(p -> p.getMethod() == PaymentMethod.PAYOS
                        && p.getStatus() == PayTxnStatus.PENDING
                        && p.getPurpose() == PaymentPurpose.BALANCE
                        && p.getCheckoutUrl() != null
                        && !p.getCheckoutUrl().isBlank())
                .reduce((first, second) -> second)
                .orElse(null);
        // Không try/catch ApiException trong @Transactional — exception Runtime đánh dấu rollback-only.
        if (existing != null && payosLinkService.isCheckoutLinkActive(existing)) {
            return payosLinkService.toActiveLinkResponse(existing);
        }

        Payment payment = payosLinkService.createBalanceLink(order, outstanding);
        String qr = null;
        if (payment.getRawPayload() != null && payment.getRawPayload().get("qrCode") != null) {
            String raw = String.valueOf(payment.getRawPayload().get("qrCode"));
            if (!raw.isBlank()) {
                qr = raw;
            }
        }
        Instant expiresAt = null;
        if (payment.getRawPayload() != null && payment.getRawPayload().get("expiresAt") != null) {
            try {
                expiresAt = Instant.parse(String.valueOf(payment.getRawPayload().get("expiresAt")));
            } catch (Exception ignored) {
                // keep null
            }
        }
        return new PayosLinkResponse(
                payment.getPayosOrderCode(),
                payment.getAmount(),
                payment.getCheckoutUrl(),
                qr,
                expiresAt,
                null);
    }

    /**
     * Khách xác nhận đã nhận hàng: {@link OrderState#DELIVERED} → {@link OrderState#COMPLETED}.
     */
    @Transactional
    public MeOrderDetailResponse confirmReceivedMine(Customer customer, String code) {
        SalesOrder order = requireOwned(customer, code);
        if (order.getState() != OrderState.DELIVERED) {
            throw ApiException.conflict("Chỉ xác nhận nhận hàng khi cửa hàng đã giao đủ (trạng thái Đã giao)");
        }
        Long orderId = order.getId();
        order.setState(OrderState.COMPLETED);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("completed");
        event.setDescription("Khách xác nhận đã nhận hàng — hoàn tất đơn");
        event.setCreatedBy(customer.getAccountUser());
        orderEventRepository.save(event);
        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(order);
        }
        return toMeDetail(requireDetailed(orderId));
    }

    @Transactional
    public MeOrderDetailResponse cancelMine(Customer customer, String code) {
        SalesOrder order = requireOwned(customer, code);
        if (!portalCanCancel(order)) {
            throw ApiException.conflict(
                    "Đơn không thể hủy (chỉ hủy khi chờ thanh toán, đang sản xuất sau cọc, hoặc chờ tất toán)");
        }

        List<ProductionOrder> linkedPos = productionOrderRepository.findBySalesOrder_Id(order.getId());
        boolean deposited = order.getPaymentStatus() == PaymentStatus.DEPOSITED;
        boolean settlementCancel = isSettlementCancel(order);
        boolean forfeitDeposit = deposited && shouldForfeitDeposit(order, linkedPos);
        boolean refundDeposit = deposited && !forfeitDeposit;
        Long actorId = customer.getAccountUser() == null ? null : customer.getAccountUser().getId();
        Long orderId = order.getId();
        String releaseNote;
        if (forfeitDeposit) {
            releaseNote = settlementCancel
                    ? "Khách hủy khi tất toán — giải phóng hold (mất cọc)"
                    : "Khách hủy sau duyệt SX — giải phóng hold (mất cọc)";
        } else if (refundDeposit) {
            releaseNote = "Khách hủy trước duyệt SX — giải phóng hold (chờ hoàn cọc)";
        } else {
            releaseNote = "Khách hủy đơn — giải phóng hold";
        }
        orderAllocationService.releaseForOrder(order, actorId, releaseNote);

        // releaseForOrder đã save + bump @Version — load lại trước CANCELLED.
        SalesOrder fresh = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        fresh.setState(OrderState.CANCELLED);
        if (forfeitDeposit) {
            // Giữ DEPOSITED: cửa hàng giữ tiền cọc, không đánh needsRefund.
        } else if (refundDeposit) {
            fresh.setPaymentStatus(PaymentStatus.REFUND_PENDING);
            markPaymentsNeedRefund(fresh);
        } else {
            fresh.setPaymentStatus(PaymentStatus.UNPAID);
        }
        fresh.setHoldExpiresAt(null);
        salesOrderRepository.save(fresh);

        for (Payment payment : paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(orderId)) {
            if (payment.getMethod() == PaymentMethod.PAYOS && payment.getStatus() == PayTxnStatus.PENDING) {
                payosClient.cancelPaymentRequest(PayosCancelIds.from(payment), "Khách hủy đơn");
                payment.setStatus(PayTxnStatus.CANCELLED);
                payment.setCheckoutUrl(null);
                if (forfeitDeposit) {
                    payment.setNote("Khách hủy — đã hủy link PayOS (cọc không hoàn)");
                } else if (refundDeposit) {
                    payment.setNote("Khách hủy trước duyệt SX — đã hủy link PayOS (chờ hoàn cọc)");
                } else {
                    payment.setNote("Khách hủy đơn — đã hủy link PayOS");
                }
                paymentRepository.save(payment);
            }
        }

        // Checkout tạo sẵn đợt giao READY — đóng khi khách hủy (giống hết hạn PayOS / sale hủy).
        closeOpenDeliveries(orderId);

        OrderEvent event = new OrderEvent();
        event.setOrder(fresh);
        event.setEventType("cancelled");
        if (forfeitDeposit) {
            event.setDescription(
                    settlementCancel
                            ? "Khách hủy khi tất toán — mất tiền cọc, hàng trả kho"
                            : "Khách hủy sau duyệt lệnh SX — mất tiền cọc, hàng trả kho");
        } else if (refundDeposit) {
            event.setDescription("Khách hủy trước khi duyệt SX — chờ hoàn cọc");
        } else {
            event.setDescription("Khách hủy đơn chưa thanh toán");
        }
        event.setCreatedBy(customer.getAccountUser());
        orderEventRepository.save(event);
        if (linkedProductionCanceller != null) {
            linkedProductionCanceller.onSalesOrderCancelled(fresh, "Khách tự hủy", customer.getAccountUser());
        }
        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(fresh);
        }

        return toMeDetail(requireDetailed(orderId));
    }

    /** Đợt giao checkout còn mở → FAILED để không còn hiện "Chờ giao". */
    private void closeOpenDeliveries(Long orderId) {
        for (Delivery delivery : deliveryRepository.findByOrder_IdOrderByIdAsc(orderId)) {
            if (delivery.getState() != DeliveryState.DELIVERED) {
                delivery.setState(DeliveryState.FAILED);
                deliveryRepository.save(delivery);
            }
        }
    }

    private SalesOrder requireOwned(Customer customer, String code) {
        String key = Strings.trimToNull(code);
        if (key == null) {
            throw ApiException.badRequest("Thiếu mã đơn");
        }
        SalesOrder header = salesOrderRepository
                .findByCodeAndCustomer_Id(key, customer.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        return requireDetailed(header.getId());
    }

    private SalesOrder requireDetailed(Long id) {
        return salesOrderRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
    }

    /**
     * Khách hủy được khi: (1) chờ thanh toán (PENDING/CONFIRMED chưa PAID),
     * hoặc (2) đã cọc và đang {@code IN_PRODUCTION} / {@code AWAITING_SETTLEMENT}.
     */
    static boolean portalCanCancel(SalesOrder order) {
        if (order.getPaymentStatus() == PaymentStatus.PAID) {
            return false;
        }
        if (order.getState() == OrderState.PENDING || order.getState() == OrderState.CONFIRMED) {
            return true;
        }
        return isDepositedCancelable(order);
    }

    /** Đã cọc, còn trong giai đoạn sản xuất / chờ tất toán — chưa sang chuẩn bị giao. */
    static boolean isDepositedCancelable(SalesOrder order) {
        if (order.getPaymentStatus() != PaymentStatus.DEPOSITED) {
            return false;
        }
        OrderState state = order.getState();
        return state == OrderState.IN_PRODUCTION || state == OrderState.AWAITING_SETTLEMENT;
    }

    /** Đơn đặt trước đã cọc, đủ hàng, đang chờ tất toán phần còn lại. */
    static boolean isSettlementCancel(SalesOrder order) {
        return order.getState() == OrderState.AWAITING_SETTLEMENT
                && order.getPaymentStatus() == PaymentStatus.DEPOSITED;
    }

    /**
     * Mất cọc khi đã tới tất toán, hoặc có lệnh SX đã duyệt trở lên / đã xuất NVL.
     * Chỉ DRAFT (hoặc không có PO) → hoàn cọc.
     */
    static boolean shouldForfeitDeposit(SalesOrder order, List<ProductionOrder> linkedPos) {
        if (isSettlementCancel(order)) {
            return true;
        }
        if (linkedPos == null || linkedPos.isEmpty()) {
            return false;
        }
        for (ProductionOrder po : linkedPos) {
            if (po == null) {
                continue;
            }
            ProductionOrderStatus status = po.getStatus();
            if (status != null
                    && status != ProductionOrderStatus.DRAFT
                    && status != ProductionOrderStatus.CANCELLED) {
                return true;
            }
            if (po.getMaterialIssue() != null
                    && po.getMaterialIssue().getStatus() == MaterialIssueStatus.COMPLETED) {
                return true;
            }
        }
        return false;
    }

    static String depositCancelOutcome(SalesOrder order, List<ProductionOrder> linkedPos) {
        if (order.getPaymentStatus() != PaymentStatus.DEPOSITED || !isDepositedCancelable(order)) {
            return DEPOSIT_CANCEL_NONE;
        }
        return shouldForfeitDeposit(order, linkedPos) ? DEPOSIT_CANCEL_FORFEIT : DEPOSIT_CANCEL_REFUND;
    }

    private void markPaymentsNeedRefund(SalesOrder order) {
        for (Payment payment : paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId())) {
            if (payment.getDirection() != PayDirection.IN || payment.getStatus() != PayTxnStatus.SUCCESS) {
                continue;
            }
            Map<String, Object> raw = payment.getRawPayload() == null
                    ? new HashMap<>()
                    : new HashMap<>(payment.getRawPayload());
            raw.put("needsRefund", true);
            payment.setRawPayload(raw);
            paymentRepository.save(payment);
        }
    }

    private MeOrderDetailResponse toMeDetail(SalesOrder order) {
        List<Delivery> deliveries = deliveryRepository.findByOrder_IdOrderByIdAsc(order.getId());

        List<MeLine> lines = order.getLines().stream().map(this::toLine).toList();

        List<Payment> allPayments = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(order.getId());
        List<Payment> visible = allPayments.stream()
                .filter(p -> p.getStatus() == PayTxnStatus.SUCCESS || p.getStatus() == PayTxnStatus.PENDING)
                .toList();
        BigDecimal paidAmount = allPayments.stream()
                .filter(p -> p.getStatus() == PayTxnStatus.SUCCESS)
                .map(p -> p.getDirection() == PayDirection.IN ? p.getAmount() : p.getAmount().negate())
                .reduce(ZERO, BigDecimal::add);

        List<MePayment> payments = visible.stream()
                .map(p -> new MePayment(
                        enumName(p.getMethod()),
                        enumName(p.getDirection()),
                        enumName(p.getStatus()),
                        p.getPaidAt(),
                        p.getCheckoutUrl(),
                        p.getPayosOrderCode()))
                .toList();

        // Không dùng findByOrder… EntityGraph(createdBy): sau cancel (save OrderEvent @Immutable
        // + release hold ghi StockLedger @Immutable) proxy AppUser có thể mất session → 500.
        List<MeEvent> events = orderEventRepository.findTimelineByOrderId(order.getId()).stream()
                .sorted(Comparator.comparing(OrderEvent::getCreatedAt)
                        .reversed()
                        .thenComparing(OrderEvent::getId, Comparator.reverseOrder()))
                .map(e -> new MeEvent(e.getId(), e.getEventType(), withoutQuoteCode(e.getDescription()), e.getCreatedAt()))
                .toList();

        Customer customer = order.getCustomer();
        MeCustomer meCustomer = customer == null
                ? null
                : new MeCustomer(customer.getName(), customer.getPhone());

        List<MeDelivery> meDeliveries = deliveries.stream()
                .map(MeOrderService::toMeDelivery)
                .toList();

        ShippingDisplay shippingDisplay = resolveShippingDisplay(order);
        List<ProductionOrder> linkedPos = productionOrderRepository.findBySalesOrder_Id(order.getId());

        return new MeOrderDetailResponse(
                order.getId(),
                order.getCode(),
                enumName(order.getState()),
                enumName(order.getPaymentStatus()),
                enumName(order.getFulfillmentMethod()),
                order.getSubtotal(),
                order.getDiscountTotal(),
                order.getShippingFee(),
                shippingDisplay.feeReference(),
                shippingDisplay.payOnDelivery(),
                order.getDistanceKm(),
                order.isDistanceEstimated(),
                order.getTotal(),
                paidAmount,
                order.getPlacedAt(),
                order.getHoldExpiresAt(),
                order.isPreorder(),
                order.getDepositAmount() == null ? ZERO : order.getDepositAmount(),
                order.getDepositPercent() == null ? ZERO : order.getDepositPercent(),
                order.getDepositDueAt(),
                customerNote(order.getNote()),
                portalCanCancel(order),
                depositCancelOutcome(order, linkedPos),
                order.getState() == OrderState.DELIVERED,
                customer == null ? null : customer.getName(),
                meCustomer,
                order.getShipAddress() == null ? null : AddressResponse.from(order.getShipAddress()),
                lines,
                meDeliveries,
                payments,
                events);
    }

    /**
     * Phí hiển thị cho khách: ship cửa hàng trên đơn; nhà xe → cước tham chiếu + thanh toán khi nhận.
     */
    private ShippingDisplay resolveShippingDisplay(SalesOrder order) {
        FulfillmentMethod method =
                order.getFulfillmentMethod() == null ? null : order.getFulfillmentMethod().normalized();
        if (method == null || method == FulfillmentMethod.PICKUP) {
            return new ShippingDisplay(ZERO, false);
        }
        BigDecimal charged = order.getShippingFee() == null ? ZERO : order.getShippingFee();
        if (order.getDistanceKm() != null) {
            try {
                ShippingQuoteResponse quote = shippingFeeService.quote(
                        order.getDistanceKm(), order.isDistanceEstimated(), order.getSubtotal());
                if (quote.customerPaysCarrier()) {
                    BigDecimal ref = quote.feeBeforeWaiver() == null ? ZERO : quote.feeBeforeWaiver();
                    return new ShippingDisplay(ref, true);
                }
                if (quote.waived()) {
                    return new ShippingDisplay(ZERO, false);
                }
                BigDecimal fee = quote.fee() == null ? charged : quote.fee();
                return new ShippingDisplay(fee, false);
            } catch (RuntimeException ignored) {
                // fall through — dùng phí đã lưu trên đơn
            }
        }
        return new ShippingDisplay(charged, false);
    }

    private record ShippingDisplay(BigDecimal feeReference, boolean payOnDelivery) {}

    private static final Pattern QUOTE_REF =
            Pattern.compile("\\s*từ báo giá BG-[\\d-]+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern AUTO_PREORDER_NOTE = Pattern.compile("Đặt trước \\((thiếu hàng|đơn lớn), cọc\\)");

    /** Mã báo giá chỉ dùng nội bộ — không hiện cho khách. */
    static String withoutQuoteCode(String text) {
        return text == null ? null : QUOTE_REF.matcher(text).replaceAll("").trim();
    }

    /** Ghi chú hệ thống tự ghi khi tạo đơn từ báo giá → lời dễ hiểu cho khách; ghi chú khác giữ nguyên. */
    static String customerNote(String note) {
        String text = withoutQuoteCode(note);
        if (text == null) {
            return "";
        }
        return AUTO_PREORDER_NOTE
                .matcher(text)
                .replaceFirst("Đơn đặt trước, chuẩn bị hàng sau khi nhận cọc.");
    }

    private static MeDelivery toMeDelivery(Delivery d) {
        String shipperName = Strings.trimToNull(d.getShipperName());
        if (shipperName == null) {
            shipperName = Strings.trimToNull(d.getCarrier());
        }
        return new MeDelivery(
                d.getScheduledDate(),
                d.getTimeWindow(),
                d.getState() == null ? null : d.getState().name(),
                d.getShipperType() == null ? null : d.getShipperType().code(),
                shipperName,
                Strings.trimToNull(d.getCarrierPhone()),
                d.getDriverName(),
                d.getDriverPhone(),
                d.getDriverLicensePlate(),
                Strings.trimToNull(d.getPickupStopName()),
                Strings.trimToNull(d.getPickupStopAddressText()),
                d.getPickupStopDistanceKm());
    }

    private MeLine toLine(SalesOrderLine line) {
        var variant = line.getVariant();
        var product = variant.getProduct();
        return new MeLine(
                line.getId(),
                variant.getId(),
                product.getName(),
                variant.getPackLabel(),
                variant.getSku(),
                line.getQtyKhay(),
                line.getUnitPrice(),
                line.getLineTotal(),
                product.getImageUrl());
    }

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
