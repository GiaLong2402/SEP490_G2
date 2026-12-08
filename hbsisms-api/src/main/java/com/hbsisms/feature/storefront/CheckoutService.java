package com.hbsisms.feature.storefront;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.customer.pricing.PriceResolver;
import com.hbsisms.feature.customer.pricing.ResolvedPrice;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosLinkService;
import com.hbsisms.feature.sales.AllocationStatus;
import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryTimeWindows;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.DepositPolicy;
import com.hbsisms.feature.sales.FulfillmentMethod;
import com.hbsisms.feature.sales.OrderAllocationService;
import com.hbsisms.feature.sales.OrderEvent;
import com.hbsisms.feature.sales.OrderEventRepository;
import com.hbsisms.feature.sales.OrderState;
import com.hbsisms.feature.sales.OrderType;
import com.hbsisms.feature.sales.SaleChannel;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesOrderLine;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.sales.SalesOrderService;
import com.hbsisms.feature.sales.SellUnit;
import com.hbsisms.feature.sales.ShippingFeeService;
import com.hbsisms.feature.sales.ShippingSnapshots;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.storefront.dto.CheckoutLineRequest;
import com.hbsisms.feature.storefront.dto.CheckoutPaymentResponse;
import com.hbsisms.feature.storefront.dto.CheckoutRequest;
import com.hbsisms.feature.storefront.dto.CheckoutResponse;
import com.hbsisms.feature.storefront.dto.ShortageItem;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Inter 2 #27 — B2C checkout: stock check, ONLINE_B2C order, FEFO hold; PayOS link via #33. */
@Service
public class CheckoutService {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    private final CheckoutIdempotencyRepository idempotencyRepository;
    private final CustomerAddressRepository customerAddressRepository;
    private final ProductVariantRepository productVariantRepository;
    private final StockRepository stockRepository;
    private final PriceResolver priceResolver;
    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;
    private final DeliveryRepository deliveryRepository;
    private final OrderAllocationService orderAllocationService;
    private final PaymentRepository paymentRepository;
    private final SalesOrderService salesOrderService;
    private final CartService cartService;
    private final UserRepository userRepository;
    private final AppConfigService appConfigService;
    private final ShippingFeeService shippingFeeService;
    private final PayosLinkService payosLinkService;
    private final BusinessCodeService businessCodeService;
    private final DepositPolicy depositPolicy;
    private final Clock clock;
    private final EntityManager entityManager;
    private RealtimeEventService realtimeEvents;
    private StaffNotifier staffNotifier;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired
    void setStaffNotifier(StaffNotifier staffNotifier) {
        this.staffNotifier = staffNotifier;
    }

