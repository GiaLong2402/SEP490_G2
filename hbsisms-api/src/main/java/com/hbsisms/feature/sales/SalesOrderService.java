package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.customer.AddressKind;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.customer.CustomerAddressService;
import com.hbsisms.feature.customer.CustomerCodeGenerator;
import com.hbsisms.feature.customer.CustomerRepository;
import com.hbsisms.feature.customer.CustomerType;
import com.hbsisms.feature.customer.dto.AddressRequest;
import com.hbsisms.feature.customer.dto.AddressResponse;
import com.hbsisms.feature.customer.pricing.PricingService;
import com.hbsisms.feature.customer.pricing.dto.PricedLineResponse;
import com.hbsisms.feature.customer.pricing.dto.PricingLineInput;
import com.hbsisms.feature.customer.pricing.dto.PricingRequest;
import com.hbsisms.feature.customer.pricing.dto.PricingResultResponse;
import com.hbsisms.feature.payment.CustomerDebtLedger;
import com.hbsisms.feature.payment.CustomerDebtLedgerRepository;
import com.hbsisms.feature.payment.DebtEntryType;
import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.payment.payos.PayosLinkService;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.sales.dto.OrderCountsResponse;
import com.hbsisms.feature.sales.dto.OrderDetailResponse;
import com.hbsisms.feature.sales.dto.OrderInputRequest;
import com.hbsisms.feature.sales.dto.OrderListItemResponse;
import com.hbsisms.feature.sales.dto.OrderReceiptLineResponse;
import com.hbsisms.feature.sales.dto.OrderReceiptResponse;
import com.hbsisms.feature.sales.dto.ShipAddressInput;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sales order list/detail/create + lifecycle (Inter 2 Phase 2–3).
 * Confirm gọi {@link OrderAllocationService} giữ hàng FEFO.
 */
@Service
public class SalesOrderService {

    public static final String REF_TYPE = OrderAllocationService.REF_TYPE;

    private static final Sort LIST_SORT = Sort.by(Sort.Direction.DESC, "placedAt");
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    private static final Pattern VN_PHONE = Pattern.compile("^0\\d{9}$");

    private static final Map<OrderState, List<OrderState>> MANUAL_NEXT = new EnumMap<>(OrderState.class);

    static {
        MANUAL_NEXT.put(OrderState.PENDING, List.of(OrderState.CONFIRMED));
        MANUAL_NEXT.put(OrderState.CONFIRMED, List.of(OrderState.PREPARING));
        MANUAL_NEXT.put(OrderState.AWAITING_SETTLEMENT, List.of(OrderState.PREPARING));
        MANUAL_NEXT.put(OrderState.PREPARING, List.of(OrderState.TO_SHIP));
        MANUAL_NEXT.put(OrderState.DELIVERED, List.of(OrderState.COMPLETED));
    }

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;
    private final DeliveryRepository deliveryRepository;
    private final PaymentRepository paymentRepository;
    private final CustomerRepository customerRepository;
    private final CustomerAddressRepository customerAddressRepository;
    private final CustomerAddressService customerAddressService;
    private final ProductVariantRepository productVariantRepository;
    private final UserRepository userRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final CustomerDebtLedgerRepository customerDebtLedgerRepository;
    private final QuoteRepository quoteRepository;
    private final PricingService pricingService;
    private final ShippingFeeService shippingFeeService;
    private final AuditLogService auditLogService;
    private final OrderAllocationService orderAllocationService;
    private final PayosLinkCanceller payosLinkCanceller;
    private final PayosLinkService payosLinkService;
    private final BusinessCodeService businessCodeService;
    private final AppConfigService appConfigService;
    private final DepositPolicy depositPolicy;
    private final OrderDetailAssembler orderDetailAssembler;
    private final NotificationService notificationService;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;
    private CustomerOrderNotifier customerOrderNotifier;
    private OwnerNotifier ownerNotifier;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired
    void setCustomerOrderNotifier(CustomerOrderNotifier customerOrderNotifier) {
        this.customerOrderNotifier = customerOrderNotifier;
    }

    @Autowired
    void setOwnerNotifier(OwnerNotifier ownerNotifier) {
        this.ownerNotifier = ownerNotifier;
    }

