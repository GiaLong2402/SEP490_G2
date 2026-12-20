package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.inventory.LedgerEntryType;
import com.hbsisms.feature.inventory.Location;
import com.hbsisms.feature.inventory.LocationRepository;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockLedger;
import com.hbsisms.feature.inventory.StockLedgerRepository;
import com.hbsisms.feature.inventory.StockMutation;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.inventory.StockService;
import com.hbsisms.feature.payment.PayDirection;
import com.hbsisms.feature.payment.Payment;
import com.hbsisms.feature.payment.PaymentMethod;
import com.hbsisms.feature.payment.PaymentRepository;
import com.hbsisms.feature.payment.PaymentService;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.PayTxnStatus;
import com.hbsisms.feature.payment.dto.PaymentListItemResponse;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.sales.dto.RefundContextResponse;
import com.hbsisms.feature.sales.dto.ReturnInputRequest;
import com.hbsisms.feature.sales.dto.ReturnInspectDefaultsResponse;
import com.hbsisms.feature.sales.dto.ReturnInspectLine;
import com.hbsisms.feature.sales.dto.ReturnItemViewResponse;
import com.hbsisms.feature.sales.dto.ReturnLineInput;
import com.hbsisms.feature.sales.dto.ReturnListItemResponse;
import com.hbsisms.feature.sales.dto.ReturnableLineResponse;
import com.hbsisms.feature.sales.dto.ReturnableOrderResponse;
import com.hbsisms.feature.sales.dto.ShippingQuoteResponse;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inter 3 task #29–#31 — phiếu trả, nhận hàng (cộng tồn), hoàn tiền (ghi payment / giảm nợ).
 * Scope basic: không route khu hàng trả / QC đạt-không đạt.
 */
@Service
public class SalesReturnService {

    private static final String REF_TYPE = "sales_return";
    private static final Sort LIST_SORT = Sort.by(Sort.Direction.DESC, "createdAt");
    private static final Set<OrderState> RETURNABLE_STATES =
            EnumSet.of(OrderState.PARTIAL, OrderState.DELIVERED, OrderState.COMPLETED);
    private static final Map<ReturnStatus, Set<ReturnStatus>> STATUS_FLOW = new EnumMap<>(ReturnStatus.class);

    static {
        STATUS_FLOW.put(
                ReturnStatus.PENDING,
                EnumSet.of(ReturnStatus.RECEIVED, ReturnStatus.DISCARDED, ReturnStatus.REJECTED));
        STATUS_FLOW.put(ReturnStatus.RECEIVED, EnumSet.of(ReturnStatus.REFUNDED));
        STATUS_FLOW.put(ReturnStatus.DISCARDED, EnumSet.of(ReturnStatus.REFUNDED));
    }

    private final SalesReturnRepository salesReturnRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderLineRepository salesOrderLineRepository;
    private final DeliveryRepository deliveryRepository;
    private final ProductVariantRepository productVariantRepository;
    private final OrderEventRepository orderEventRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final StockService stockService;
    private final StockRepository stockRepository;
    private final StockLedgerRepository stockLedgerRepository;
    private final LocationRepository locationRepository;
    private final OrderAllocationService orderAllocationService;
    private final PaymentService paymentService;
    private final PaymentRepository paymentRepository;
    private final PayosLinkCanceller payosLinkCanceller;
    private final ShippingFeeService shippingFeeService;
    private final AppConfigService appConfigService;
    private final OwnerNotifier ownerNotifier;
    private final Clock clock;