    public CheckoutService(
            CheckoutIdempotencyRepository idempotencyRepository,
            CustomerAddressRepository customerAddressRepository,
            ProductVariantRepository productVariantRepository,
            StockRepository stockRepository,
            PriceResolver priceResolver,
            SalesOrderRepository salesOrderRepository,
            OrderEventRepository orderEventRepository,
            DeliveryRepository deliveryRepository,
            OrderAllocationService orderAllocationService,
            PaymentRepository paymentRepository,
            SalesOrderService salesOrderService,
            CartService cartService,
            UserRepository userRepository,
            AppConfigService appConfigService,
            ShippingFeeService shippingFeeService,
            PayosLinkService payosLinkService,
            BusinessCodeService businessCodeService,
            DepositPolicy depositPolicy,
            Clock clock,
            EntityManager entityManager) {
        this.idempotencyRepository = idempotencyRepository;
        this.customerAddressRepository = customerAddressRepository;
        this.productVariantRepository = productVariantRepository;
        this.stockRepository = stockRepository;
        this.priceResolver = priceResolver;
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
        this.deliveryRepository = deliveryRepository;
        this.orderAllocationService = orderAllocationService;
        this.paymentRepository = paymentRepository;
        this.salesOrderService = salesOrderService;
        this.cartService = cartService;
        this.userRepository = userRepository;
        this.appConfigService = appConfigService;
        this.shippingFeeService = shippingFeeService;
        this.payosLinkService = payosLinkService;
        this.businessCodeService = businessCodeService;
        this.depositPolicy = depositPolicy;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    @Transactional
    public CheckoutResponse checkout(
            Long userId, Customer customer, String idempotencyKey, CheckoutRequest request, String cartSessionRaw) {
        String key = Strings.trimToNull(idempotencyKey);
        if (key == null) {
            throw ApiException.badRequest("Thiếu header Idempotency-Key");
        }
        if (key.length() > 100) {
            throw ApiException.badRequest("Idempotency-Key tối đa 100 ký tự");
        }

        CheckoutIdempotency existing = idempotencyRepository.findByUserIdAndIdemKey(userId, key).orElse(null);
        if (existing != null) {
            return buildResponse(existing.getOrderId());
        }

        validateRequest(customer, request);

        LocalDate today = LocalDate.now(clock);
        List<ShortageItem> shortages = new ArrayList<>();
        List<PreparedLine> prepared = new ArrayList<>();
        BigDecimal subtotal = ZERO;

        for (CheckoutLineRequest line : request.lines()) {
            ProductVariant variant = requireSellableVariant(line.variantId());
            int qty = line.qtyKhay();
            long available = stockRepository.sumAvailableByVariantExcludingExpired(variant.getId(), today);
            if (available < qty) {
                shortages.add(new ShortageItem(variant.getId(), qty, (int) Math.max(0, available)));
                continue;
            }
            ResolvedPrice priced = priceResolver.resolve(customer.getId(), variant.getId(), qty);
            BigDecimal lineTotal = priced.unitPrice().multiply(BigDecimal.valueOf(qty));
            subtotal = subtotal.add(lineTotal);
            prepared.add(new PreparedLine(variant, qty, priced, lineTotal));
        }

        if (!shortages.isEmpty()) {
            throw ApiException.conflict("Một số sản phẩm không đủ hàng", shortages);
        }

        FulfillmentMethod fulfillment = request.fulfillmentMethod().normalized();
        CustomerAddress shipAddress = null;
        ShippingQuoteResponse shippingQuote = null;
        BigDecimal shippingFee = ZERO;
        boolean requiresManualShippingQuote = false;
        if (fulfillment == FulfillmentMethod.SHOP_DELIVERY) {
            shipAddress = customerAddressRepository
                    .findByIdAndCustomerId(request.shipAddressId(), customer.getId())
                    .orElseThrow(() -> ApiException.badRequest("Địa chỉ giao hàng không hợp lệ"));
            requireDeliveryRecipient(shipAddress);
            shippingQuote = shippingFeeService.quote(shipAddress.getDistanceKm(), true, subtotal);
            if (!shippingQuote.allowed()) {
                throw ApiException.badRequest(
                        shippingQuote.blockReason() != null
                                ? shippingQuote.blockReason()
                                : "Không thể giao tận nơi tới địa chỉ này");
            }
            shippingFee = shippingQuote.fee();
            requiresManualShippingQuote = shippingQuote.requiresManualQuote();
        }

        int maxLineQty = prepared.stream().mapToInt(PreparedLine::qtyKhay).max().orElse(0);
        BigDecimal totalPreview = subtotal.add(shippingFee);
        if (depositPolicy.isLargeOrder(maxLineQty, totalPreview)) {
            throw ApiException.conflict(
                    "Đơn vượt ngưỡng số lượng lớn — vui lòng gửi yêu cầu đặt trước (có cọc), không mua thẳng qua giỏ hàng");
        }

        Instant now = Instant.now(clock);
        int holdMinutes = appConfigService.paymentHoldMinutes();
        Instant holdExpires = now.plusSeconds(holdMinutes * 60L);

        AppUser placedBy = userRepository.findById(userId).orElse(null);

        SalesOrder order = new SalesOrder();
        order.setCode(businessCodeService.nextSalesOrderCode());
        order.setCustomer(customer);
        order.setOrderType(OrderType.ONLINE_B2C);
        order.setChannel(SaleChannel.WEB);
        order.setPaymentMethod(PaymentMethod.PAYOS);
        order.setPaymentTermDays((short) 0);
        order.setPaymentStatus(requiresManualShippingQuote ? PaymentStatus.UNPAID : PaymentStatus.WAITING);
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setFulfillmentMethod(fulfillment);
        order.setShipAddress(shipAddress);
        order.setState(requiresManualShippingQuote
                ? OrderState.AWAITING_SHIPPING_QUOTE
                : OrderState.PENDING);
        order.setSubtotal(subtotal);
        order.setDiscountTotal(ZERO);
        if (fulfillment == FulfillmentMethod.PICKUP) {
            ShippingSnapshots.applyOrderPickup(order);
        } else {
            ShippingSnapshots.applyOrderDelivery(order, shipAddress, shippingQuote, shippingFee, null);
        }
        order.setTotal(subtotal.add(shippingFee));
        order.setOverLimit(false);
        order.setOverLimitAmount(ZERO);
        order.setPlacedBy(placedBy);
        order.setPlacedAt(now);
        order.setHoldExpiresAt(requiresManualShippingQuote ? null : holdExpires);
        order.setNote(Strings.trimToNull(request.note()));

        for (PreparedLine line : prepared) {
            SalesOrderLine row = new SalesOrderLine();
            row.setVariant(line.variant());
            row.setUnit(SellUnit.PACK);
            row.setQty(line.qtyKhay());
            row.setQtyKhay(line.qtyKhay());
            row.setUnitPrice(line.priced().unitPrice());
            row.setDiscountPct(ZERO);
            row.setLineTotal(line.lineTotal());
            row.setPriceBasis(line.priced().priceBasis());
            row.setOutstandingQty(0);
            order.addLine(row);
        }

        salesOrderRepository.save(order);
        addEvent(
                order,
                "created",
                requiresManualShippingQuote
                        ? "Tạo đơn online — chờ Sales báo cước nhà xe"
                        : "Tạo đơn online — chờ thanh toán PayOS",
                placedBy);

        if (!requiresManualShippingQuote) {
            Delivery delivery = new Delivery();
            delivery.setCode(businessCodeService.nextDeliveryCode());
            delivery.setOrder(order);
            delivery.setLegLabel("Trọn đơn");
            delivery.setScheduledDate(request.requestedDate());
            delivery.setTimeWindow(Strings.trimToNull(request.timeWindow()));
            delivery.setFulfillmentMethod(fulfillment);
            delivery.setAddress(shipAddress);
            if (shipAddress != null) {
                delivery.setInRadius(shipAddress.isInDeliveryRadius());
                delivery.setDistanceKm(
                        shippingQuote != null && shippingQuote.distanceKm() != null
                                ? shippingQuote.distanceKm()
                                : shipAddress.getDistanceKm());
            } else {
                delivery.setInRadius(true);
            }
            ShippingSnapshots.applyDelivery(delivery, order, shipAddress);
            delivery.setState(DeliveryState.READY);
            delivery.setItems(List.of());
            deliveryRepository.save(delivery);
        }

        if (!requiresManualShippingQuote) {
            orderAllocationService.holdForOrder(order, userId);
            // Ensure hold window matches payment hold config (allocation may also set it).
            if (order.getHoldExpiresAt() == null) {
                order.setHoldExpiresAt(holdExpires);
            }
            salesOrderRepository.save(order);
            payosLinkService.createForCheckout(order, customer, holdExpires);
        }

        clearCartQuietly(cartSessionRaw, customer);

        CheckoutIdempotency idem = new CheckoutIdempotency();
        idem.setUserId(userId);
        idem.setIdemKey(key);
        idem.setOrderId(order.getId());
        idempotencyRepository.save(idem);
        if (realtimeEvents != null) {
            realtimeEvents.orderUpdated(order);
        }
        if (staffNotifier != null) {
            String code = order.getCode() == null ? "" : order.getCode();
            staffNotifier.notifySalesOps(
                    "order-new",
                    requiresManualShippingQuote ? "Đơn chờ báo cước" : "Đơn online mới",
                    requiresManualShippingQuote
                            ? "Đơn #" + code + " giao nhà xe — cần báo cước cho khách."
                            : "Đơn #" + code + " từ website — chờ thanh toán PayOS.",
                    requiresManualShippingQuote
                            ? "/orders?state=awaiting_shipping_quote"
                            : "/orders?state=pending");
        }

        // OrderEvent @Immutable + entity vừa save → session lệch; clear trước khi join-fetch detail.
        Long orderId = order.getId();
        entityManager.flush();
        entityManager.clear();
        return buildResponse(orderId);
    }

    private CheckoutResponse buildResponse(Long orderId) {
        var orderDetail = salesOrderService.getDetail(orderId);
        Payment payment = paymentRepository.findByOrder_IdOrderByPaidAtAscIdAsc(orderId).stream()
                .filter(p -> p.getMethod() == PaymentMethod.PAYOS)
                .findFirst()
                .orElse(null);
        CheckoutPaymentResponse pay = payment == null
                ? null
                : payosLinkService.toCheckoutPayment(payment, orderDetail.holdExpiresAt());
        return new CheckoutResponse(orderDetail, pay);
    }

    private void validateRequest(Customer customer, CheckoutRequest request) {
        if (!customer.isActive()) {
            throw ApiException.conflict("Khách hàng đã bị khóa, không thể đặt hàng");
        }
        PaymentMethod method = request.paymentMethod() == null ? PaymentMethod.PAYOS : request.paymentMethod();
        if (method != PaymentMethod.PAYOS) {
            throw ApiException.badRequest("Checkout B2C hiện chỉ hỗ trợ PAYOS");
        }
        FulfillmentMethod fulfillment = request.fulfillmentMethod() == null
                ? null
                : request.fulfillmentMethod().normalized();
        if (fulfillment == FulfillmentMethod.SHOP_DELIVERY) {
            if (request.shipAddressId() == null) {
                throw ApiException.badRequest("Vui lòng chọn địa chỉ giao hàng");
            }
        } else if (fulfillment == FulfillmentMethod.PICKUP) {
            // shipAddressId ignored
        } else {
            throw ApiException.badRequest("Cách nhận hàng không hỗ trợ trên web khách");
        }
        // Lịch giao tùy chọn: khách web không chọn — nhân viên chốt sau trên Giao hàng.
        if (request.requestedDate() != null
                && request.requestedDate().isBefore(LocalDate.now(clock))) {
            throw ApiException.badRequest("Ngày nhận hàng không được trong quá khứ");
        }
        String window = Strings.trimToNull(request.timeWindow());
        if (window != null && !DeliveryTimeWindows.isValid(window)) {
            throw ApiException.badRequest("Khung giờ không hợp lệ");
        }
    }

    private static void requireDeliveryRecipient(CustomerAddress address) {
        String name = Strings.trimToNull(address.getRecipientName());
        String phone = Strings.trimToNull(address.getPhone());
        if (name == null) {
            throw ApiException.badRequest("Giao tận nơi cần tên người nhận");
        }
        if (phone == null || !phone.matches("^0\\d{9}$")) {
            throw ApiException.badRequest("Số điện thoại người nhận phải gồm 10 số và bắt đầu bằng 0");
        }
    }

    private ProductVariant requireSellableVariant(Long variantId) {
        ProductVariant variant = productVariantRepository
                .findWithProductById(variantId)
                .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));
        if (!variant.isActive()) {
            throw ApiException.badRequest("Quy cách không còn bán");
        }
        Product product = variant.getProduct();
        if (product == null || !product.isActive() || !product.isPublished()) {
            throw ApiException.badRequest("Sản phẩm chưa được đăng bán công khai");
        }
        return variant;
    }

    /** Đặt xong → làm trống giỏ của tài khoản + giỏ tạm của máy (nếu có). Không bao giờ chặn checkout. */
    private void clearCartQuietly(String cartSessionRaw, Customer customer) {
        UUID token = null;
        String raw = Strings.trimToNull(cartSessionRaw);
        if (raw != null) {
            try {
                token = UUID.fromString(raw);
            } catch (IllegalArgumentException ignored) {
                // session sai — bỏ qua
            }
        }
        cartService.emptyQuietly(token, customer);
    }

    private void addEvent(SalesOrder order, String eventType, String description, AppUser actor) {
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(eventType);
        event.setDescription(description);
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
    }

    private record PreparedLine(
            ProductVariant variant, int qtyKhay, ResolvedPrice priced, BigDecimal lineTotal) {}
}