    private void emitOrderUpdated(SalesOrder order) {
        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(order);
        }
    }

    public SalesOrderService(
            SalesOrderRepository salesOrderRepository,
            OrderEventRepository orderEventRepository,
            DeliveryRepository deliveryRepository,
            PaymentRepository paymentRepository,
            CustomerRepository customerRepository,
            CustomerAddressRepository customerAddressRepository,
            CustomerAddressService customerAddressService,
            ProductVariantRepository productVariantRepository,
            UserRepository userRepository,
            ApprovalTaskRepository approvalTaskRepository,
            CustomerDebtLedgerRepository customerDebtLedgerRepository,
            QuoteRepository quoteRepository,
            PricingService pricingService,
            ShippingFeeService shippingFeeService,
            AuditLogService auditLogService,
            OrderAllocationService orderAllocationService,
            PayosLinkCanceller payosLinkCanceller,
            @Lazy PayosLinkService payosLinkService,
            BusinessCodeService businessCodeService,
            AppConfigService appConfigService,
            DepositPolicy depositPolicy,
            OrderDetailAssembler orderDetailAssembler,
            NotificationService notificationService,
            Clock clock) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
        this.deliveryRepository = deliveryRepository;
        this.paymentRepository = paymentRepository;
        this.customerRepository = customerRepository;
        this.customerAddressRepository = customerAddressRepository;
        this.customerAddressService = customerAddressService;
        this.productVariantRepository = productVariantRepository;
        this.userRepository = userRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.customerDebtLedgerRepository = customerDebtLedgerRepository;
        this.quoteRepository = quoteRepository;
        this.pricingService = pricingService;
        this.shippingFeeService = shippingFeeService;
        this.auditLogService = auditLogService;
        this.orderAllocationService = orderAllocationService;
        this.payosLinkCanceller = payosLinkCanceller;
        this.payosLinkService = payosLinkService;
        this.businessCodeService = businessCodeService;
        this.appConfigService = appConfigService;
        this.depositPolicy = depositPolicy;
        this.orderDetailAssembler = orderDetailAssembler;
        this.notificationService = notificationService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderListItemResponse> search(
            String q,
            String state,
            String orderType,
            String paymentStatus,
            String channel,
            String allocationStatus,
            Long customerId,
            Long placedBy,
            Long variantId,
            String fulfillmentMethod,
            String placedFrom,
            String placedTo,
            String deliveryFrom,
            String deliveryTo,
            String timeWindow,
            String group,
            int page,
            int pageSize) {
        return PageResponse.from(salesOrderRepository
                .findAll(
                        OrderSpecifications.search(
                                q,
                                parseState(state),
                                parseOrderType(orderType),
                                parsePaymentStatus(paymentStatus),
                                parseChannel(channel),
                                parseAllocationStatus(allocationStatus),
                                customerId,
                                placedBy,
                                variantId,
                                parseFulfillmentMethod(fulfillmentMethod),
                                parseDate(placedFrom),
                                parseDate(placedTo),
                                parseDate(deliveryFrom),
                                parseDate(deliveryTo),
                                timeWindow,
                                parseGroup(group)),
                        PageRequests.of(page, pageSize, LIST_SORT))
                .map(OrderListItemResponse::from));
    }

    /** Inter 3 dòng 5 — đếm theo 9 tab; cùng bộ lọc list trừ state/group/page. */
    @Transactional(readOnly = true)
    public OrderCountsResponse countGroups(
            String q,
            String orderType,
            String paymentStatus,
            String channel,
            String allocationStatus,
            Long customerId,
            Long placedBy,
            Long variantId,
            String fulfillmentMethod,
            String placedFrom,
            String placedTo,
            String deliveryFrom,
            String deliveryTo,
            String timeWindow) {
        var shared = OrderSpecifications.sharedFilters(
                q,
                parseOrderType(orderType),
                parsePaymentStatus(paymentStatus),
                parseChannel(channel),
                parseAllocationStatus(allocationStatus),
                customerId,
                placedBy,
                variantId,
                parseFulfillmentMethod(fulfillmentMethod),
                parseDate(placedFrom),
                parseDate(placedTo),
                parseDate(deliveryFrom),
                parseDate(deliveryTo),
                timeWindow);
        return new OrderCountsResponse(
                countGroup(shared, OrderListGroup.AWAITING_PAYMENT),
                countGroup(shared, OrderListGroup.AWAITING_PREPARE),
                countGroup(shared, OrderListGroup.PREPARING),
                countGroup(shared, OrderListGroup.READY),
                countGroup(shared, OrderListGroup.DELIVERING),
                countGroup(shared, OrderListGroup.DELIVERY_FAILED),
                countGroup(shared, OrderListGroup.NEEDS_REFUND),
                countGroup(shared, OrderListGroup.COMPLETED),
                countGroup(shared, OrderListGroup.CANCELLED));
    }

    private long countGroup(Specification<SalesOrder> shared, OrderListGroup group) {
        return salesOrderRepository.count(Specification.allOf(shared, OrderSpecifications.groupSpec(group)));
    }

    @Transactional(readOnly = true)
    public OrderDetailResponse getDetail(Long id) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        return orderDetailAssembler.assemble(order);
    }

    @Transactional
    public OrderDetailResponse create(OrderInputRequest request, Long actorId) {
        return create(request, actorId, false);
    }

    /**
     * @param allowOutstandingShortage {@code true} khi tạo từ yêu cầu đã khả thi — cho phép
     *     ghi {@code outstandingQty}; đơn Sales thường phải giữ đủ hàng.
     */
    @Transactional
    public OrderDetailResponse create(
            OrderInputRequest request, Long actorId, boolean allowOutstandingShortage) {
        rejectCreditNet(request.paymentMethod());
        rejectNewCod(request.paymentMethod());
        rejectStaffDiscount(request.discountTotal());
        if (request.lines() == null || request.lines().isEmpty()) {
            throw ApiException.badRequest("Đơn phải có ít nhất một dòng hàng");
        }

        PaymentMethod requestedMethod =
                CollectOnDelivery.normalize(request.paymentMethod(), request.fulfillmentMethod());
        boolean usePayosQr = shouldUsePayosQr(request.channel(), requestedMethod);
        PaymentMethod paymentMethod = usePayosQr ? PaymentMethod.PAYOS : requestedMethod;

        Customer customer = resolveCustomerForOrder(request);
        String customerName = resolveCustomerName(customer, request.customerName());
        FulfillmentMethod fulfillment = request.fulfillmentMethod().normalized();
        CustomerAddress shipAddress = resolveShipAddress(customer, request, fulfillment);

        AppUser placedBy = actorId == null
                ? null
                : userRepository
                        .findById(actorId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));

        // Tạm tính dòng trước (shipping=0) rồi BE tự quote phí theo km.
        PricingResultResponse pricedLines = pricingService.resolve(new PricingRequest(
                customer.getId(),
                paymentMethod.code(),
                ZERO,
                ZERO,
                request.lines()));
        ResolvedShipping shipping = resolveShipping(
                fulfillment, shipAddress, pricedLines.subtotal(), request.shippingFee(), request.shippingFeeOverrideReason());
        PricingResultResponse priced = pricingService.resolve(new PricingRequest(
                customer.getId(),
                paymentMethod.code(),
                shipping.fee(),
                ZERO,
                request.lines()));

        // Sales nội bộ: thiếu tồn → không tạo đơn / không HOLD.
        // Từ yêu cầu đã khả thi (allowOutstandingShortage): bỏ assert — hold phần có + outstanding phần thiếu.
        if (!allowOutstandingShortage) {
            assertSufficientStock(priced);
        }

        Instant now = Instant.now(clock);
        SalesOrder order = new SalesOrder();
        BigDecimal discountTotal = ZERO;

        order.setCode(businessCodeService.nextSalesOrderCode());
        order.setCustomer(customer);
        order.setCustomerName(customerName);
        order.setOrderType(request.orderType());
        order.setChannel(request.channel());
        order.setPaymentMethod(paymentMethod);
        order.setPaymentTermDays((short) 0);
        order.setPaymentStatus(usePayosQr ? PaymentStatus.WAITING : PaymentStatus.UNPAID);
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setFulfillmentMethod(fulfillment);
        order.setShipAddress(shipAddress);
        order.setState(OrderState.PENDING);
        order.setSubtotal(priced.subtotal());
        order.setDiscountTotal(discountTotal);
        applyShippingToOrder(order, shipAddress, shipping);
        order.setTotal(priced.total());
        order.setVoucherCode(Strings.trimToNull(request.voucherCode()));
        // Không bán nợ → không còn vượt hạn mức công nợ trên đơn Sales mới.
        order.setOverLimit(false);
        order.setOverLimitAmount(ZERO);
        order.setPlacedBy(placedBy);
        order.setPlacedAt(now);
        order.setNote(Strings.trimToNull(request.note()));

        for (PricedLineResponse line : priced.lines()) {
            ProductVariant variant = productVariantRepository
                    .findById(line.variantId())
                    .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
            SalesOrderLine row = new SalesOrderLine();
            row.setVariant(variant);
            row.setUnit(line.unit());
            row.setQty(line.qty());
            row.setQtyKhay(line.qtyKhay());
            row.setUnitPrice(line.unitPrice());
            row.setDiscountPct(ZERO);
            row.setLineTotal(line.lineTotal());
            row.setPriceBasis(line.priceBasis());
            row.setOutstandingQty(0);
            order.addLine(row);
        }

        salesOrderRepository.save(order);
        addEvent(
                order,
                "created",
                usePayosQr ? "Tạo đơn — chờ thanh toán PayOS QR" : "Tạo đơn",
                placedBy);

        // Giảm giá / giá tay vượt ngưỡng → chờ Chủ duyệt, chưa hold / chưa PayOS.
        if (!allowOutstandingShortage && requiresPriceApproval(priced, discountTotal)) {
            createPriceOverrideApproval(order, placedBy, priced, discountTotal);
            notifyCustomerOrderCreatedByStaff(order, placedBy);
            Map<String, Object> auditDetail = new HashMap<>();
            auditDetail.put("total", order.getTotal());
            auditDetail.put("awaitingPriceApproval", true);
            auditLogService.record(actorId, "create", "sales_order", order.getId(), auditDetail);
            emitOrderUpdated(order);
            return getDetail(order.getId());
        }

        if (usePayosQr) {
            holdPendingPayos(order, customer, placedBy, allowOutstandingShortage);
        } else {
            confirmOrder(order, placedBy, allowOutstandingShortage);
        }
        notifyCustomerOrderCreatedByStaff(order, placedBy);

        Map<String, Object> auditDetail = new HashMap<>();
        auditDetail.put("total", order.getTotal());
        auditDetail.put("payosQr", usePayosQr);
        auditLogService.record(actorId, "create", "sales_order", order.getId(), auditDetail);

        return getDetail(order.getId());
    }

    /**
     * Chủ duyệt/từ chối vượt hạn mức hoặc giảm giá / giá tay — gọi từ {@link com.hbsisms.feature.approval.ApprovalService}.
     */
    @Transactional
    public void applyOverLimitDecision(Long orderId, boolean approved, AppUser actor, String note) {
        applyOrderApprovalDecision(orderId, approved, actor, note, ApprovalType.OVER_LIMIT_ORDER);
    }

    /** Duyệt giảm giá / sửa giá tay trên đơn. */
    @Transactional
    public void applyPriceOverrideDecision(Long orderId, boolean approved, AppUser actor, String note) {
        applyOrderApprovalDecision(orderId, approved, actor, note, ApprovalType.ORDER_PRICE_OVERRIDE);
    }

    private void applyOrderApprovalDecision(
            Long orderId, boolean approved, AppUser actor, String note, ApprovalType expectedType) {
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        if (order.getState() == OrderState.CANCELLED || order.getState() == OrderState.EXPIRED) {
            throw ApiException.conflict("Đơn đã hủy hoặc hết hạn");
        }
        if (order.getApprovedBy() != null || order.getState() != OrderState.PENDING) {
            throw ApiException.conflict("Đơn không còn chờ duyệt");
        }
        // Chỉ admin/owner (quyền approve) gọi được; được tự duyệt đơn do chính mình tạo.

        String label = expectedType == ApprovalType.ORDER_PRICE_OVERRIDE
                ? "giảm giá / giá tay"
                : "vượt hạn mức";
        String suffix = Strings.trimToNull(note) == null ? "" : ": " + note.trim();
        if (approved) {
            order.setApprovedBy(actor);
            addEvent(order, "approved", "Chủ cửa hàng duyệt " + label + suffix, actor);
            if (order.getPaymentMethod() == PaymentMethod.PAYOS) {
                holdPendingPayos(order, order.getCustomer(), actor, false);
            } else {
                confirmOrder(order, actor, false);
            }
        } else {
            cancelOrderInternal(order, "Từ chối duyệt " + label + suffix, actor, false);
        }
    }

    /**
     * Sửa đơn trước khi chuẩn bị: chỉ {@link OrderState#PENDING} / {@link OrderState#CONFIRMED}.
     * Đơn đã CONFIRMED: nhả hold → thay dòng → giữ lại FEFO.
     */
    @Transactional
    public OrderDetailResponse update(Long orderId, OrderInputRequest request, Long actorId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        OrderState state = order.getState();
        if (state != OrderState.PENDING && state != OrderState.CONFIRMED) {
            throw ApiException.conflict("Chỉ sửa được đơn ở trạng thái Chờ xử lý hoặc Đã xác nhận");
        }
        PaymentStatus pay = order.getPaymentStatus();
        if (pay == PaymentStatus.PAID || pay == PaymentStatus.PARTIAL) {
            throw ApiException.conflict("Đơn đã thu tiền, không thể sửa");
        }

        rejectCreditNet(request.paymentMethod());
        rejectNewCod(request.paymentMethod());
        rejectStaffDiscount(request.discountTotal());
        if (request.lines() == null || request.lines().isEmpty()) {
            throw ApiException.badRequest("Đơn phải có ít nhất một dòng hàng");
        }

        PaymentMethod requestedMethod =
                CollectOnDelivery.normalize(request.paymentMethod(), request.fulfillmentMethod());
        boolean usePayosQr = shouldUsePayosQr(request.channel(), requestedMethod);
        PaymentMethod paymentMethod = usePayosQr ? PaymentMethod.PAYOS : requestedMethod;

        Customer customer = resolveCustomerForOrder(request);
        String customerName = resolveCustomerName(customer, request.customerName());
        FulfillmentMethod fulfillment = request.fulfillmentMethod().normalized();
        CustomerAddress shipAddress = resolveShipAddress(customer, request, fulfillment);

        AppUser actor = actorId == null
                ? null
                : userRepository
                        .findById(actorId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));

        boolean wasHeld = state == OrderState.CONFIRMED
                || (state == OrderState.PENDING && order.getHoldExpiresAt() != null);
        boolean wasDebt = order.getPaymentStatus() == PaymentStatus.DEBT;

        // Đổi nội dung đơn → khóa QR PayOS cũ (nếu có) rồi tạo lại sau khi hold.
        payosLinkCanceller.cancelPendingLinks(order, "Sửa đơn");

        if (wasHeld) {
            orderAllocationService.releaseForOrder(order, actorId, "Sửa đơn — giải phóng hold cũ");
            salesOrderRepository.saveAndFlush(order);
        }
        if (wasDebt && order.getCustomer() != null) {
            reverseDebtCharge(order, "Sửa đơn " + order.getCode() + " — đảo nợ cũ");
            order.setPaymentStatus(PaymentStatus.UNPAID);
        }

        PricingResultResponse pricedLines = pricingService.resolve(new PricingRequest(
                customer.getId(),
                paymentMethod.code(),
                ZERO,
                ZERO,
                request.lines()));
        ResolvedShipping shipping = resolveShipping(
                fulfillment, shipAddress, pricedLines.subtotal(), request.shippingFee(), request.shippingFeeOverrideReason());
        PricingResultResponse priced = pricingService.resolve(new PricingRequest(
                customer.getId(),
                paymentMethod.code(),
                shipping.fee(),
                ZERO,
                request.lines()));

        order.clearLines();
        salesOrderRepository.saveAndFlush(order);

        // Load lại sau khi orphan-delete dòng cũ — tránh EntityNotFound trên flush kế tiếp.
        order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));

        order.setCustomer(customer);
        order.setCustomerName(customerName);
        order.setOrderType(request.orderType());
        order.setChannel(request.channel());
        order.setPaymentMethod(paymentMethod);
        order.setPaymentTermDays((short) 0);
        order.setPaymentStatus(usePayosQr ? PaymentStatus.WAITING : PaymentStatus.UNPAID);
        order.setFulfillmentMethod(fulfillment);
        order.setShipAddress(shipAddress);
        order.setSubtotal(priced.subtotal());
        order.setDiscountTotal(ZERO);
        applyShippingToOrder(order, shipAddress, shipping);
        order.setTotal(priced.total());
        order.setVoucherCode(Strings.trimToNull(request.voucherCode()));
        order.setOverLimit(false);
        order.setOverLimitAmount(ZERO);
        order.setNote(Strings.trimToNull(request.note()));
        order.setHoldExpiresAt(null);
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setState(OrderState.PENDING);

        for (PricedLineResponse line : priced.lines()) {
            ProductVariant variant = productVariantRepository
                    .findById(line.variantId())
                    .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
            SalesOrderLine row = new SalesOrderLine();
            row.setVariant(variant);
            row.setUnit(line.unit());
            row.setQty(line.qty());
            row.setQtyKhay(line.qtyKhay());
            row.setUnitPrice(line.unitPrice());
            row.setDiscountPct(ZERO);
            row.setLineTotal(line.lineTotal());
            row.setPriceBasis(line.priceBasis());
            row.setOutstandingQty(0);
            order.addLine(row);
        }
        salesOrderRepository.saveAndFlush(order);

        final SalesOrder current = order;
        approvalTaskRepository
                .findByRefTypeAndRefIdAndStatus(REF_TYPE, current.getId(), ApprovalStatus.PENDING)
                .ifPresent(task -> {
                    task.setStatus(ApprovalStatus.APPROVED);
                    task.setNote("Đơn sau khi sửa — không còn đường bán nợ/vượt hạn mức");
                    task.setDecidedAt(Instant.now(clock));
                    task.setDecidedBy(actor);
                    approvalTaskRepository.save(task);
                });
        addEvent(current, "updated", usePayosQr ? "Sửa đơn — chờ PayOS QR mới" : "Sửa đơn", actor);
        if (usePayosQr) {
            holdPendingPayos(current, customer, actor, false);
        } else {
            confirmOrder(current, actor, false);
        }

        Map<String, Object> auditDetail = new HashMap<>();
        auditDetail.put("total", current.getTotal());
        auditDetail.put("payosQr", usePayosQr);
        auditLogService.record(actorId, "update", REF_TYPE, current.getId(), auditDetail);

        return getDetail(current.getId());
    }

    /**
     * Snapshot biên lai bán hàng (không phải hóa đơn điện tử).
     * Chỉ khi đã thanh toán đủ ({@code paid}). Mỗi lần gọi ghi audit {@code print_receipt}.
     */
    @Transactional
    public OrderReceiptResponse receipt(Long orderId, Long actorId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        PaymentStatus pay = order.getPaymentStatus();
        if (pay != PaymentStatus.PAID) {
            throw ApiException.conflict("Chỉ in biên lai khi đã thanh toán đủ");
        }

        List<OrderReceiptLineResponse> lines = new ArrayList<>();
        for (SalesOrderLine line : order.getLines()) {
            var variant = line.getVariant();
            var product = variant.getProduct();
            String unitLabel = line.getUnit() == SellUnit.CASE ? "thùng" : "khay";
            lines.add(new OrderReceiptLineResponse(
                    variant.getId(),
                    product.getName(),
                    variant.getPackLabel(),
                    line.getQty() + " " + unitLabel,
                    line.getUnitPrice(),
                    line.getLineTotal()));
        }

        String paymentMethod = switch (order.getPaymentMethod()) {
            case CASH -> "cash";
            case CREDIT_NET -> "credit_net";
            default -> "bank_transfer";
        };

        BigDecimal debtAfter = null;
        if (order.getPaymentMethod() == PaymentMethod.CREDIT_NET && order.getCustomer() != null) {
            debtAfter = order.getCustomer().getCurrentDebt();
        }

        String cashierName = order.getPlacedBy() == null ? "—" : order.getPlacedBy().getFullName();
        String customerName = Strings.trimToNull(order.getCustomerName()) != null
                ? order.getCustomerName().trim()
                : (order.getCustomer() == null ? "Khách vãng lai" : order.getCustomer().getName());

        FulfillmentMethod fulfillment = order.getFulfillmentMethod();
        String fulfillmentMethod = fulfillment == null ? null : fulfillment.code();
        String fulfillmentLabel = DeliveryService.methodLabel(fulfillment);
        String shipRecipientName = null;
        String shipPhone = null;
        String shipAddressText = null;
        if (fulfillment != FulfillmentMethod.PICKUP && order.getShipAddress() != null) {
            var addr = order.getShipAddress();
            shipRecipientName = Strings.trimToNull(addr.getRecipientName());
            shipPhone = Strings.trimToNull(addr.getPhone());
            shipAddressText = formatShipAddressText(addr);
        }

        Map<String, Object> auditDetail = new HashMap<>();
        auditDetail.put("code", order.getCode());
        auditLogService.record(actorId, "print_receipt", REF_TYPE, order.getId(), auditDetail);

        return new OrderReceiptResponse(
                order.getId(),
                order.getCode(),
                order.getPlacedAt(),
                customerName,
                cashierName,
                paymentMethod,
                fulfillmentMethod,
                fulfillmentLabel,
                shipRecipientName,
                shipPhone,
                shipAddressText,
                lines,
                order.getSubtotal(),
                order.getDiscountTotal(),
                order.getShippingFee() == null ? ZERO : order.getShippingFee(),
                order.getTotal(),
                null,
                null,
                debtAfter);
    }

    @Transactional
    public void transition(Long orderId, OrderState target, Long actorId) {
        // Khóa hàng đơn (FOR UPDATE) trong cùng transaction để tránh đổi trạng thái đồng thời.
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        AppUser actor = requireActor(actorId);

        if (order.isOverLimit() && order.getApprovedBy() == null) {
            throw ApiException.conflict("Đơn vượt hạn mức, cần Chủ cửa hàng duyệt trước");
        }
        List<OrderState> allowed = MANUAL_NEXT.getOrDefault(order.getState(), List.of());
        if (!allowed.contains(target)) {
            throw ApiException.conflict("Không thể chuyển sang trạng thái này");
        }

        if (target == OrderState.CONFIRMED) {
            confirmOrder(order, actor, false);
            return;
        }
        if (target == OrderState.PREPARING) {
            assertReadyForPreparing(order);
        }

        order.setState(target);
        String label = switch (target) {
            case PREPARING -> "Bắt đầu chuẩn bị hàng";
            case TO_SHIP -> "Hàng sẵn sàng, chờ giao";
            case COMPLETED -> "Hoàn tất đơn";
            default -> target.code();
        };
        addEvent(order, target.code(), label, actor);
        salesOrderRepository.save(order);
        emitOrderUpdated(order);
        notifyCustomerLifecycle(order, target);
    }

    @Transactional
    public void cancel(Long orderId, String reason, Long actorId) {
        String why = Strings.trimToNull(reason);
        if (why == null) {
            throw ApiException.badRequest("Vui lòng nhập lý do hủy");
        }
        // Khóa hàng đơn (FOR UPDATE) trong cùng transaction để tránh hủy/đổi trạng thái đồng thời.
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        AppUser actor = requireActor(actorId);
        cancelOrderInternal(order, why, actor, true);
        Map<String, Object> detail = new HashMap<>();
        detail.put("reason", why);
        detail.put("paymentStatus", order.getPaymentStatus().code());
        auditLogService.record(actorId, "cancel", REF_TYPE, order.getId(), detail);
    }

    /**
     * Sales chốt cước nhà xe. Lần gửi lại trước khi khách đồng ý sẽ làm mới hold và hạn phản hồi.
     */
    @Transactional
    public OrderDetailResponse sendShippingQuote(Long orderId, BigDecimal requestedFee, Long actorId) {
        if (requestedFee == null) {
            throw ApiException.badRequest("Phí giao hàng là bắt buộc");
        }
        BigDecimal fee = requestedFee.setScale(2, RoundingMode.HALF_UP);
        if (fee.signum() < 0) {
            throw ApiException.badRequest("Phí giao hàng không được âm");
        }

        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        if (order.getState() != OrderState.AWAITING_SHIPPING_QUOTE
                && order.getState() != OrderState.SHIPPING_QUOTED) {
            throw ApiException.conflict("Đơn không còn chờ báo giá cước nhà xe");
        }
        if (order.getDeliveryHandler() != DeliveryFeeHandler.BUS) {
            throw ApiException.conflict("Đơn không thuộc luồng giao nhà xe");
        }
        AppUser actor = requireActor(actorId);

        int needed = order.getLines().stream().mapToInt(SalesOrderLine::getQtyKhay).sum();
        int existingHeld = orderAllocationService
                .netHeldByLot(order.getId())
                .values()
                .stream()
                .mapToInt(Integer::intValue)
                .sum();
        if (existingHeld > 0 && existingHeld != needed) {
            orderAllocationService.releaseForOrder(
                    order, actorId, "Báo lại cước nhà xe — làm mới hold");
            order = salesOrderRepository
                    .findWithDetailsById(orderId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        }
        orderAllocationService.holdForOrder(order, actorId);

        SalesOrder fresh = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        Instant now = Instant.now(clock);
        Instant expiresAt = now.plusSeconds(appConfigService.busQuoteHours() * 3600L);
        fresh.setShippingFee(fee);
        fresh.setTotal(fresh.getSubtotal().add(fee).setScale(2, RoundingMode.HALF_UP));
        fresh.setPaymentStatus(PaymentStatus.UNPAID);
        fresh.setState(OrderState.SHIPPING_QUOTED);
        fresh.setShippingQuoteSentAt(now);
        fresh.setShippingQuoteExpiresAt(expiresAt);
        fresh.setShippingQuoteVersion(fresh.getShippingQuoteVersion() + 1);
        fresh.setHoldExpiresAt(expiresAt);
        salesOrderRepository.save(fresh);
        addEvent(
                fresh,
                "shipping_quoted",
                "Đã báo cước nhà xe " + moneyVn(fee) + " — chờ khách đồng ý",
                actor);

        Map<String, Object> audit = new HashMap<>();
        audit.put("shippingFee", fee);
        audit.put("shippingQuoteVersion", fresh.getShippingQuoteVersion());
        audit.put("shippingQuoteExpiresAt", expiresAt);
        auditLogService.record(actorId, "shipping_quote", REF_TYPE, fresh.getId(), audit);
        emitOrderUpdated(fresh);
        if (customerOrderNotifier != null) {
            String code = fresh.getCode() == null ? "" : fresh.getCode();
            customerOrderNotifier.notify(
                    fresh,
                    "shipping-quoted",
                    "Cước nhà xe đã được báo",
                    "Đơn #" + code + " có cước giao " + moneyVn(fee)
                            + ". Vui lòng đồng ý trước khi báo giá hết hạn.");
        }
        return orderDetailAssembler.assemble(fresh);
    }

    /**
     * Đơn Sales thu QR qua chat (điện thoại / Zalo / Facebook): CK trên form → PayOS.
     * Quầy tiền mặt / CK tay không đi nhánh này.
     */
    static boolean shouldUsePayosQr(SaleChannel channel, PaymentMethod method) {
        if (method != PaymentMethod.BANK_TRANSFER && method != PaymentMethod.PAYOS) {
            return false;
        }
        return channel == SaleChannel.PHONE
                || channel == SaleChannel.ZALO
                || channel == SaleChannel.FACEBOOK;
    }

    /**
     * Giữ PENDING + hold FEFO + link PayOS (không CONFIRMED trước khi khách trả).
     * Cửa sổ giữ = {@code payment_hold_minutes} vì method đã là PAYOS.
     */
    private void holdPendingPayos(
            SalesOrder order, Customer customer, AppUser actor, boolean allowOutstandingShortage) {
        if (customer == null) {
            throw ApiException.badRequest("Đơn PayOS cần khách hàng");
        }
        order.setPaymentMethod(PaymentMethod.PAYOS);
        order.setPaymentStatus(PaymentStatus.WAITING);
        order.setState(OrderState.PENDING);
        salesOrderRepository.save(order);

        Long actorId = actor == null ? null : actor.getId();
        int held = orderAllocationService.holdForOrder(order, actorId, allowOutstandingShortage);
        SalesOrder fresh = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
        Instant holdExpires = fresh.getHoldExpiresAt();
        if (holdExpires == null) {
            holdExpires = Instant.now(clock).plusSeconds(appConfigService.paymentHoldMinutes() * 60L);
            fresh.setHoldExpiresAt(holdExpires);
            salesOrderRepository.save(fresh);
        }
        addEvent(
                fresh,
                "held",
                "Giữ " + held + " khay (FEFO) — chờ PayOS QR ("
                        + appConfigService.paymentHoldMinutes()
                        + " phút)",
                actor);
        payosLinkService.createForCheckout(fresh, customer, holdExpires);
        emitOrderUpdated(fresh);
    }

    /** Sales nội bộ: lấy / tạo lại link PayOS QR khi đơn còn trong hạn giữ hàng. */
    @Transactional
    public com.hbsisms.feature.payment.payos.dto.PayosLinkResponse createOrderPayosLink(Long orderId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        if (order.getCustomer() == null) {
            throw ApiException.badRequest("Đơn không có khách hàng");
        }
        return payosLinkService.createOrGetForSalesOrder(order, order.getCustomer());
    }

    /** Xác nhận đơn + giữ hàng FEFO. Không bán nợ — không ghi DEBT. */
    private void confirmOrder(SalesOrder order, AppUser actor, boolean allowOutstandingShortage) {
        order.setState(OrderState.CONFIRMED);

        Long actorId = actor == null ? null : actor.getId();
        int held = orderAllocationService.holdForOrder(order, actorId, allowOutstandingShortage);
        // holdForOrder đã save + Stock clearAutomatically detach entity → không save lại bản stale.
        SalesOrder fresh = salesOrderRepository
                .findWithDetailsById(order.getId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
        order.setState(fresh.getState());
        order.setAllocationStatus(fresh.getAllocationStatus());
        order.setHoldExpiresAt(fresh.getHoldExpiresAt());
        addEvent(
                fresh,
                "confirmed",
                "Xác nhận đơn — giữ " + held + " khay (FEFO, " + fresh.getAllocationStatus().code() + ")",
                actor);
        salesOrderRepository.save(fresh);
        emitOrderUpdated(fresh);
        notifyCustomerLifecycle(fresh, OrderState.CONFIRMED);
    }

    private void cancelOrderInternal(SalesOrder order, String reason, AppUser actor, boolean rejectPendingApproval) {
        OrderState state = order.getState();
        if (state == OrderState.DELIVERED
                || state == OrderState.COMPLETED
                || state == OrderState.CANCELLED
                || state == OrderState.EXPIRED
                || state == OrderState.PARTIAL
                || state == OrderState.PREPARING
                || state == OrderState.TO_SHIP) {
            throw ApiException.conflict(
                    "Đơn đã xuất kho, đang giao hoặc đã kết thúc — không hủy thẳng, dùng phiếu trả hàng (RET)");
        }

        boolean wasDebt = order.getPaymentStatus() == PaymentStatus.DEBT;
        // Đã thu đủ / một phần → chờ hoàn. Chỉ còn cọc (DEPOSITED) → mất cọc, giữ tiền, nhả hàng.
        boolean hadPaid = order.getPaymentStatus() == PaymentStatus.PAID
                || order.getPaymentStatus() == PaymentStatus.PARTIAL;
        boolean forfeitDeposit = order.getPaymentStatus() == PaymentStatus.DEPOSITED;

        Long actorId = actor == null ? null : actor.getId();
        orderAllocationService.releaseForOrder(
                order,
                actorId,
                forfeitDeposit
                        ? "Huỷ đơn — giải phóng hold (mất cọc)"
                        : "Huỷ đơn — giải phóng hold");

        if (wasDebt && order.getCustomer() != null) {
            reverseDebtCharge(order, "Hủy đơn " + order.getCode());
        }

        order.setState(OrderState.CANCELLED);
        if (hadPaid) {
            order.setPaymentStatus(PaymentStatus.REFUND_PENDING);
            markPaymentsNeedRefund(order);
        } else if (forfeitDeposit) {
            // Giữ DEPOSITED: tiền cọc cửa hàng giữ; payment SUCCESS không đánh needsRefund.
        } else {
            order.setPaymentStatus(PaymentStatus.UNPAID);
        }
        order.setHoldExpiresAt(null);

        if (rejectPendingApproval) {
            approvalTaskRepository
                    .findByRefTypeAndRefIdAndStatus(REF_TYPE, order.getId(), ApprovalStatus.PENDING)
                    .ifPresent(task -> {
                        task.setStatus(ApprovalStatus.REJECTED);
                        task.setNote("Đơn đã hủy");
                        task.setDecidedAt(Instant.now(clock));
                        task.setDecidedBy(actor);
                        approvalTaskRepository.save(task);
                    });
        }

        // Khóa QR PayOS còn chờ — khách không trả tiền được cho đơn đã hủy
        payosLinkCanceller.cancelPendingLinks(order, "Cửa hàng hủy đơn");

        for (Delivery delivery : deliveryRepository.findByOrder_IdOrderByIdAsc(order.getId())) {
            if (delivery.getState() != DeliveryState.DELIVERED) {
                delivery.setState(DeliveryState.FAILED);
            }
        }

        String eventDesc = hadPaid
                ? "Hủy đơn (đã thu tiền — chờ hoàn tiền): " + reason
                : forfeitDeposit
                        ? "Hủy đơn (mất cọc — hàng trả kho): " + reason
                        : "Hủy đơn: " + reason;
        addEvent(order, "cancelled", eventDesc, actor);
        salesOrderRepository.save(order);
        emitOrderUpdated(order);
        if (customerOrderNotifier != null) {
            String code = order.getCode() == null ? "" : order.getCode();
            customerOrderNotifier.notify(
                    order,
                    "order-cancelled",
                    "Đơn hàng đã hủy",
                    "Đơn #" + code + " đã được hủy" + (reason == null || reason.isBlank() ? "." : ": " + reason));
        }
    }

    private void assertReadyForPreparing(SalesOrder order) {
        // COD: thu khi giao — cho chuẩn bị khi đã giữ đủ hàng, chưa cần paid.
        if (!CollectOnDelivery.matches(order) && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict("Chỉ chuẩn bị khi đã thanh toán đủ");
        }
        if (order.getAllocationStatus() != AllocationStatus.FULL) {
            throw ApiException.conflict("Chưa phân bổ đủ hàng — không thể chuẩn bị");
        }
    }

    /**
     * State machine bước kế tiếp cho FE. {@link OrderState#PREPARING}: prepaid cần
     * {@code PAID}+{@code FULL}; COD chỉ cần {@code FULL}.
     * Package-private: {@link OrderDetailAssembler} tái sử dụng.
     */
    static List<OrderState> allowedNextStates(SalesOrder order) {
        if (order.isOverLimit() && order.getApprovedBy() == null) {
            return List.of();
        }
        // Đơn đặt trước chờ cọc: không chuyển tay — chờ thu cọc.
        if (order.isPreorder()
                && order.getState() == OrderState.PENDING
                && order.getPaymentStatus() == PaymentStatus.UNPAID) {
            return List.of();
        }
        List<OrderState> raw = MANUAL_NEXT.getOrDefault(order.getState(), List.of());
        if (raw.isEmpty()) {
            return List.of();
        }
        List<OrderState> next = new ArrayList<>(raw.size());
        for (OrderState state : raw) {
            if (state == OrderState.PREPARING) {
                boolean allocationOk = order.getAllocationStatus() == AllocationStatus.FULL;
                boolean paymentOk = CollectOnDelivery.matches(order)
                        || order.getPaymentStatus() == PaymentStatus.PAID;
                if (allocationOk && paymentOk) {
                    next.add(state);
                }
            } else {
                next.add(state);
            }
        }
        return List.copyOf(next);
    }

    /** Đơn sale mới không COD — thu đủ trước khi soạn/giao. */
    private static void rejectNewCod(PaymentMethod method) {
        if (method == PaymentMethod.COD) {
            throw ApiException.badRequest(
                    "Không hỗ trợ COD — thu đủ trước khi soạn/giao (tiền mặt hoặc chuyển khoản)");
        }
    }

    /** Sale nội bộ không tự nhập chiết khấu đơn. */
    private static void rejectStaffDiscount(BigDecimal discountTotal) {
        if (discountTotal != null && discountTotal.compareTo(ZERO) > 0) {
            throw ApiException.badRequest("Không hỗ trợ chiết khấu trên đơn sale");
        }
    }

    private void rejectCreditNet(PaymentMethod method) {
        if (method == PaymentMethod.CREDIT_NET) {
            throw ApiException.conflict("Không bán nợ — mọi đơn phải thanh toán đủ trước khi chuẩn bị");
        }
    }

    private Customer resolveCustomer(Long customerId) {
        if (customerId == null) {
            return null;
        }
        Customer customer = customerRepository
                .findById(customerId)
                .orElseThrow(() -> ApiException.badRequest("Vui lòng chọn khách hàng"));
        if (!customer.isActive()) {
            throw ApiException.conflict("Khách hàng đã bị khóa, không thể tạo đơn");
        }
        return customer;
    }

    /**
     * Khách có sẵn theo {@code customerId}, hoặc find-or-create B2C theo SĐT (nhập nhanh vãng lai).
     * Đơn staff sau bước này luôn có {@code customer} — không còn {@code customer_id} null.
     */
    private Customer resolveCustomerForOrder(OrderInputRequest request) {
        if (request.customerId() != null) {
            return resolveCustomer(request.customerId());
        }

        String phone = normalizeRequiredPhone(request.phone());
        String name = Strings.trimToNull(request.customerName());
        if (name == null) {
            name = "Khách vãng lai";
        }

        Customer existing = customerRepository
                .findFirstByPhoneAndAccountUserIsNullOrderByIdAsc(phone)
                .or(() -> customerRepository.findFirstByPhoneOrderByIdAsc(phone))
                .orElse(null);
        if (existing != null) {
            if (!existing.isActive()) {
                throw ApiException.conflict("Khách hàng đã bị khóa, không thể tạo đơn");
            }
            if (existing.getAccountUser() == null && !name.equals(existing.getName())) {
                existing.setName(name);
                return customerRepository.save(existing);
            }
            return existing;
        }

        Customer created = new Customer();
        created.setCode(nextB2cCustomerCode());
        created.setCustomerType(CustomerType.B2C);
        created.setName(name);
        created.setPhone(phone);
        created.setAccountUser(null);
        created.setCreditLimit(BigDecimal.ZERO);
        created.setNetDays((short) 0);
        created.setCurrentDebt(BigDecimal.ZERO);
        created.setActive(true);
        return customerRepository.save(created);
    }

    private CustomerAddress resolveShipAddress(
            Customer customer, OrderInputRequest request, FulfillmentMethod fulfillment) {
        boolean needsAddress = fulfillment != FulfillmentMethod.PICKUP;

        CustomerAddress address = null;
        if (request.shipAddressId() != null) {
            address = customerAddressRepository
                    .findByIdAndCustomerId(request.shipAddressId(), customer.getId())
                    .orElseThrow(() -> ApiException.badRequest("Địa chỉ giao hàng không hợp lệ"));
        } else {
            ShipAddressInput input = request.shipAddress();
            if (input != null) {
                String line1 = Strings.trimToNull(input.line1());
                if (line1 == null) {
                    throw ApiException.badRequest("Địa chỉ là bắt buộc");
                }
                String recipient = Strings.trimToNull(input.recipientName());
                if (recipient == null) {
                    recipient = customer.getName();
                }
                String phone = Strings.trimToNull(input.phone());
                if (phone == null) {
                    phone = customer.getPhone();
                }
                String province = Strings.trimToNull(input.province());
                AddressResponse created = customerAddressService.create(
                        customer.getId(),
                        new AddressRequest(
                                AddressKind.SHIPPING,
                                recipient,
                                phone,
                                line1,
                                Strings.trimToNull(input.ward()),
                                Strings.trimToNull(input.district()),
                                province,
                                input.latitude(),
                                input.longitude(),
                                input.distanceKm(),
                                Boolean.TRUE));
                address = customerAddressRepository
                        .findByIdAndCustomerId(created.id(), customer.getId())
                        .orElseThrow(() -> ApiException.badRequest("Địa chỉ giao hàng không hợp lệ"));
            }
        }

        if (needsAddress) {
            if (address == null) {
                throw ApiException.badRequest("Vui lòng nhập địa chỉ giao hàng");
            }
            requireDeliveryRecipient(address);
        }
        return address;
    }

    /** Giao tận nơi: bắt buộc tên + SĐT VN (10 số, bắt đầu 0). */
    private static void requireDeliveryRecipient(CustomerAddress address) {
        String name = Strings.trimToNull(address.getRecipientName());
        String phone = Strings.trimToNull(address.getPhone());
        if (name == null) {
            throw ApiException.badRequest("Giao tận nơi cần tên người nhận");
        }
        if (phone == null || !VN_PHONE.matcher(phone).matches()) {
            throw ApiException.badRequest("Số điện thoại người nhận phải gồm 10 số và bắt đầu bằng 0");
        }
    }

    private ResolvedShipping resolveShipping(
            FulfillmentMethod fulfillment,
            CustomerAddress shipAddress,
            BigDecimal subtotal,
            BigDecimal requestedFee,
            String overrideReason) {
        if (fulfillment == null || fulfillment == FulfillmentMethod.PICKUP) {
            return new ResolvedShipping(ZERO, null, null);
        }
        // Ưu tiên tọa độ (Goong) để khớp form Sale / ngưỡng nhà xe ~30 km.
        ShippingQuoteResponse quote;
        if (shipAddress != null
                && shipAddress.getLatitude() != null
                && shipAddress.getLongitude() != null) {
            quote = shippingFeeService.quoteForPoint(
                    shipAddress.getLatitude(),
                    shipAddress.getLongitude(),
                    subtotal,
                    shipAddress.getDistanceKm());
        } else {
            quote = shippingFeeService.quote(
                    shipAddress == null ? null : shipAddress.getDistanceKm(),
                    true,
                    subtotal);
        }
        if (!quote.allowed()) {
            throw ApiException.badRequest(
                    quote.blockReason() != null
                            ? quote.blockReason()
                            : "Không thể giao tận nơi tới địa chỉ này");
        }
        // Giao xa (nhà xe): Sale nhập cước — không cần lý do ghi đè.
        if (quote.requiresManualQuote()) {
            if (requestedFee == null) {
                throw ApiException.badRequest("Đơn giao xa cần nhập phí giao hàng");
            }
            if (requestedFee.compareTo(ZERO) < 0) {
                throw ApiException.badRequest("Phí giao hàng phải từ 0 ₫");
            }
            return new ResolvedShipping(moneyOrZero(requestedFee), quote, null);
        }
        // Trong vùng shop: chỉ nhận phí FE khi có lý do ghi đè; không → dùng quote.
        String reason = Strings.trimToNull(overrideReason);
        if (reason != null && requestedFee != null) {
            return new ResolvedShipping(moneyOrZero(requestedFee), quote, reason);
        }
        return new ResolvedShipping(quote.fee(), quote, null);
    }

    private static void applyShippingToOrder(
            SalesOrder order, CustomerAddress shipAddress, ResolvedShipping shipping) {
        if (shipping.quote() == null && shipping.fee().signum() == 0 && shipAddress == null) {
            ShippingSnapshots.applyOrderPickup(order);
            return;
        }
        ShippingSnapshots.applyOrderDelivery(
                order, shipAddress, shipping.quote(), shipping.fee(), shipping.overrideReason());
    }

    private record ResolvedShipping(BigDecimal fee, ShippingQuoteResponse quote, String overrideReason) {}

    private String nextB2cCustomerCode() {
        String prefix = CustomerCodeGenerator.prefixFor(CustomerType.B2C);
        return CustomerCodeGenerator.nextCode(CustomerType.B2C, customerRepository.findCodesByPrefix(prefix));
    }

    /** Ghép địa chỉ giao cho biên lai (line1 · ward · province). */
    private static String formatShipAddressText(CustomerAddress addr) {
        if (addr == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        String line1 = Strings.trimToNull(addr.getLine1());
        if (line1 != null) {
            sb.append(line1);
        }
        String ward = Strings.trimToNull(addr.getWard());
        if (ward != null) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(ward);
        }
        String province = Strings.trimToNull(addr.getProvince());
        if (province != null) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append(province);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static String normalizeRequiredPhone(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            throw ApiException.badRequest("Số điện thoại khách là bắt buộc");
        }
        String digits = value.replaceAll("[\\s.-]", "");
        if (digits.startsWith("+84")) {
            digits = "0" + digits.substring(3);
        } else if (digits.startsWith("84") && digits.length() == 11) {
            digits = "0" + digits.substring(2);
        }
        if (!VN_PHONE.matcher(digits).matches()) {
            throw ApiException.badRequest("Số điện thoại không hợp lệ");
        }
        return digits;
    }

    private static String resolveCustomerName(Customer customer, String requestedName) {
        if (customer != null) {
            return customer.getName();
        }
        String walkIn = Strings.trimToNull(requestedName);
        return walkIn != null ? walkIn : "Khách vãng lai";
    }

    private AppUser requireActor(Long actorId) {
        if (actorId == null) {
            throw ApiException.forbidden("Cần đăng nhập");
        }
        return userRepository
                .findById(actorId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));
    }

    /** Public hook: tạo đơn từ yêu cầu khả thi — cho phép outstanding_qty phần thiếu. */
    @Transactional
    public OrderDetailResponse createFromRequest(OrderInputRequest request, Long actorId) {
        return create(request, actorId, true);
    }

    /**
     * Chuyển báo giá đã chốt → đơn: giữ snapshot giá báo giá ({@link PriceBasis#QUOTE}).
     * Kiểm tra tồn như tạo đơn nội bộ; credit check theo phương thức thanh toán mặc định.
     */
    @Transactional
    public OrderDetailResponse createFromQuote(Long quoteId, Long actorId) {
        Quote quote = quoteRepository
                .findWithDetailsById(quoteId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy báo giá"));
        if (quote.getStatus() != QuoteStatus.APPROVED) {
            throw ApiException.conflict("Chỉ báo giá đã chốt mới chuyển được thành đơn");
        }
        if (salesOrderRepository.findFirstBySourceQuote_Id(quote.getId()).isPresent()) {
            throw ApiException.conflict("Báo giá này đã có đơn hàng");
        }

        Customer customer = quote.getCustomer();
        if (customer == null) {
            throw ApiException.badRequest("Báo giá thiếu khách hàng");
        }
        if (!customer.isActive()) {
            throw ApiException.conflict("Khách hàng đã bị khóa, không thể tạo đơn");
        }
        if (quote.getLines().isEmpty()) {
            throw ApiException.badRequest("Báo giá không có dòng hàng");
        }

        // Đủ hàng → PayOS full. Thiếu hàng hoặc đơn lớn → đặt trước (cọc → hold phần có + LSX phần thiếu).
        int maxLineQtyKhay = quote.getLines().stream().mapToInt(QuoteLine::getQtyKhay).max().orElse(0);
        boolean largeOrder = depositPolicy.isLargeOrder(maxLineQtyKhay, quote.getTotal());
        OrderType orderType = OrderType.RETAIL;

        CustomerAddress shipAddress = customerAddressRepository
                .findByCustomerIdOrderByDefaultAddressDescIdAsc(customer.getId())
                .stream()
                .findFirst()
                .orElse(null);
        // Một cách giao tận nơi — không còn auto PARTNER ngoài bán kính.
        FulfillmentMethod fulfillment =
                shipAddress == null ? FulfillmentMethod.PICKUP : FulfillmentMethod.SHOP_DELIVERY;

        List<PricingLineInput> pricingLines = quote.getLines().stream()
                .map(line -> new PricingLineInput(
                        line.getVariant().getId(), line.getUnit(), line.getQty(), line.getUnitPrice()))
                .toList();
        // Resolve với PAYOS để lấy tồn khả dụng; cả full pay và cọc đều thu qua PayOS.
        PricingResultResponse priced = pricingService.resolve(new PricingRequest(
                customer.getId(), PaymentMethod.PAYOS.code(), ZERO, ZERO, pricingLines));
        boolean shortage = hasStockShortage(priced);
        boolean preorder = largeOrder || shortage;
        PaymentMethod paymentMethod = PaymentMethod.PAYOS;

        if (!preorder) {
            assertSufficientStock(priced);
        }

        ResolvedShipping shipping = resolveShipping(fulfillment, shipAddress, quote.getSubtotal(), null, null);
        BigDecimal orderTotal = quote.getSubtotal().add(shipping.fee()).setScale(2, RoundingMode.HALF_UP);

        AppUser placedBy = actorId == null
                ? null
                : userRepository
                        .findById(actorId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));

        Instant now = Instant.now(clock);
        Instant holdExpires = now.plusSeconds(appConfigService.paymentHoldMinutes() * 60L);
        SalesOrder order = new SalesOrder();
        order.setCode(businessCodeService.nextSalesOrderCode());
        order.setCustomer(customer);
        order.setCustomerName(customer.getName());
        order.setOrderType(orderType);
        order.setChannel(SaleChannel.PHONE);
        order.setSourceQuote(quote);
        order.setPaymentMethod(paymentMethod);
        order.setPaymentTermDays((short) 0);
        order.setPaymentStatus(PaymentStatus.WAITING);
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setFulfillmentMethod(fulfillment);
        order.setShipAddress(shipAddress);
        order.setState(OrderState.PENDING);
        order.setSubtotal(quote.getSubtotal());
        order.setDiscountTotal(ZERO);
        applyShippingToOrder(order, shipAddress, shipping);
        order.setTotal(orderTotal);
        order.setOverLimit(false);
        order.setOverLimitAmount(ZERO);
        order.setPlacedBy(placedBy);
        order.setPlacedAt(now);
        order.setNote("Từ báo giá " + quote.getCode());
        order.setPaidAmount(ZERO);

        if (preorder) {
            BigDecimal depositPct = depositPolicy.resolveDepositPercent(null);
            BigDecimal depositAmt = depositPolicy.calculateDepositAmount(quote.getTotal(), depositPct);
            order.setPreorder(true);
            order.setDepositPercent(depositPct);
            order.setDepositAmount(depositAmt);
            order.setDepositDueAt(depositPolicy.depositDueAt(now));
            order.setNote(
                    shortage
                            ? "Đặt trước (thiếu hàng, cọc) từ báo giá " + quote.getCode()
                            : "Đặt trước (đơn lớn, cọc) từ báo giá " + quote.getCode());
        }

        for (QuoteLine line : quote.getLines()) {
            SalesOrderLine row = new SalesOrderLine();
            row.setVariant(line.getVariant());
            row.setUnit(line.getUnit());
            row.setQty(line.getQty());
            row.setQtyKhay(line.getQtyKhay());
            row.setUnitPrice(line.getUnitPrice());
            row.setDiscountPct(ZERO);
            row.setLineTotal(line.getLineTotal());
            row.setPriceBasis(PriceBasis.QUOTE);
            row.setOutstandingQty(0);
            order.addLine(row);
        }

        salesOrderRepository.save(order);
        addEvent(
                order,
                "created",
                preorder
                        ? "Tạo đơn đặt trước từ báo giá " + quote.getCode()
                                + (shortage ? " (thiếu hàng)" : " (đơn lớn)")
                                + " — chờ cọc " + order.getDepositAmount().toPlainString() + " ₫"
                        : "Tạo đơn từ báo giá " + quote.getCode() + " — chờ thanh toán PayOS",
                placedBy);

        SalesRequest linked = quote.getRequest();
        if (linked != null
                && linked.getStatus() != RequestStatus.REJECTED
                && linked.getStatus() != RequestStatus.CLOSED) {
            linked.setStatus(RequestStatus.ORDERED);
            linked.setOrderCode(order.getCode());
        }

        if (preorder) {
            // Chờ cọc — chưa giữ hàng; sau cọc → hold phần có + LSX phần thiếu.
            payosLinkService.createDepositLink(order);
        } else if (order.isOverLimit()) {
            createOverLimitApproval(order, customer, placedBy);
            addEvent(order, "approval", "Đơn vượt hạn mức, chờ Chủ cửa hàng duyệt", placedBy);
        } else {
            // Giống checkout: giữ PENDING + hold FEFO + link PayOS (không CONFIRMED trước khi trả).
            Long holdActorId = placedBy == null ? null : placedBy.getId();
            int held = orderAllocationService.holdForOrder(order, holdActorId, false);
            SalesOrder fresh = salesOrderRepository
                    .findWithDetailsById(order.getId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn"));
            if (fresh.getHoldExpiresAt() == null) {
                fresh.setHoldExpiresAt(holdExpires);
            }
            salesOrderRepository.save(fresh);
            addEvent(
                    fresh,
                    "held",
                    "Giữ " + held + " khay (FEFO) — chờ PayOS từ báo giá " + quote.getCode(),
                    placedBy);
            payosLinkService.createForCheckout(fresh, customer, fresh.getHoldExpiresAt());
        }
        notifyCustomerOrderCreatedByStaff(order, placedBy);

        Map<String, Object> auditDetail = new HashMap<>();
        auditDetail.put("total", order.getTotal());
        auditDetail.put("sourceQuoteId", quote.getId());
        auditDetail.put("preorder", preorder);
        auditDetail.put("stockShortage", shortage);
        auditDetail.put("largeOrder", largeOrder);
        if (preorder) {
            auditDetail.put("depositAmount", order.getDepositAmount());
        }
        auditLogService.record(actorId, "create", "sales_order", order.getId(), auditDetail);
        emitOrderUpdated(order);

        return getDetail(order.getId());
    }

    /**
     * Portal khách: chuông khi nhân viên tạo đơn hộ (khách đã có tài khoản, không tự đặt trên hệ thống).
     * Bỏ qua nếu không có tài khoản portal, tài khoản khóa, hoặc chính khách tự đặt.
     */
    private void notifyCustomerOrderCreatedByStaff(SalesOrder order, AppUser placedBy) {
        Customer customer = order.getCustomer();
        if (customer == null || customer.getId() == null) {
            return;
        }
        Customer withAccount = customerRepository.findWithAccountById(customer.getId()).orElse(customer);
        AppUser account = withAccount.getAccountUser();
        if (account == null || !account.isActive()) {
            return;
        }
        if (placedBy != null
                && account.getId() != null
                && account.getId().equals(placedBy.getId())) {
            return;
        }
        String code = order.getCode() == null ? "" : order.getCode();
        String total = order.getTotal() == null ? "" : order.getTotal().stripTrailingZeros().toPlainString();
        String body = "Nhân viên đã tạo đơn #"
                + code
                + " giúp bạn"
                + (total.isBlank() ? "" : " · tổng " + total + "đ")
                + ".";
        String link = code.isBlank() ? "/don-hang" : "/don-hang/" + code;
        notificationService.notifyUser(account, "order-confirmed", "Đơn hàng mới được tạo giúp bạn", body, link);
    }

    /** Hủy đơn: RELEASE hold nếu còn. */
    @Transactional
    public void releaseHoldsOnCancel(SalesOrder order, Long actorId) {
        orderAllocationService.releaseForOrder(order, actorId, "Huỷ đơn — giải phóng hold");
    }

    private void chargeDebt(SalesOrder order) {
        Customer customer = order.getCustomer();
        BigDecimal amount = order.getTotal();
        customer.setCurrentDebt(customer.getCurrentDebt().add(amount));

        CustomerDebtLedger entry = new CustomerDebtLedger();
        entry.setCustomer(customer);
        entry.setOrder(order);
        entry.setEntryType(DebtEntryType.CHARGE);
        entry.setAmount(amount);
        entry.setBalanceAfter(customer.getCurrentDebt());
        entry.setDueDate(LocalDate.now(clock).plusDays(order.getPaymentTermDays()));
        entry.setNote("Đơn " + order.getCode());
        customerDebtLedgerRepository.save(entry);
    }

    private void reverseDebtCharge(SalesOrder order, String note) {
        Customer customer = order.getCustomer();
        BigDecimal amount = order.getTotal().negate();
        customer.setCurrentDebt(customer.getCurrentDebt().add(amount));

        CustomerDebtLedger entry = new CustomerDebtLedger();
        entry.setCustomer(customer);
        entry.setOrder(order);
        entry.setEntryType(DebtEntryType.ADJUST);
        entry.setAmount(amount);
        entry.setBalanceAfter(customer.getCurrentDebt());
        entry.setNote(note);
        customerDebtLedgerRepository.save(entry);
    }

    private void createOverLimitApproval(SalesOrder order, Customer customer, AppUser requestedBy) {
        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.OVER_LIMIT_ORDER);
        task.setRefType(REF_TYPE);
        task.setRefId(order.getId());
        task.setTitle(String.format(
                Locale.ROOT,
                "Đơn %s của %s vượt hạn mức %s ₫",
                order.getCode(),
                customer.getName(),
                order.getOverLimitAmount().toPlainString()));
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requestedBy);
        approvalTaskRepository.save(task);
        notifyOwnersApproval(task.getTitle());
    }

    private void addEvent(SalesOrder order, String eventType, String description, AppUser actor) {
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(eventType);
        event.setDescription(description);
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
    }

    private boolean requiresPriceApproval(PricingResultResponse priced, BigDecimal discountTotal) {
        BigDecimal subtotal = priced.subtotal() == null ? ZERO : priced.subtotal();
        if (subtotal.compareTo(ZERO) > 0 && discountTotal.compareTo(ZERO) > 0) {
            BigDecimal pct = discountTotal
                    .multiply(BigDecimal.valueOf(100))
                    .divide(subtotal, 2, RoundingMode.HALF_UP);
            if (pct.compareTo(BigDecimal.valueOf(appConfigService.orderDiscountApprovePct())) > 0) {
                return true;
            }
        }
        return priced.lines().stream().anyMatch(line -> line.priceBasis() == PriceBasis.MANUAL);
    }

    private void createPriceOverrideApproval(
            SalesOrder order, AppUser requestedBy, PricingResultResponse priced, BigDecimal discountTotal) {
        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.ORDER_PRICE_OVERRIDE);
        task.setRefType(REF_TYPE);
        task.setRefId(order.getId());
        task.setTitle("Duyệt giảm giá / giá tay đơn " + order.getCode());
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requestedBy);
        task.setNote(priceOverrideApprovalNote(priced, discountTotal));
        approvalTaskRepository.save(task);
        addEvent(order, "awaiting_price_approval", "Chờ Chủ duyệt giảm giá / giá tay", requestedBy);
        salesOrderRepository.save(order);
        notifyOwnersApproval(task.getTitle());
    }

    private void notifyOwnersApproval(String title) {
        if (ownerNotifier == null) {
            return;
        }
        ownerNotifier.notifyOwners(
                "approval",
                "Có việc chờ duyệt",
                title == null || title.isBlank() ? "Mở danh sách phê duyệt để xử lý." : title,
                "/approvals");
    }

    private void notifyCustomerLifecycle(SalesOrder order, OrderState state) {
        if (customerOrderNotifier == null || order == null || state == null) {
            return;
        }
        String code = order.getCode() == null ? "" : order.getCode();
        switch (state) {
            case CONFIRMED -> customerOrderNotifier.notify(
                    order,
                    "order-confirmed",
                    "Đơn hàng đã xác nhận",
                    "Đơn #" + code + " đã được xác nhận. Cửa hàng sẽ chuẩn bị hàng.");
            case PREPARING -> customerOrderNotifier.notify(
                    order,
                    "order-preparing",
                    "Đang chuẩn bị hàng",
                    "Đơn #" + code + " đang được chuẩn bị.");
            case TO_SHIP -> customerOrderNotifier.notify(
                    order,
                    "order-to-ship",
                    "Hàng sẵn sàng giao",
                    "Đơn #" + code + " đã sẵn sàng, chờ giao hoặc nhận tại cửa hàng.");
            case COMPLETED -> customerOrderNotifier.notify(
                    order,
                    "order-completed",
                    "Đơn hàng hoàn tất",
                    "Đơn #" + code + " đã hoàn tất. Cảm ơn bạn!");
            default -> {
            }
        }
    }

    /** Ghi chú phê duyệt dễ đọc (không dùng key=value kỹ thuật). */
    private String priceOverrideApprovalNote(PricingResultResponse priced, BigDecimal discountTotal) {
        BigDecimal subtotal = priced.subtotal() == null ? ZERO : priced.subtotal();
        int thresholdPct = appConfigService.orderDiscountApprovePct();
        long manualLines =
                priced.lines().stream().filter(line -> line.priceBasis() == PriceBasis.MANUAL).count();
        StringBuilder note = new StringBuilder();
        if (discountTotal != null && discountTotal.signum() > 0 && subtotal.signum() > 0) {
            BigDecimal pct = discountTotal
                    .multiply(BigDecimal.valueOf(100))
                    .divide(subtotal, 1, RoundingMode.HALF_UP);
            note.append("Giảm ")
                    .append(moneyVn(discountTotal))
                    .append(" trên tạm tính ")
                    .append(moneyVn(subtotal))
                    .append(" (")
                    .append(pct.stripTrailingZeros().toPlainString())
                    .append("% — vượt ngưỡng ")
                    .append(thresholdPct)
                    .append("%)");
        } else if (discountTotal != null && discountTotal.signum() > 0) {
            note.append("Giảm ").append(moneyVn(discountTotal));
        }
        if (manualLines > 0) {
            if (!note.isEmpty()) {
                note.append(". ");
            }
            note.append("Có ").append(manualLines).append(" dòng giá nhập tay");
        }
        return note.isEmpty() ? "Cần duyệt giảm giá / giá tay" : note.toString();
    }

    private static String moneyVn(BigDecimal value) {
        NumberFormat fmt = NumberFormat.getInstance(Locale.forLanguageTag("vi-VN"));
        fmt.setMaximumFractionDigits(0);
        fmt.setMinimumFractionDigits(0);
        return fmt.format(value.setScale(0, RoundingMode.HALF_UP)) + " đ";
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

    private static OrderState parseState(String raw) {
        try {
            return OrderState.fromCode(Strings.trimToNull(raw));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static OrderType parseOrderType(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return OrderType.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static PaymentStatus parsePaymentStatus(String raw) {
        try {
            return PaymentStatus.fromCode(Strings.trimToNull(raw));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static SaleChannel parseChannel(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return SaleChannel.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static AllocationStatus parseAllocationStatus(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return AllocationStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Trạng thái phân bổ không hợp lệ: " + raw);
        }
    }

    private static FulfillmentMethod parseFulfillmentMethod(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return FulfillmentMethod.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static OrderListGroup parseGroup(String raw) {
        try {
            return OrderListGroup.fromCode(Strings.trimToNull(raw));
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static LocalDate parseDate(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (Exception ex) {
            throw ApiException.badRequest("Ngày không hợp lệ: " + raw);
        }
    }

    private static BigDecimal moneyOrZero(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Thiếu tồn khả dụng so với số khay cần (gộp theo variant) — dùng để chọn nhánh đặt trước/cọc.
     */
    static boolean hasStockShortage(PricingResultResponse priced) {
        if (priced == null || priced.lines() == null || priced.lines().isEmpty()) {
            return false;
        }
        Map<Long, Integer> neededByVariant = new LinkedHashMap<>();
        Map<Long, Long> availableByVariant = new LinkedHashMap<>();
        for (PricedLineResponse line : priced.lines()) {
            neededByVariant.merge(line.variantId(), line.qtyKhay(), Integer::sum);
            availableByVariant.putIfAbsent(line.variantId(), line.available());
        }
        for (Map.Entry<Long, Integer> entry : neededByVariant.entrySet()) {
            long available = availableByVariant.getOrDefault(entry.getKey(), 0L);
            if (entry.getValue() > available) {
                return true;
            }
        }
        return false;
    }

    /**
     * Chặn tạo đơn Sales nội bộ khi bất kỳ variant nào vượt tồn khả dụng (gộp theo variant).
     */
    private void assertSufficientStock(PricingResultResponse priced) {
        Map<Long, Integer> neededByVariant = new LinkedHashMap<>();
        Map<Long, Long> availableByVariant = new LinkedHashMap<>();
        for (PricedLineResponse line : priced.lines()) {
            neededByVariant.merge(line.variantId(), line.qtyKhay(), Integer::sum);
            availableByVariant.putIfAbsent(line.variantId(), line.available());
        }

        List<String> shortages = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : neededByVariant.entrySet()) {
            long available = availableByVariant.getOrDefault(entry.getKey(), 0L);
            if (entry.getValue() <= available) {
                continue;
            }
            ProductVariant variant = productVariantRepository.findById(entry.getKey()).orElse(null);
            String label = variant == null
                    ? ("#" + entry.getKey())
                    : variant.getProduct().getName() + " · " + variant.getPackLabel();
            shortages.add(label + " chỉ còn " + available + " khay (cần " + entry.getValue() + ")");
        }
        if (!shortages.isEmpty()) {
            throw ApiException.conflict("Một số sản phẩm không đủ hàng: " + String.join("; ", shortages));
        }
    }
}