    public SalesReturnService(
            SalesReturnRepository salesReturnRepository,
            SalesOrderRepository salesOrderRepository,
            SalesOrderLineRepository salesOrderLineRepository,
            DeliveryRepository deliveryRepository,
            ProductVariantRepository productVariantRepository,
            OrderEventRepository orderEventRepository,
            UserRepository userRepository,
            AuditLogService auditLogService,
            StockService stockService,
            StockRepository stockRepository,
            StockLedgerRepository stockLedgerRepository,
            LocationRepository locationRepository,
            OrderAllocationService orderAllocationService,
            PaymentService paymentService,
            PaymentRepository paymentRepository,
            PayosLinkCanceller payosLinkCanceller,
            ShippingFeeService shippingFeeService,
            AppConfigService appConfigService,
            OwnerNotifier ownerNotifier,
            Clock clock) {
        this.salesReturnRepository = salesReturnRepository;
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderLineRepository = salesOrderLineRepository;
        this.deliveryRepository = deliveryRepository;
        this.productVariantRepository = productVariantRepository;
        this.orderEventRepository = orderEventRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.stockService = stockService;
        this.stockRepository = stockRepository;
        this.stockLedgerRepository = stockLedgerRepository;
        this.locationRepository = locationRepository;
        this.orderAllocationService = orderAllocationService;
        this.paymentService = paymentService;
        this.paymentRepository = paymentRepository;
        this.payosLinkCanceller = payosLinkCanceller;
        this.shippingFeeService = shippingFeeService;
        this.appConfigService = appConfigService;
        this.ownerNotifier = ownerNotifier;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<ReturnListItemResponse> search(String q, String status, int page, int pageSize) {
        ReturnStatus parsed = parseStatus(status);
        return PageResponse.from(salesReturnRepository
                .findAll(ReturnSpecifications.search(q, parsed), PageRequests.of(page, pageSize, LIST_SORT))
                .map(this::toListItem));
    }

    /**
     * Gợi ý khi nhận hàng: lô/vị trí đã xuất (cộng tồn khả dụng). Không dùng khu hàng trả.
     */
    @Transactional(readOnly = true)
    public ReturnInspectDefaultsResponse inspectDefaults(Long id) {
        SalesReturn row = salesReturnRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu trả"));
        Long orderId = row.getOrder() == null ? null : row.getOrder().getId();

        List<ReturnInspectDefaultsResponse.Line> lines = new ArrayList<>();
        for (ReturnItem item : row.getItems()) {
            StockTarget shipped = null;
            try {
                shipped = resolveStockTarget(orderId, item.variantId(), item.lotId(), null);
            } catch (ApiException ignored) {
                // Không suy được vị trí xuất → FE fallback danh sách vị trí.
            }
            Long shippedLocId = shipped == null ? null : shipped.locationId();
            String shippedLabel = shippedLocId == null ? null : locationLabel(requireLocation(shippedLocId));
            lines.add(new ReturnInspectDefaultsResponse.Line(
                    item.variantId(),
                    shipped == null ? item.lotId() : shipped.lotId(),
                    shippedLocId,
                    shippedLabel,
                    null,
                    null));
        }
        return new ReturnInspectDefaultsResponse(null, null, lines);
    }

    @Transactional(readOnly = true)
    public List<ReturnableOrderResponse> returnableOrders(String q, Long deliveryId) {
        if (deliveryId != null) {
            ReturnableOrderResponse one = returnableForFailedDelivery(deliveryId);
            return one == null ? List.of() : List.of(one);
        }
        String term = Strings.trimToNull(q);
        return salesOrderRepository
                .findAll((root, query, cb) -> {
                    if (query != null && SalesOrder.class.equals(query.getResultType())) {
                        root.fetch("customer", jakarta.persistence.criteria.JoinType.LEFT);
                        query.distinct(true);
                    }
                    var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
                    predicates.add(root.get("state").in(RETURNABLE_STATES));
                    if (term != null) {
                        String pattern = "%" + term.toLowerCase(Locale.ROOT) + "%";
                        var customer = root.join("customer", jakarta.persistence.criteria.JoinType.LEFT);
                        predicates.add(cb.or(
                                cb.like(cb.lower(root.get("code")), pattern),
                                cb.like(cb.lower(customer.get("name")), pattern)));
                    }
                    return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
                }, Sort.by(Sort.Direction.DESC, "placedAt"))
                .stream()
                .limit(100)
                .map(order -> {
                    List<ReturnableLineResponse> lines = returnableLinesForOrder(order.getId());
                    if (lines.isEmpty()) {
                        return null;
                    }
                    String customerName =
                            order.getCustomer() == null ? "Khách lẻ" : order.getCustomer().getName();
                    return new ReturnableOrderResponse(order.getId(), order.getCode(), customerName, lines);
                })
                .filter(Objects::nonNull)
                .toList();
    }

    /** Đợt giao thất bại còn SL nhận về → một “đơn” để FE mở phiếu nhận hàng về. */
    private ReturnableOrderResponse returnableForFailedDelivery(Long deliveryId) {
        Delivery delivery = deliveryRepository
                .findById(deliveryId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đợt giao"));
        if (delivery.getState() != DeliveryState.FAILED) {
            throw ApiException.conflict("Chỉ nhận hàng về từ đợt giao thất bại");
        }
        // Đang giao lại / không phải chuyến fail mới nhất → không hiện «Nhận về».
        if (!canReceiveBackFromFailedDelivery(delivery)) {
            return null;
        }
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(delivery.getOrder().getId())
                .orElse(delivery.getOrder());
        Map<Long, Integer> maxByVariant = maxQtyForFailedDelivery(delivery);
        if (maxByVariant.isEmpty()) {
            return null;
        }
        List<ReturnableLineResponse> lines = new ArrayList<>();
        for (SalesOrderLine line : salesOrderLineRepository.findByOrder_IdOrderByIdAsc(order.getId())) {
            Long variantId = line.getVariant().getId();
            Integer maxQty = maxByVariant.get(variantId);
            if (maxQty == null || maxQty <= 0) {
                continue;
            }
            ProductVariant variant = line.getVariant();
            String productName = variant.getProduct() == null ? variant.getSku() : variant.getProduct().getName();
            lines.add(new ReturnableLineResponse(
                    variantId,
                    variant.getSku(),
                    productName,
                    variant.getPackLabel(),
                    line.getUnitPrice(),
                    maxQty));
        }
        if (lines.isEmpty()) {
            return null;
        }
        String customerName = order.getCustomer() == null ? "Khách lẻ" : order.getCustomer().getName();
        return new ReturnableOrderResponse(order.getId(), order.getCode(), customerName, lines);
    }

    @Transactional
    public ReturnListItemResponse create(ReturnInputRequest request, Long actorId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(request.orderId())
                .orElseThrow(() -> ApiException.badRequest("Vui lòng chọn đơn hàng"));

        Delivery delivery = null;
        Map<Long, Integer> maxByVariant;
        if (request.deliveryId() != null) {
            delivery = deliveryRepository
                    .findById(request.deliveryId())
                    .orElseThrow(() -> ApiException.badRequest("Không tìm thấy đợt giao"));
            if (!Objects.equals(delivery.getOrder().getId(), order.getId())) {
                throw ApiException.badRequest("Đợt giao không thuộc đơn đã chọn");
            }
            if (delivery.getState() != DeliveryState.FAILED) {
                throw ApiException.conflict("Chỉ nhận hàng về từ đợt giao thất bại");
            }
            assertCanReceiveBackFromFailedDelivery(delivery);
            maxByVariant = maxQtyForFailedDelivery(delivery);
        } else {
            if (!RETURNABLE_STATES.contains(order.getState())) {
                throw ApiException.conflict("Chỉ trả hàng khi đơn đã giao / giao một phần / hoàn tất");
            }
            maxByVariant = maxQtyForCustomerReturn(order.getId());
        }

        List<ReturnItem> items = buildItems(request.items(), maxByVariant, order);
        if (items.isEmpty()) {
            throw ApiException.badRequest("Phiếu trả phải có ít nhất một khay");
        }

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        String reason = request.reason().trim();
        if (delivery != null) {
            reason = resolveReceiveBackReason(order, delivery, reason);
        }

        SalesReturn row = new SalesReturn();
        row.setCode(nextCode());
        row.setOrder(order);
        row.setDelivery(delivery);
        row.setCustomer(order.getCustomer());
        row.setReason(reason);
        row.setItems(items);
        row.setAmount(items.stream().map(ReturnItem::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        row.setStatus(ReturnStatus.PENDING);
        row.setCreatedBy(actor);
        row = salesReturnRepository.save(row);

        String eventDesc = delivery == null
                ? "Tạo phiếu trả " + row.getCode()
                : "Tạo phiếu nhận hàng về " + row.getCode() + " (đợt giao #" + delivery.getId() + ")";
        addEvent(order, "return", eventDesc, actor);
        auditLogService.record(
                actorId,
                "create",
                "sales_return",
                row.getId(),
                Map.of(
                        "code", row.getCode(),
                        "orderId", order.getId(),
                        "deliveryId", delivery == null ? "" : delivery.getId(),
                        "amount", row.getAmount()));

        return toListItem(salesReturnRepository.findWithDetailsById(row.getId()).orElse(row));
    }

    /**
     * Chuyển trạng thái phiếu: nhận hàng (task #30), bỏ hàng, hủy phiếu. Hoàn tiền chỉ qua
     * {@link #refund} (POST /payments/refund).
     */
    @Transactional
    public void setStatus(Long id, ReturnStatus target, List<ReturnInspectLine> inspections, Long actorId) {
        if (target == ReturnStatus.REFUNDED) {
            throw ApiException.conflict("Hoàn tiền qua popup Hoàn tiền (Tài chính → Thanh toán)");
        }
        SalesReturn row = salesReturnRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu trả"));
        Set<ReturnStatus> allowed = STATUS_FLOW.getOrDefault(row.getStatus(), Set.of());
        if (!allowed.contains(target)) {
            throw ApiException.conflict("Không thể chuyển sang trạng thái này");
        }

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);

        if (target == ReturnStatus.RECEIVED) {
            applyReceived(row, inspections, actorId);
            row.setInspectedBy(actor);
            row.setInspectedAt(Instant.now(clock));
        }
        if (target == ReturnStatus.DISCARDED) {
            applyDiscarded(row, actorId);
            row.setInspectedBy(actor);
            row.setInspectedAt(Instant.now(clock));
        }

        row.setStatus(target);
        salesReturnRepository.save(row);

        if (row.getOrder() != null) {
            String label = switch (target) {
                case RECEIVED -> "đã nhận hàng";
                case DISCARDED -> "đã bỏ hàng (không nhập tồn)";
                case REJECTED -> "đã hủy";
                default -> target.code();
            };
            addEvent(row.getOrder(), "return", "Phiếu trả " + row.getCode() + ": " + label, actor);
        }

        // Nhận về / bỏ hàng từ giao thất bại → đóng đơn (không dùng cancel() — chặn to_ship).
        if ((target == ReturnStatus.RECEIVED || target == ReturnStatus.DISCARDED)
                && row.getDelivery() != null
                && row.getOrder() != null) {
            String closeReason = target == ReturnStatus.RECEIVED
                    ? "nhận hàng về phiếu " + row.getCode()
                    : "bỏ hàng phiếu " + row.getCode();
            closeOrderAfterFailedDeliveryReceiveBack(row.getOrder(), actor, closeReason);
        }

        if (target == ReturnStatus.RECEIVED && row.getDelivery() != null && canRefundSalesReturn(row.getOrder())) {
            String orderCode = row.getOrder() == null ? row.getCode() : row.getOrder().getCode();
            ownerNotifier.notifyOwners(
                    "return_refund",
                    "Cần hoàn tiền — " + row.getCode(),
                    "Đã nhận hàng về từ giao thất bại đơn #" + orderCode + ". Vui lòng hoàn tiền cho khách.",
                    "/returns");
        }

        auditLogService.record(actorId, "update", "sales_return", row.getId(), Map.of("status", target.code()));
    }

    /**
     * Sau nhận về / bỏ hàng từ đợt giao thất bại: Giữ hàng → none, Trạng thái → cancelled.
     * Đã thu → refund_pending; chưa thu → unpaid. Không gọi {@code cancelOrderInternal} (chặn TO_SHIP).
     * <p>Phải ép {@code NONE} sau {@code releaseHeldForVariants} (refresh có thể để lại {@code INCOMING}).
     */
    private void closeOrderAfterFailedDeliveryReceiveBack(SalesOrder source, AppUser actor, String reason) {
        Long orderId = source.getId();
        if (orderId == null) {
            return;
        }
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(source);
        OrderState state = order.getState();
        if (state == OrderState.CANCELLED || state == OrderState.COMPLETED || state == OrderState.EXPIRED) {
            // Vẫn ép giữ hàng về none nếu phiếu nhận về chạy lại / trạng thái lệch.
            if (order.getAllocationStatus() != AllocationStatus.NONE) {
                clearAllocationAfterReceiveBack(order);
                salesOrderRepository.save(order);
            }
            return;
        }

        boolean hadPaid = order.getPaymentStatus() == PaymentStatus.PAID
                || order.getPaymentStatus() == PaymentStatus.PARTIAL;

        clearAllocationAfterReceiveBack(order);
        order.setState(OrderState.CANCELLED);
        if (hadPaid) {
            order.setPaymentStatus(PaymentStatus.REFUND_PENDING);
            markPaymentsNeedRefund(order);
        } else {
            order.setPaymentStatus(PaymentStatus.UNPAID);
        }

        payosLinkCanceller.cancelPendingLinks(order, "Hủy sau nhận hàng về / bỏ hàng giao thất bại");
        addEvent(
                order,
                "cancelled",
                (hadPaid
                        ? "Hủy sau " + reason + " (đã thu tiền — chờ hoàn tiền)"
                        : "Hủy sau " + reason),
                actor);
        salesOrderRepository.save(order);
        // Đồng bộ entity gắn phiếu (có thể đã detach sau release hold).
        source.setAllocationStatus(AllocationStatus.NONE);
        source.setHoldExpiresAt(null);
        source.setState(OrderState.CANCELLED);
        source.setPaymentStatus(order.getPaymentStatus());
    }

    private static void clearAllocationAfterReceiveBack(SalesOrder order) {
        order.setAllocationStatus(AllocationStatus.NONE);
        order.setHoldExpiresAt(null);
        if (order.getLines() != null) {
            for (SalesOrderLine line : order.getLines()) {
                line.setOutstandingQty(0);
            }
        }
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

    /**
     * Task #31 — hoàn theo phiếu trả (gọi từ {@link OrderRefundService}). Mức hoàn do phiếu quyết định:
     * giao thất bại sau khi đã đi giao → % tiền hàng (chọn mức khác / sửa số phải ghi chú); còn lại → đủ giá
     * trị phiếu (giới hạn số đã thu còn lại). Chuyển khoản bắt buộc ảnh bill; tiền mặt bắt buộc ghi chú.
     */
    @Transactional
    public PaymentListItemResponse refund(
            Long returnId,
            Long orderId,
            PaymentMethod method,
            BigDecimal refundAmount,
            String refundProofUrl,
            String refundNote,
            Long actorId) {
        SalesReturn row = salesReturnRepository
                .findWithDetailsById(returnId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu trả"));
        SalesOrder order = row.getOrder();
        if (order == null) {
            throw ApiException.badRequest("Phiếu trả thiếu đơn hàng");
        }
        if (orderId != null && !Objects.equals(order.getId(), orderId)) {
            throw ApiException.badRequest("Phiếu trả không thuộc đơn đã chọn");
        }
        BigDecimal net = paymentService.netPaid(order.getId());
        String blocked = refundBlockReason(order, row, net);
        if (blocked != null) {
            throw ApiException.conflict(blocked);
        }
        String proof = Strings.trimToNull(refundProofUrl);
        String note = Strings.trimToNull(refundNote);
        if (method == PaymentMethod.BANK_TRANSFER && proof == null) {
            throw ApiException.badRequest("Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền");
        }
        if (method == PaymentMethod.CASH && note == null) {
            throw ApiException.badRequest("Hoàn tiền mặt: ghi rõ đã trả cho ai, ở đâu để làm bằng chứng");
        }
        if (proof != null && proof.length() > 1000) {
            throw ApiException.badRequest("URL minh chứng quá dài");
        }
        BigDecimal slip = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();
        if (slip.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest("Giá trị phiếu trả phải lớn hơn 0");
        }

        String mode = resolveRefundMode(row);
        BigDecimal amount;
        if ("staff_percent".equals(mode)) {
            amount = refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) > 0
                    ? refundAmount.setScale(2, RoundingMode.HALF_UP)
                    : suggestedStaffRefund(row, order).min(net);
            if (note == null && !matchesPercentLevel(amount, row, order, net)) {
                throw ApiException.badRequest("Vui lòng ghi chú lý do khi số hoàn lệch các mức % chính sách");
            }
        } else {
            amount = slip.min(net).setScale(2, RoundingMode.HALF_UP);
        }

        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest("Số tiền hoàn phải lớn hơn 0");
        }
        if (amount.compareTo(net) > 0) {
            throw ApiException.badRequest(
                    "Số tiền hoàn không được vượt số đã thu còn lại (" + net.toPlainString() + "₫)");
        }

        row.setRefundProofUrl(proof);
        row.setRefundedAmount(amount);
        row.setRefundNote(note);
        row.setStatus(ReturnStatus.REFUNDED);
        salesReturnRepository.save(row);

        PaymentListItemResponse payment =
                paymentService.recordRefundForSalesReturn(row, method, amount, proof, note, actorId);

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        addEvent(order, "return", "Phiếu trả " + row.getCode() + ": đã hoàn tiền", actor);
        Map<String, Object> audit = new HashMap<>();
        audit.put("status", ReturnStatus.REFUNDED.code());
        audit.put("amount", amount);
        audit.put("paymentId", payment.id());
        auditLogService.record(actorId, "update", "sales_return", row.getId(), audit);
        return payment;
    }

    /** Số hoàn khớp một mức % cấu hình (làm tròn đồng) hoặc đúng số đã thu còn lại khi bị giới hạn. */
    private boolean matchesPercentLevel(BigDecimal amount, SalesReturn row, SalesOrder order, BigDecimal net) {
        BigDecimal rounded = amount.setScale(0, RoundingMode.HALF_UP);
        BigDecimal base = merchandiseBase(row, order);
        Set<Integer> levels = new LinkedHashSet<>(appConfigService.deliveryFailRefundPercentOptions());
        levels.add(appConfigService.deliveryFailRefundPercent());
        for (Integer pct : levels) {
            BigDecimal level = base.multiply(BigDecimal.valueOf(pct))
                    .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
            BigDecimal capped = level.min(net).setScale(0, RoundingMode.HALF_UP);
            if (level.compareTo(rounded) == 0 || capped.compareTo(rounded) == 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Thông tin cho popup hoàn tiền: số đã thu / đã hoàn, phiếu trả cần hoàn (nếu có) và lý do chặn.
     * Không truyền {@code returnId} mà đơn có phiếu trả chưa hoàn → trả phiếu đó để FE hoàn theo phiếu.
     */
    @Transactional(readOnly = true)
    public RefundContextResponse refundContext(Long orderId, Long returnId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        SalesReturn target = resolveRefundTarget(order, returnId);
        BigDecimal in = nz(paymentRepository.sumSuccessfulInByOrderId(order.getId()));
        BigDecimal refunded = nz(paymentRepository.sumSuccessfulRefundByOrderId(order.getId()));
        BigDecimal net = in.subtract(refunded);
        String customerName = order.getCustomer() != null
                ? order.getCustomer().getName()
                : order.getCustomerName();
        return new RefundContextResponse(
                order.getId(),
                order.getCode(),
                customerName,
                in,
                refunded,
                net,
                target == null ? null : toListItem(target),
                refundBlockReason(order, target, net));
    }

    /**
     * Chặn hoàn không theo phiếu khi đơn còn phiếu trả chưa hoàn, hoặc giao thất bại sau khi đi giao mà chưa
     * nhận hàng về — tránh hoàn vượt mức % chính sách.
     */
    @Transactional(readOnly = true)
    public void assertCanRefundWithoutReturn(Long orderId) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        SalesReturn pending = resolveRefundTarget(order, null);
        if (pending != null) {
            throw ApiException.conflict(
                    "Đơn có phiếu trả " + pending.getCode() + " chưa hoàn — hoàn theo phiếu");
        }
        if (awaitingReceiveBack(order)) {
            throw ApiException.conflict(
                    "Đơn giao thất bại sau khi đã đi giao — tạo phiếu nhận hàng về trước khi hoàn");
        }
    }

    private SalesReturn resolveRefundTarget(SalesOrder order, Long returnId) {
        if (returnId != null) {
            SalesReturn row = salesReturnRepository
                    .findWithDetailsById(returnId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu trả"));
            if (row.getOrder() == null || !Objects.equals(row.getOrder().getId(), order.getId())) {
                throw ApiException.badRequest("Phiếu trả không thuộc đơn đã chọn");
            }
            return row;
        }
        List<SalesReturn> open = salesReturnRepository.findByOrder_IdOrderByCreatedAtDesc(order.getId()).stream()
                .filter(r -> r.getStatus() == ReturnStatus.PENDING
                        || r.getStatus() == ReturnStatus.RECEIVED
                        || r.getStatus() == ReturnStatus.DISCARDED)
                .toList();
        // Ưu tiên phiếu đã nhận / bỏ hàng (hoàn được ngay), phiếu cũ nhất trước.
        for (int i = open.size() - 1; i >= 0; i--) {
            if (open.get(i).getStatus() != ReturnStatus.PENDING) {
                return open.get(i);
            }
        }
        return open.isEmpty() ? null : open.get(open.size() - 1);
    }

    private String refundBlockReason(SalesOrder order, SalesReturn target, BigDecimal net) {
        if (target != null) {
            switch (target.getStatus()) {
                case REFUNDED -> {
                    return "Phiếu " + target.getCode() + " đã hoàn tiền";
                }
                case REJECTED -> {
                    return "Phiếu " + target.getCode() + " đã hủy";
                }
                case PENDING -> {
                    return "Phiếu trả " + target.getCode()
                            + " chưa nhận hàng / bỏ hàng — xử lý ở trang Hoàn hàng trước khi hoàn";
                }
                default -> {
                    // RECEIVED / DISCARDED
                }
            }
            if (!canRefundSalesReturn(order)) {
                return "Đơn chưa thu tiền — không cần hoàn";
            }
        } else if (awaitingReceiveBack(order)) {
            return "Đơn giao thất bại sau khi đã đi giao — tạo phiếu nhận hàng về trước khi hoàn";
        }
        if (net.compareTo(BigDecimal.ZERO) <= 0) {
            return "Đơn không còn số đã thu để hoàn";
        }
        return null;
    }

    /** Đợt giao mới nhất thất bại sau khi đã đi giao và chưa có phiếu nhận về. */
    private boolean awaitingReceiveBack(SalesOrder order) {
        List<Delivery> deliveries = deliveryRepository.findByOrder_IdOrderByIdAsc(order.getId());
        if (deliveries.isEmpty()) {
            return false;
        }
        Delivery latest = deliveries.get(deliveries.size() - 1);
        if (latest.getState() != DeliveryState.FAILED) {
            return false;
        }
        if (latest.getStartedAt() == null && latest.getFailureReason() == null) {
            return false;
        }
        return salesReturnRepository
                .findByDelivery_IdAndStatusNot(latest.getId(), ReturnStatus.REJECTED)
                .isEmpty();
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Đính kèm / cập nhật ảnh bill Cloudinary cho phiếu đã hoàn tiền (minh chứng tranh chấp).
     * Đồng bộ sang dòng hoàn đã gắn phiếu.
     */
    @Transactional
    public void attachRefundProof(Long id, String refundProofUrl, Long actorId) {
        SalesReturn row = salesReturnRepository
                .findWithDetailsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu trả"));
        if (row.getStatus() != ReturnStatus.REFUNDED) {
            throw ApiException.conflict("Chỉ đính kèm bill khi phiếu đã hoàn tiền");
        }
        String proof = Strings.trimToNull(refundProofUrl);
        if (proof == null) {
            throw ApiException.badRequest("Vui lòng đính kèm ảnh bill chuyển khoản hoàn tiền");
        }
        if (proof.length() > 1000) {
            throw ApiException.badRequest("URL minh chứng quá dài");
        }
        row.setRefundProofUrl(proof);
        salesReturnRepository.save(row);
        for (Payment payment : paymentRepository.findBySalesReturn_Id(row.getId())) {
            payment.setProofUrl(proof);
            paymentRepository.save(payment);
        }
        auditLogService.record(
                actorId, "update", "sales_return", row.getId(), Map.of("refundProofUrl", proof));
    }

    /**
     * Bỏ toàn bộ số trên phiếu — không cộng khả dụng, không cách ly.
     *
     * <ul>
     *   <li>Giao thất bại + còn HOLD: ghi bỏ hàng đang giữ (trừ hold).
     *   <li>Đã OUT: tồn đã trừ lúc xuất — chỉ đổi trạng thái phiếu (không nhập lại).
     * </ul>
     */
    private void applyDiscarded(SalesReturn row, Long actorId) {
        SalesOrder order = row.getOrder();
        if (order == null) {
            throw ApiException.badRequest("Phiếu trả thiếu đơn hàng");
        }

        Map<Long, Integer> qtyByVariant = new LinkedHashMap<>();
        for (ReturnItem item : row.getItems()) {
            qtyByVariant.merge(item.variantId(), item.qty(), Integer::sum);
        }

        boolean failedDelivery = row.getDelivery() != null;
        boolean stillHeld = failedDelivery
                && orderAllocationService.netHeldByLot(order.getId()).values().stream().anyMatch(q -> q > 0);

        if (stillHeld) {
            orderAllocationService.discardHeldForVariants(
                    order,
                    qtyByVariant,
                    actorId,
                    "Bỏ hàng trả — phiếu " + row.getCode());
        }
        // Đã OUT: không receiveReturn — hàng không nhập bán lại.
    }

    /**
     * - Giao thất bại + còn HOLD: nhả hold, không nhập kho.
     * - Khách trả (đã OUT): cộng tồn khả dụng về vị trí đã xuất (hoặc vị trí FE gửi).
     */
    private void applyReceived(SalesReturn row, List<ReturnInspectLine> inspections, Long actorId) {
        SalesOrder order = row.getOrder();
        if (order == null) {
            throw ApiException.badRequest("Phiếu trả thiếu đơn hàng");
        }

        Map<Long, Integer> qtyByVariant = new LinkedHashMap<>();
        for (ReturnItem item : row.getItems()) {
            qtyByVariant.merge(item.variantId(), item.qty(), Integer::sum);
        }

        boolean failedDelivery = row.getDelivery() != null;
        boolean stillHeld = failedDelivery
                && orderAllocationService.netHeldByLot(order.getId()).values().stream().anyMatch(q -> q > 0);

        if (stillHeld) {
            // Chưa OUT: chỉ nhả HOLD về khả dụng — không nhập thêm (tránh nhân đôi tồn).
            orderAllocationService.releaseHeldForVariants(
                    order,
                    qtyByVariant,
                    actorId,
                    "Nhả hold — nhận hàng về phiếu " + row.getCode());
            return;
        }

        if (inspections != null && !inspections.isEmpty()) {
            applyReceiveLines(row, inspections, actorId);
            return;
        }

        // Không gửi chi tiết → cộng tồn về lô/vị trí đã xuất.
        for (ReturnItem item : row.getItems()) {
            StockTarget shipped = resolveStockTarget(order.getId(), item.variantId(), item.lotId(), null);
            stockService.receiveReturn(StockMutation.of(
                    shipped.variantId(),
                    shipped.lotId(),
                    shipped.locationId(),
                    item.qty(),
                    REF_TYPE,
                    row.getId(),
                    "Nhập lại hàng trả — " + row.getCode(),
                    actorId));
        }
    }

    private void applyReceiveLines(SalesReturn row, List<ReturnInspectLine> inspections, Long actorId) {
        Map<Long, Integer> remaining = new HashMap<>();
        for (ReturnItem item : row.getItems()) {
            remaining.merge(item.variantId(), item.qty(), Integer::sum);
        }
        for (ReturnInspectLine line : inspections) {
            if (line.qty() <= 0) {
                continue;
            }
            int left = remaining.getOrDefault(line.variantId(), 0);
            if (line.qty() > left) {
                throw ApiException.conflict("Số lượng nhận vượt quá phiếu trả");
            }
            remaining.put(line.variantId(), left - line.qty());

            StockTarget target = resolveStockTarget(
                    row.getOrder().getId(), line.variantId(), line.lotId(), line.locationId());
            stockService.receiveReturn(StockMutation.of(
                    target.variantId(),
                    target.lotId(),
                    target.locationId(),
                    line.qty(),
                    REF_TYPE,
                    row.getId(),
                    "Nhập lại hàng trả — " + row.getCode(),
                    actorId));
        }
        if (remaining.values().stream().anyMatch(q -> q > 0)) {
            throw ApiException.badRequest("Chưa nhận đủ số lượng trên phiếu trả");
        }
    }

    private StockTarget resolveStockTarget(Long orderId, Long variantId, Long lotId, Long locationId) {
        if (lotId != null && locationId != null) {
            return new StockTarget(variantId, lotId, locationId);
        }
        // Ưu tiên lô/vị trí từng xuất hoặc hold theo đơn.
        if (orderId != null) {
            List<StockLedger> ledgers =
                    stockLedgerRepository.findByRefTypeAndRefIdWithDetails(OrderAllocationService.REF_TYPE, orderId);
            for (int i = ledgers.size() - 1; i >= 0; i--) {
                StockLedger e = ledgers.get(i);
                if (e.getVariant() == null
                        || !Objects.equals(e.getVariant().getId(), variantId)
                        || e.getLot() == null
                        || e.getLocation() == null) {
                    continue;
                }
                if (e.getEntryType() != LedgerEntryType.OUT
                        && e.getEntryType() != LedgerEntryType.HOLD
                        && e.getEntryType() != LedgerEntryType.RELEASE) {
                    continue;
                }
                long resolvedLot = lotId != null ? lotId : e.getLot().getId();
                long resolvedLoc = locationId != null ? locationId : e.getLocation().getId();
                return new StockTarget(variantId, resolvedLot, resolvedLoc);
            }
        }
        List<Stock> stocks = stockRepository.findByVariantIdWithLotLocation(variantId);
        if (!stocks.isEmpty()) {
            Stock s = stocks.get(0);
            return new StockTarget(
                    variantId,
                    lotId != null ? lotId : s.getLot().getId(),
                    locationId != null ? locationId : s.getLocation().getId());
        }
        throw ApiException.badRequest(
                "Không tìm thấy lô/vị trí kho cho hàng trả — vui lòng chọn vị trí khi nhận hàng");
    }

    private Location requireLocation(long locationId) {
        return locationRepository
                .findById(locationId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí"));
    }

    private static String locationLabel(Location location) {
        if (location == null) {
            return null;
        }
        String wh = location.getWarehouse() == null ? null : Strings.trimToNull(location.getWarehouse().getCode());
        String zone = Strings.trimToNull(location.getZone());
        String code = wh == null ? location.getCode() : wh + "/" + location.getCode();
        return zone == null ? code : code + " · " + zone;
    }

    private record StockTarget(long variantId, long lotId, long locationId) {}

    private List<ReturnItem> buildItems(
            List<ReturnLineInput> inputs, Map<Long, Integer> maxByVariant, SalesOrder order) {
        Map<Long, SalesOrderLine> lineByVariant = order.getLines().stream()
                .collect(Collectors.toMap(l -> l.getVariant().getId(), Function.identity(), (a, b) -> a));

        Map<Long, Integer> requested = new LinkedHashMap<>();
        for (ReturnLineInput input : inputs) {
            if (input.qty() <= 0) {
                continue;
            }
            requested.merge(input.variantId(), input.qty(), Integer::sum);
        }

        List<ReturnItem> items = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : requested.entrySet()) {
            Long variantId = entry.getKey();
            int qty = entry.getValue();
            Integer max = maxByVariant.get(variantId);
            if (max == null || qty > max) {
                throw ApiException.conflict("Số lượng trả vượt quá số đã mua");
            }
            SalesOrderLine line = lineByVariant.get(variantId);
            if (line == null) {
                throw ApiException.badRequest("Sản phẩm không thuộc đơn đã chọn");
            }
            Long lotId = inputs.stream()
                    .filter(i -> Objects.equals(i.variantId(), variantId) && i.lotId() != null)
                    .map(ReturnLineInput::lotId)
                    .findFirst()
                    .orElse(null);
            BigDecimal amount = line.getUnitPrice()
                    .multiply(BigDecimal.valueOf(qty))
                    .setScale(2, RoundingMode.HALF_UP);
            items.add(new ReturnItem(variantId, lotId, qty, amount));
        }
        return items;
    }

    private Map<Long, Integer> maxQtyForCustomerReturn(Long orderId) {
        Map<Long, Integer> returned = returnedQtyByVariant(orderId, null);
        Map<Long, Integer> max = new HashMap<>();
        for (SalesOrderLine line : salesOrderLineRepository.findByOrder_IdOrderByIdAsc(orderId)) {
            Long variantId = line.getVariant().getId();
            int remain = line.getQtyKhay() - returned.getOrDefault(variantId, 0);
            if (remain > 0) {
                max.put(variantId, remain);
            }
        }
        return max;
    }

    /**
     * Chỉ nhận về từ chuyến fail mới nhất khi đơn không còn chuyến đang giao lại (ready/going).
     * Đợt đóng vì hủy đơn trước khi đi giao → không nhận về kiểu «giao thất bại».
     */
    private void assertCanReceiveBackFromFailedDelivery(Delivery delivery) {
        Long orderId = delivery.getOrder() == null ? null : delivery.getOrder().getId();
        if (orderId == null) {
            throw ApiException.badRequest("Đợt giao thiếu đơn hàng");
        }
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(delivery.getOrder());
        if (delivery.getStartedAt() == null
                && order != null
                && order.getState() == OrderState.CANCELLED) {
            throw ApiException.conflict(
                    "Đơn đã hủy trước khi giao — không tạo phiếu nhận về giao thất bại. "
                            + "Hoàn tiền tại Đơn hàng → Cần hoàn tiền (lý do hủy của khách nằm ở sự kiện đơn).");
        }
        List<Delivery> siblings = deliveryRepository.findByOrder_IdOrderByIdAsc(orderId);
        if (siblings.stream().anyMatch(d -> d.getState() == DeliveryState.READY || d.getState() == DeliveryState.GOING)) {
            throw ApiException.conflict("Đơn đang có chuyến giao lại — không nhận về từ chuyến cũ");
        }
        Delivery latestFailed = siblings.stream()
                .filter(d -> d.getState() == DeliveryState.FAILED)
                .reduce((a, b) -> b)
                .orElse(null);
        if (latestFailed == null || !Objects.equals(latestFailed.getId(), delivery.getId())) {
            throw ApiException.conflict("Chỉ nhận về từ chuyến giao thất bại gần nhất");
        }
    }

    private boolean canReceiveBackFromFailedDelivery(Delivery delivery) {
        try {
            assertCanReceiveBackFromFailedDelivery(delivery);
            return true;
        } catch (ApiException ex) {
            return false;
        }
    }

    /**
     * SL còn nhận về từ đợt giao thất bại.
     * Đợt «Trọn đơn» checkout web có {@code items} rỗng = giao cả đơn → lấy đủ dòng đơn.
     */
    private Map<Long, Integer> maxQtyForFailedDelivery(Delivery delivery) {
        Map<Long, Integer> returned = returnedQtyByVariant(delivery.getOrder().getId(), delivery.getId());
        List<SalesOrderLine> orderLines =
                salesOrderLineRepository.findByOrder_IdOrderByIdAsc(delivery.getOrder().getId());

        List<DeliveryItem> items = delivery.getItems();
        if (items == null || items.isEmpty()) {
            Map<Long, Integer> max = new HashMap<>();
            for (SalesOrderLine line : orderLines) {
                Long variantId = line.getVariant().getId();
                int remain = line.getQtyKhay() - returned.getOrDefault(variantId, 0);
                if (remain > 0) {
                    max.merge(variantId, remain, Integer::sum);
                }
            }
            return max;
        }

        Map<Long, SalesOrderLine> lineById =
                orderLines.stream().collect(Collectors.toMap(SalesOrderLine::getId, Function.identity()));
        Map<Long, Integer> max = new HashMap<>();
        for (DeliveryItem item : items) {
            SalesOrderLine line = lineById.get(item.orderLineId());
            if (line == null) {
                continue;
            }
            Long variantId = line.getVariant().getId();
            int remain = item.qtyKhay() - returned.getOrDefault(variantId, 0);
            if (remain > 0) {
                max.merge(variantId, remain, Integer::sum);
            }
        }
        return max;
    }

    private Map<Long, Integer> returnedQtyByVariant(Long orderId, Long deliveryId) {
        List<SalesReturn> rows = deliveryId == null
                ? salesReturnRepository.findByOrder_IdAndStatusNot(orderId, ReturnStatus.REJECTED)
                : salesReturnRepository.findByDelivery_IdAndStatusNot(deliveryId, ReturnStatus.REJECTED);
        Map<Long, Integer> qty = new HashMap<>();
        for (SalesReturn row : rows) {
            if (deliveryId == null && row.getDelivery() != null) {
                // Phiếu nhận về từ đợt thất bại không trừ hạn mức trả của khách sau khi nhận.
                continue;
            }
            for (ReturnItem item : row.getItems()) {
                qty.merge(item.variantId(), item.qty(), Integer::sum);
            }
        }
        return qty;
    }

    private List<ReturnableLineResponse> returnableLinesForOrder(Long orderId) {
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(null);
        if (order == null) {
            return List.of();
        }
        Map<Long, Integer> max = maxQtyForCustomerReturn(orderId);
        List<ReturnableLineResponse> lines = new ArrayList<>();
        for (SalesOrderLine line : order.getLines()) {
            Long variantId = line.getVariant().getId();
            Integer maxQty = max.get(variantId);
            if (maxQty == null || maxQty <= 0) {
                continue;
            }
            ProductVariant variant = line.getVariant();
            String productName = variant.getProduct() == null ? variant.getSku() : variant.getProduct().getName();
            lines.add(new ReturnableLineResponse(
                    variantId,
                    variant.getSku(),
                    productName,
                    variant.getPackLabel(),
                    line.getUnitPrice(),
                    maxQty));
        }
        return lines;
    }

    /** COD legacy → false; đã thu (paid/partial/refund_pending) → true. */
    boolean canRefundSalesReturn(SalesOrder order) {
        if (order == null) {
            return false;
        }
        if (CollectOnDelivery.matches(order)) {
            return false;
        }
        PaymentStatus pay = order.getPaymentStatus();
        return pay == PaymentStatus.PAID
                || pay == PaymentStatus.PARTIAL
                || pay == PaymentStatus.REFUND_PENDING;
    }

    private ReturnListItemResponse toListItem(SalesReturn row) {
        Set<Long> variantIds = row.getItems().stream().map(ReturnItem::variantId).collect(Collectors.toSet());
        Map<Long, ProductVariant> variants = productVariantRepository.findAllById(variantIds).stream()
                .collect(Collectors.toMap(ProductVariant::getId, Function.identity()));
        // Ensure product name is loaded
        variants.values().forEach(v -> {
            if (v.getProduct() != null) {
                v.getProduct().getName();
            }
        });

        List<ReturnItemViewResponse> items = row.getItems().stream()
                .map(item -> {
                    ProductVariant variant = variants.get(item.variantId());
                    String sku = variant == null ? null : variant.getSku();
                    String productName = variant == null || variant.getProduct() == null
                            ? sku
                            : variant.getProduct().getName();
                    return ReturnItemViewResponse.of(item, sku, productName);
                })
                .toList();

        String mode = resolveRefundMode(row);
        SalesOrder order = row.getOrder();
        Delivery delivery = row.getDelivery();
        BigDecimal merchandise = merchandiseBase(row, order);
        BigDecimal netPaid = order == null ? BigDecimal.ZERO : paymentService.netPaid(order.getId());
        CarrierHint carrier = carrierHint(order);
        BigDecimal suggested =
                switch (mode) {
                    case "staff_percent" -> suggestedStaffRefund(row, order).min(netPaid);
                    default -> (row.getAmount() == null ? BigDecimal.ZERO : row.getAmount()).min(netPaid);
                };
        List<Integer> options =
                "staff_percent".equals(mode) ? appConfigService.deliveryFailRefundPercentOptions() : List.of();
        Integer defaultPct = "staff_percent".equals(mode) ? appConfigService.deliveryFailRefundPercent() : null;
        String reason = displayReturnReason(row);

        return ReturnListItemResponse.from(
                row,
                items,
                reason,
                mode,
                suggested,
                options,
                defaultPct,
                merchandise,
                netPaid,
                carrier.feeReference(),
                carrier.payOnDelivery(),
                delivery == null ? null : delivery.getShipperType());
    }

    private static final String DEFAULT_FAILED_RECEIVE_REASON = "Giao thất bại — nhận hàng về";

    /** Lý do khách/cửa hàng hủy trên sự kiện đơn — thay nhãn mặc định «giao thất bại» khi chưa đi giao. */
    private String displayReturnReason(SalesReturn row) {
        String stored = Strings.trimToNull(row.getReason());
        if (stored != null && !DEFAULT_FAILED_RECEIVE_REASON.equalsIgnoreCase(stored)) {
            return stored;
        }
        Delivery delivery = row.getDelivery();
        if (delivery == null || delivery.getStartedAt() != null) {
            return stored == null ? "" : stored;
        }
        return findCancelReasonText(row.getOrder())
                .or(() -> Optional.ofNullable(Strings.trimToNull(delivery.getNote())).filter(n -> n.startsWith("Khách hủy")
                        || n.startsWith("Cửa hàng hủy")))
                .orElse(stored == null ? DEFAULT_FAILED_RECEIVE_REASON : stored);
    }

    private String resolveReceiveBackReason(SalesOrder order, Delivery delivery, String requested) {
        String trimmed = Strings.trimToNull(requested);
        boolean placeholder =
                trimmed == null || DEFAULT_FAILED_RECEIVE_REASON.equalsIgnoreCase(trimmed);
        if (!placeholder) {
            return trimmed;
        }
        if (delivery.getStartedAt() == null) {
            return findCancelReasonText(order)
                    .or(() -> Optional.ofNullable(Strings.trimToNull(delivery.getNote())))
                    .orElse(DEFAULT_FAILED_RECEIVE_REASON);
        }
        return trimmed == null ? DEFAULT_FAILED_RECEIVE_REASON : trimmed;
    }

    private Optional<String> findCancelReasonText(SalesOrder order) {
        if (order == null || order.getId() == null) {
            return Optional.empty();
        }
        return orderEventRepository.findByOrder_IdOrderByCreatedAtAscIdAsc(order.getId()).stream()
                .filter(e -> "cancelled".equals(e.getEventType()))
                .map(OrderEvent::getDescription)
                .filter(Objects::nonNull)
                .reduce((a, b) -> b)
                .map(SalesReturnService::extractReasonAfterColon)
                .filter(s -> s != null && !s.isBlank());
    }

    /** «Khách hủy (chờ hoàn tiền): Đặt nhầm…» → «Đặt nhầm…». */
    private static String extractReasonAfterColon(String description) {
        String text = Strings.trimToNull(description);
        if (text == null) {
            return null;
        }
        int idx = text.lastIndexOf(':');
        if (idx < 0 || idx >= text.length() - 1) {
            return text;
        }
        return Strings.trimToNull(text.substring(idx + 1));
    }

    /**
     * full | staff_percent.
     * <p>Khách / cửa hàng hủy khi đợt giao chưa xuất phát → {@code full} (hoàn đủ đã thu). Giao thất bại sau
     * khi đã đi giao (NV cửa hàng hoặc gửi xe khách) → mức % chính sách {@code delivery_fail_refund_percent}.
     * <p>OUT chỉ ghi khi giao thành công nên không dùng riêng để biết hàng đã rời cửa hàng.
     */
    private String resolveRefundMode(SalesReturn row) {
        Delivery delivery = row.getDelivery();
        if (delivery == null) {
            return "full";
        }
        SalesOrder order = row.getOrder();
        boolean shipped = delivery.getStartedAt() != null
                || delivery.getFailureReason() != null
                || (order != null
                        && order.getId() != null
                        && stockLedgerRepository.existsOutForSalesOrder(order.getId()));
        return shipped ? "staff_percent" : "full";
    }

    private BigDecimal merchandiseBase(SalesReturn row, SalesOrder order) {
        BigDecimal slip = row.getAmount() == null ? BigDecimal.ZERO : row.getAmount();
        if (order == null || order.getSubtotal() == null) {
            return slip;
        }
        return slip.min(order.getSubtotal()).max(BigDecimal.ZERO);
    }

    private BigDecimal suggestedStaffRefund(SalesReturn row, SalesOrder order) {
        BigDecimal base = merchandiseBase(row, order);
        int pct = appConfigService.deliveryFailRefundPercent();
        return base.multiply(BigDecimal.valueOf(pct))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    private CarrierHint carrierHint(SalesOrder order) {
        if (order == null || order.getDistanceKm() == null) {
            return new CarrierHint(BigDecimal.ZERO, false);
        }
        try {
            ShippingQuoteResponse quote = shippingFeeService.quote(
                    order.getDistanceKm(), order.isDistanceEstimated(), order.getSubtotal());
            if (quote.customerPaysCarrier()) {
                BigDecimal ref = quote.feeBeforeWaiver() == null ? BigDecimal.ZERO : quote.feeBeforeWaiver();
                return new CarrierHint(ref, true);
            }
        } catch (RuntimeException ignored) {
            // fall through
        }
        return new CarrierHint(BigDecimal.ZERO, false);
    }

    private record CarrierHint(BigDecimal feeReference, boolean payOnDelivery) {}

    private String nextCode() {
        String year = LocalDate.now(clock).format(DateTimeFormatter.ofPattern("yyyy"));
        String prefix = "TH-" + year + "-";
        int next = salesReturnRepository.findCodesByPrefix(prefix).stream()
                        .map(code -> code.substring(prefix.length()))
                        .map(digits -> {
                            try {
                                return Integer.parseInt(digits);
                            } catch (NumberFormatException ex) {
                                return 0;
                            }
                        })
                        .max(Integer::compareTo)
                        .orElse(0)
                + 1;
        return prefix + String.format(Locale.ROOT, "%04d", next);
    }

    private void addEvent(SalesOrder order, String type, String description, AppUser actor) {
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(type);
        event.setDescription(description);
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
    }

    private static ReturnStatus parseStatus(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return ReturnStatus.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }
}
