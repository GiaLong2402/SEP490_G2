package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.customer.CustomerAddress;
import com.hbsisms.feature.customer.CustomerAddressRepository;
import com.hbsisms.feature.goong.GeoDistance;
import com.hbsisms.feature.goong.GeoPoint;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.sales.dto.DeliveryCreateRequest;
import com.hbsisms.feature.sales.dto.DeliveryListItemResponse;
import com.hbsisms.feature.sales.dto.DeliveryUpdateRequest;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tạo giao hàng (mọi đơn có giao hàng, kể cả đơn Sales tạo) — một đơn giao một lần, trọn đơn. Cập nhật đợt giao: bắt đầu giao / đã giao / thất bại (lấy tại quầy: khách đã nhận / không đến).
 * Giao tận nơi: phân công người giao khi bắt đầu; ghi chi phí thực tế khi đã giao; lý do thất bại → phí giao lại.
 * Đồng bộ trạng thái đơn theo tổng khay đã giao ({@code partial} / {@code delivered}).
 */
@Service
public class DeliveryService {

    private static final Map<DeliveryState, Set<DeliveryState>> ALLOWED = Map.of(
            DeliveryState.READY, EnumSet.of(DeliveryState.GOING),
            DeliveryState.GOING, EnumSet.of(DeliveryState.DELIVERED, DeliveryState.FAILED));

    /** Khách lấy tại quầy: không có bước "đang giao" — sẵn sàng → khách đã nhận / khách không đến. */
    private static final Map<DeliveryState, Set<DeliveryState>> ALLOWED_PICKUP = Map.of(
            DeliveryState.READY, EnumSet.of(DeliveryState.DELIVERED, DeliveryState.FAILED));

    /** Mặc định: mã / id mới nhất trước (đợt giao vừa tạo lên đầu). */
    private static final Sort LIST_SORT_NEWEST = Sort.by(Sort.Direction.DESC, "id");

    /** {@code sort=asc}: mã / id cũ nhất trước. */
    private static final Sort LIST_SORT_OLDEST = Sort.by(Sort.Direction.ASC, "id");

    /** Inter 3 dòng 20: chỉ tạo đợt giao khi đơn Chờ giao / Giao một phần. */
    private static final Set<OrderState> CREATABLE_ORDER_STATES = EnumSet.of(OrderState.TO_SHIP, OrderState.PARTIAL);

    /** Nhãn chuyến giao — mỗi đơn giao một lần, trọn đơn (giống checkout web). */
    static final String WHOLE_ORDER_LABEL = "Trọn đơn";

    private static final DateTimeFormatter EVENT_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /** Ngày lịch cửa hàng — khớp FE {@code todayISO()} / cột {@code scheduledDate}. */
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final DeliveryRepository deliveryRepository;
    private final SalesOrderRepository salesOrderRepository;
    private final SalesOrderLineRepository salesOrderLineRepository;
    private final OrderEventRepository orderEventRepository;
    private final OrderAllocationService orderAllocationService;
    private final SalesReturnRepository salesReturnRepository;
    private final UserRepository userRepository;
    private final CustomerAddressRepository customerAddressRepository;
    private final BusinessCodeService businessCodeService;
    private final AuditLogService auditLogService;
    private final ShippingFeeService shippingFeeService;
    private final ShippingCarrierService shippingCarrierService;
    private final AppConfigService appConfigService;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;
    private CustomerOrderNotifier customerOrderNotifier;

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired
    void setCustomerOrderNotifier(CustomerOrderNotifier customerOrderNotifier) {
        this.customerOrderNotifier = customerOrderNotifier;
    }

    private void emitDelivery(Delivery delivery) {
        if (realtimeEvents == null || delivery == null || delivery.getId() == null) {
            return;
        }
        // Chỉ dùng id — không gọi orderUpdated(SalesOrder) vì sau issueOutHeld (clearAutomatically)
        // lazy customer có thể chưa init → LazyInitializationException → toast 500.
        Long orderId = delivery.getOrder() == null ? null : delivery.getOrder().getId();
        realtimeEvents.deliveryUpdated(delivery.getId(), orderId);
        if (orderId != null) {
            realtimeEvents.orderUpdated(orderId, RealtimeEventService.customerUserId(delivery.getOrder()));
        }
    }

    public DeliveryService(
            DeliveryRepository deliveryRepository,
            SalesOrderRepository salesOrderRepository,
            SalesOrderLineRepository salesOrderLineRepository,
            OrderEventRepository orderEventRepository,
            OrderAllocationService orderAllocationService,
            SalesReturnRepository salesReturnRepository,
            UserRepository userRepository,
            CustomerAddressRepository customerAddressRepository,
            BusinessCodeService businessCodeService,
            AuditLogService auditLogService,
            ShippingFeeService shippingFeeService,
            ShippingCarrierService shippingCarrierService,
            AppConfigService appConfigService,
            Clock clock) {
        this.deliveryRepository = deliveryRepository;
        this.salesOrderRepository = salesOrderRepository;
        this.salesOrderLineRepository = salesOrderLineRepository;
        this.orderEventRepository = orderEventRepository;
        this.orderAllocationService = orderAllocationService;
        this.salesReturnRepository = salesReturnRepository;
        this.userRepository = userRepository;
        this.customerAddressRepository = customerAddressRepository;
        this.businessCodeService = businessCodeService;
        this.auditLogService = auditLogService;
        this.shippingFeeService = shippingFeeService;
        this.shippingCarrierService = shippingCarrierService;
        this.appConfigService = appConfigService;
        this.clock = clock;
    }

    /** Danh sách đợt giao cho màn Giao hàng (web nội bộ). */
    @Transactional(readOnly = true)
    public PageResponse<DeliveryListItemResponse> search(
            String q,
            String state,
            String date,
            String timeWindow,
            String fulfillmentMethod,
            String sort,
            int page,
            int pageSize) {
        boolean oldestFirst = "asc".equalsIgnoreCase(sort == null ? "" : sort.trim());
        LocalDate day = parseDate(date);
        // Lọc ngày (Hôm nay): ưu tiên Chờ giao / Đang giao — Sort.unsorted để Criteria orderBy không bị đè.
        Sort listSort = day != null ? Sort.unsorted() : (oldestFirst ? LIST_SORT_OLDEST : LIST_SORT_NEWEST);
        var spec = DeliverySpecifications.search(
                q,
                parseState(state),
                day,
                timeWindow,
                parseFulfillmentMethod(fulfillmentMethod));
        if (day != null) {
            spec = spec.and(DeliverySpecifications.boardOrder(oldestFirst));
        }
        Page<Delivery> deliveries = deliveryRepository.findAll(spec, PageRequests.of(page, pageSize, listSort));
        Map<Long, Integer> orderKhay = orderKhayForWholeOrderLegs(deliveries.getContent());
        return PageResponse.from(deliveries.map(
                delivery -> DeliveryListItemResponse.from(delivery, orderKhay.get(delivery.getOrder().getId()))));
    }

    /**
     * Đợt giao "Trọn đơn" (checkout tạo, {@code items} rỗng) giao cả đơn → tổng khay lấy từ các dòng đơn.
     * Gom 1 query cho cả trang.
     */
    private Map<Long, Integer> orderKhayForWholeOrderLegs(List<Delivery> deliveries) {
        Set<Long> orderIds = deliveries.stream()
                .filter(delivery -> delivery.getItems().isEmpty())
                .map(delivery -> delivery.getOrder().getId())
                .collect(Collectors.toSet());
        if (orderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Integer> totals = new HashMap<>();
        for (Object[] row : deliveryRepository.sumQtyKhayByOrderIds(orderIds)) {
            totals.put((Long) row[0], row[1] == null ? 0 : ((Number) row[1]).intValue());
        }
        return totals;
    }

    /**
     * Tạo giao hàng cho đơn (web nội bộ, nút "Tạo giao hàng" ở chi tiết đơn) — áp dụng cả đơn Sales tạo /
     * từ yêu cầu / từ báo giá (checkout web tự có đợt "Trọn đơn").
     * <ul>
     *   <li>Đơn Chờ giao / Giao một phần; đơn vượt hạn mức phải được Chủ duyệt.</li>
     *   <li>Ngày giao bắt buộc, không ở quá khứ; khung giờ (nếu có) thuộc {@link DeliveryTimeWindows}.</li>
     *   <li>Giao tận nơi / đối tác: cần địa chỉ (mặc định địa chỉ trên đơn) thuộc đúng khách của đơn;
     *       khoảng cách / trong bán kính chép từ địa chỉ (đã tính bằng Goong lúc lưu địa chỉ).</li>
     *   <li>Cách giao chỉ là nhãn (Shop tự giao / Khách đến lấy / Đối tác giao), không gán nhân viên giao.</li>
     *   <li>Một đơn giao một lần, trọn đơn: đơn đã có chuyến chưa thất bại → 409; chuyến trước thất bại
     *       thì được tạo chuyến mới (giao lại), trừ khi đã có phiếu nhận hàng về kho (TH gắn delivery)
     *       chưa hủy → 409. Mỗi dòng phải giao đủ số khay đặt.</li>
     *   <li>Giới hạn số chuyến theo km ({@code bus_handoff_km}, mặc định 30):
     *       ≤ ngưỡng → tối đa 2 chuyến (1 + 1 giao lại); &gt; ngưỡng (nhà xe) → chỉ 1 chuyến.</li>
     *   <li>Mã chuyến giao theo dãy chung {@code DL-<năm>-<số>} ({@link BusinessCodeService}).</li>
     * </ul>
     * Khóa dòng đơn trong lúc kiểm tra để 2 người tạo cùng lúc không ra 2 chuyến.
     */
    @Transactional
    public DeliveryListItemResponse create(DeliveryCreateRequest request, Long actorId) {
        if (request == null || request.orderId() == null) {
            throw ApiException.badRequest("Thiếu đơn hàng");
        }
        SalesOrder order = salesOrderRepository
                .findByIdForUpdate(request.orderId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        if (order.isOverLimit() && order.getApprovedBy() == null) {
            throw ApiException.conflict("Đơn vượt hạn mức, cần Chủ cửa hàng duyệt trước");
        }
        if (!CREATABLE_ORDER_STATES.contains(order.getState())) {
            throw ApiException.conflict("Chỉ tạo đợt giao khi đơn ở trạng thái Chờ giao hoặc Giao một phần");
        }

        FulfillmentMethod method = (request.fulfillmentMethod() != null
                        ? request.fulfillmentMethod()
                        : order.getFulfillmentMethod())
                .normalized();

        LocalDate scheduledDate = parseDate(request.scheduledDate());
        if (scheduledDate == null) {
            throw ApiException.badRequest("Vui lòng chọn ngày giao");
        }
        if (scheduledDate.isBefore(todayVn())) {
            throw ApiException.badRequest("Ngày giao không được ở quá khứ");
        }
        order = requireShelfLifeForDelivery(order, scheduledDate, actorId);
        String timeWindow = Strings.trimToNull(request.timeWindow());
        if (timeWindow != null && !DeliveryTimeWindows.isValid(timeWindow)) {
            throw ApiException.badRequest(
                    "Khung giờ không hợp lệ (chọn " + String.join(", ", DeliveryTimeWindows.ALL) + ")");
        }

        CustomerAddress address = method == FulfillmentMethod.PICKUP ? null : resolveAddress(order, request.addressId());

        List<Delivery> existing = deliveryRepository.findByOrder_IdOrderByIdAsc(order.getId());
        if (existing.stream().anyMatch(d -> d.getState() != DeliveryState.FAILED)) {
            throw ApiException.conflict(
                    "Đơn đã có chuyến giao — mỗi đơn giao một lần (trọn đơn), chỉ tạo lại khi chuyến trước thất bại");
        }
        // Đã nhận hàng về kho (TH gắn delivery, chưa hủy) → không giao lại.
        if (hasActiveReceiveBack(existing)) {
            throw ApiException.conflict(
                    "Đơn đã nhận hàng về kho sau giao thất bại — không tạo giao lại");
        }
        boolean addressChanged = isDifferentAddress(order, address);
        BigDecimal distanceKm = addressChanged
                ? kmOf(shippingFeeService.resolveAddressDistance(address))
                : resolveDistanceKm(order, address);
        int handoffKm = Math.max(0, appConfigService.busHandoffKm());
        int maxAttempts = maxDeliveryAttempts(distanceKm, handoffKm);
        int attempt = existing.size() + 1;
        if (attempt > maxAttempts) {
            throw ApiException.conflict(maxAttemptsExceededMessage(distanceKm, handoffKm, maxAttempts));
        }
        List<SalesOrderLine> lines = salesOrderLineRepository.findByOrder_IdOrderByIdAsc(order.getId());
        List<DeliveryItem> items = wholeOrderItems(lines, request.items());
        String legLabel = WHOLE_ORDER_LABEL;

        Delivery delivery = new Delivery();
        delivery.setOrder(order);
        delivery.setCode(businessCodeService.nextDeliveryCode());
        delivery.setLegLabel(legLabel);
        delivery.setScheduledDate(scheduledDate);
        delivery.setTimeWindow(timeWindow);
        delivery.setFulfillmentMethod(method);
        delivery.setAddress(address);
        delivery.setInRadius(address == null || address.isInDeliveryRadius());
        delivery.setDistanceKm(distanceKm);
        // Đổi sang địa chỉ khác địa chỉ trên đơn → snapshot người nhận + km theo địa chỉ mới
        // (km đường đi Goong → chim bay), để ngưỡng nhà xe / nhân viên tính đúng điểm nhận.
        ShippingSnapshots.applyDelivery(delivery, addressChanged ? null : order, address);
        if (addressChanged) {
            delivery.setDistanceKm(distanceKm);
        }
        delivery.setItems(items);
        delivery.setState(DeliveryState.READY);
        delivery.setNote(Strings.trimToNull(request.note()));
        if (attempt > 1) {
            applyRedeliveryFee(delivery, order, existing);
        }
        Delivery saved = deliveryRepository.save(delivery);

        int qtyKhay = items.stream().mapToInt(DeliveryItem::qtyKhay).sum();
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        String redeliveryNote = saved.getRedeliveryFee() == null
                ? ""
                : (saved.getRedeliveryFee().signum() == 0
                        ? " · giao lại miễn phí"
                        : " · phí giao lại " + saved.getRedeliveryFee().toPlainString() + "₫");
        addEvent(order, "delivery", "Tạo giao hàng " + legLabel
                + (attempt > 1 ? " (giao lại lần " + attempt + ")" : "")
                + " · " + scheduledDate.format(EVENT_DATE)
                + (timeWindow == null ? "" : " " + timeWindow) + " · " + qtyKhay + " khay"
                + redeliveryNote, actor);

        Map<String, Object> detail = new HashMap<>();
        detail.put("orderId", order.getId());
        detail.put("legLabel", legLabel);
        detail.put("attempt", attempt);
        detail.put("scheduledDate", scheduledDate.toString());
        detail.put("fulfillmentMethod", method.code());
        detail.put("qtyKhay", qtyKhay);
        auditLogService.record(actorId, "create", "delivery", saved.getId(), detail);
        emitDelivery(saved);

        return DeliveryListItemResponse.from(saved, null);
    }

    /** Địa chỉ giao: gửi lên hoặc địa chỉ trên đơn; phải thuộc đúng khách của đơn. */
    private CustomerAddress resolveAddress(SalesOrder order, Long requestedAddressId) {
        Long addressId = requestedAddressId != null
                ? requestedAddressId
                : (order.getShipAddress() == null ? null : order.getShipAddress().getId());
        if (addressId == null) {
            throw ApiException.badRequest("Đợt giao tận nơi cần địa chỉ giao hàng");
        }
        CustomerAddress address = customerAddressRepository
                .findById(addressId)
                .orElseThrow(() -> ApiException.badRequest("Không tìm thấy địa chỉ giao hàng"));
        Long orderCustomerId = order.getCustomer() == null ? null : order.getCustomer().getId();
        Long addressCustomerId = address.getCustomer() == null ? null : address.getCustomer().getId();
        if (orderCustomerId == null || !orderCustomerId.equals(addressCustomerId)) {
            throw ApiException.badRequest("Địa chỉ không thuộc khách của đơn");
        }
        return address;
    }

    /** Địa chỉ giao được chọn khác địa chỉ đã chụp trên đơn. */
    static boolean isDifferentAddress(SalesOrder order, CustomerAddress address) {
        if (order == null || address == null || address.getId() == null) {
            return false;
        }
        CustomerAddress orderAddress = order.getShipAddress();
        return orderAddress != null && !address.getId().equals(orderAddress.getId());
    }

    private static BigDecimal kmOf(com.hbsisms.feature.goong.DistanceResult dist) {
        return dist == null ? null : dist.distanceKm();
    }

    /** Km trên đơn, fallback địa chỉ giao. */
    static BigDecimal resolveDistanceKm(SalesOrder order, CustomerAddress address) {
        if (order != null && order.getDistanceKm() != null) {
            return order.getDistanceKm();
        }
        return address == null ? null : address.getDistanceKm();
    }

    /**
     * ≤ ngưỡng nhà xe → tối đa 2 chuyến (1 + 1 giao lại); &gt; ngưỡng → 1 chuyến.
     * Thiếu km (vd. lấy tại quầy) → cho phép tối đa 2.
     */
    static int maxDeliveryAttempts(BigDecimal distanceKm, int handoffKm) {
        if (distanceKm != null && handoffKm > 0 && distanceKm.compareTo(BigDecimal.valueOf(handoffKm)) > 0) {
            return 1;
        }
        return 2;
    }

    private static String maxAttemptsExceededMessage(BigDecimal distanceKm, int handoffKm, int maxAttempts) {
        boolean far =
                distanceKm != null && handoffKm > 0 && distanceKm.compareTo(BigDecimal.valueOf(handoffKm)) > 0;
        if (far) {
            return "Đơn gửi nhà xe (>" + handoffKm + " km) chỉ giao một lần — không tạo giao lại";
        }
        return "Đơn trong " + handoffKm + " km chỉ giao tối đa " + maxAttempts + " lần";
    }

    /**
     * Phiếu nhận hàng về (TH gắn delivery) chưa hủy trên bất kỳ chuyến thất bại nào của đơn.
     * Khi đã nhận về kho / đang chờ kiểm nhận → không cho tạo giao lại.
     */
    private boolean hasActiveReceiveBack(List<Delivery> deliveries) {
        for (Delivery delivery : deliveries) {
            if (delivery.getState() != DeliveryState.FAILED) {
                continue;
            }
            if (!salesReturnRepository
                    .findByDelivery_IdAndStatusNot(delivery.getId(), ReturnStatus.REJECTED)
                    .isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Một đơn giao một lần, trọn đơn: mỗi dòng phải giao đủ số khay đã đặt.
     * {@code requested} rỗng → hệ thống tự lấy đủ các dòng của đơn.
     */
    private static List<DeliveryItem> wholeOrderItems(List<SalesOrderLine> orderLines, List<DeliveryItem> requested) {
        List<DeliveryItem> full = orderLines.stream()
                .filter(line -> line.getQtyKhay() > 0)
                .map(line -> new DeliveryItem(line.getId(), line.getQtyKhay()))
                .toList();
        if (full.isEmpty()) {
            throw ApiException.conflict("Đơn không có khay nào để giao");
        }
        if (requested == null || requested.isEmpty()) {
            return full;
        }
        Set<Long> orderLineIds = orderLines.stream().map(SalesOrderLine::getId).collect(Collectors.toSet());
        Map<Long, Integer> got = new HashMap<>();
        for (DeliveryItem item : requested) {
            if (item == null || item.orderLineId() == null) {
                throw ApiException.badRequest("Thiếu dòng hàng trong chuyến giao");
            }
            if (!orderLineIds.contains(item.orderLineId())) {
                throw ApiException.badRequest("Dòng hàng không thuộc đơn này");
            }
            if (got.put(item.orderLineId(), item.qtyKhay()) != null) {
                throw ApiException.badRequest("Dòng hàng bị lặp trong chuyến giao");
            }
        }
        for (SalesOrderLine line : orderLines) {
            if (got.getOrDefault(line.getId(), 0) != line.getQtyKhay()) {
                throw ApiException.conflict("Mỗi đơn giao một lần, trọn đơn — dòng #" + line.getId()
                        + " phải giao đủ " + line.getQtyKhay() + " khay");
            }
        }
        return full;
    }

    private static final int MAX_PROOF_IMAGES = 5;

    /**
     * Cập nhật đợt giao: bắt đầu (có người giao) / đã giao (ảnh bằng chứng + chi phí thực tế) / thất bại (lý do).
     */
    @Transactional
    public void update(Long id, DeliveryUpdateRequest request, Long actorId) {
        String note = request == null ? null : Strings.trimToNull(request.note());
        List<String> proofUrls = request == null ? List.of() : normalizeProofUrls(request.proofImageUrls());
        if (request == null
                || (request.state() == null
                        && note == null
                        && request.shipperType() == null
                        && Strings.trimToNull(request.shipperName()) == null
                        && request.actualCost() == null
                        && request.failureReason() == null
                        && proofUrls.isEmpty())) {
            throw ApiException.badRequest("Không có trường nào để cập nhật");
        }
        Delivery delivery = deliveryRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đợt giao"));

        boolean delivered = delivery.getState() == DeliveryState.DELIVERED;
        if (delivered && request.state() != null) {
            throw ApiException.conflict("Đợt giao đã hoàn tất");
        }
        if (delivery.getState() == DeliveryState.FAILED && request.state() != null) {
            throw ApiException.conflict("Đợt giao đã thất bại, không thể đổi trạng thái");
        }
        // Đã giao: vẫn cho bổ sung/sửa người giao + chi phí thật + ảnh bằng chứng (không đổi trạng thái).
        if (delivered
                && request.shipperType() == null
                && Strings.trimToNull(request.shipperName()) == null
                && request.actualCost() == null
                && note == null
                && proofUrls.isEmpty()) {
            throw ApiException.conflict("Đợt giao đã hoàn tất");
        }

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        if (note != null) {
            delivery.setNote(note);
        }
        if (request.state() != null) {
            applyState(delivery, request, note, proofUrls, actor, actorId);
        } else {
            if (request.shipperType() != null || Strings.trimToNull(request.shipperName()) != null) {
                applyShipper(delivery, request.shipperType(), request.shipperName());
                if (request.shipperType() != null) {
                    requireShipperMatchesDistance(delivery);
                }
            }
            if (request.actualCost() != null) {
                delivery.setActualCost(request.actualCost().max(java.math.BigDecimal.ZERO));
            }
            if (!proofUrls.isEmpty()) {
                delivery.setProofImageUrls(proofUrls);
            }
        }
        deliveryRepository.save(delivery);
        emitDelivery(delivery);
    }

    private void applyState(
            Delivery delivery,
            DeliveryUpdateRequest request,
            String note,
            List<String> proofUrls,
            AppUser actor,
            Long actorId) {
        DeliveryState target = request.state();
        DeliveryState current = delivery.getState();
        boolean pickup = delivery.getFulfillmentMethod().normalized() == FulfillmentMethod.PICKUP;
        Set<DeliveryState> allowed = (pickup ? ALLOWED_PICKUP : ALLOWED).getOrDefault(current, Set.of());
        if (!allowed.contains(target)) {
            throw ApiException.conflict("Không thể chuyển đợt giao sang trạng thái này");
        }

        SalesOrder order = delivery.getOrder();
        OrderState orderState = order.getState();
        if (orderState != OrderState.TO_SHIP && orderState != OrderState.PARTIAL) {
            throw ApiException.conflict(
                    "Chỉ được bắt đầu/cập nhật giao khi đơn ở trạng thái Chờ giao hoặc Giao một phần");
        }

        if (target == DeliveryState.GOING) {
            LocalDate scheduled = delivery.getScheduledDate();
            LocalDate today = todayVn();
            if (scheduled != null && scheduled.isAfter(today)) {
                throw ApiException.conflict(
                        "Chưa đến ngày giao (" + scheduled.format(EVENT_DATE) + ") — chưa thể bắt đầu giao");
            }
            applyShipper(delivery, request.shipperType(), request.shipperName());
            if (delivery.getShipperType() == null || Strings.trimToNull(delivery.getShipperName()) == null) {
                throw ApiException.badRequest("Giao tận nơi cần chọn người giao (nhân viên hoặc đơn vị vận chuyển)");
            }
            requireShipperMatchesDistance(delivery);
            if (delivery.getShipperType() == ShipperType.CARRIER) {
                applyCarrierPickupStop(delivery, request.carrierStopId(), request.carrierDriverId());
            } else {
                clearCarrierPickupStop(delivery);
            }
            order = requireShelfLifeForDelivery(order, today, actorId);
        }

        if (target == DeliveryState.DELIVERED
                && CollectOnDelivery.matches(order)
                && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict(
                    "Đơn COD — cần ghi nhận thanh toán đủ trước khi xác nhận đã giao");
        }

        if (target == DeliveryState.FAILED && !pickup) {
            DeliveryFailureReason failureReason = request.failureReason();
            if (failureReason == null) {
                throw ApiException.badRequest("Vui lòng chọn lý do giao thất bại");
            }
            if (failureReason == DeliveryFailureReason.OTHER && note == null) {
                throw ApiException.badRequest("Lý do khác cần ghi chú");
            }
            delivery.setFailureReason(failureReason);
        }

        if (target == DeliveryState.DELIVERED) {
            if (proofUrls.isEmpty() && !pickup) {
                throw ApiException.badRequest("Vui lòng tải ảnh bằng chứng đã giao hàng");
            }
            if (!proofUrls.isEmpty()) {
                delivery.setProofImageUrls(proofUrls);
            }
            if (request.actualCost() != null) {
                delivery.setActualCost(request.actualCost().max(java.math.BigDecimal.ZERO));
            }
        }

        delivery.setState(target);
        String leg = delivery.getLegLabel() == null ? delivery.getCode() : delivery.getLegLabel();

        if (target == DeliveryState.GOING) {
            delivery.setStartedAt(Instant.now(clock));
            String who = delivery.getShipperType().label() + " · " + delivery.getShipperName();
            addEvent(
                    order,
                    "delivery",
                    "Bắt đầu giao " + leg + " · " + methodLabel(delivery.getFulfillmentMethod()) + " · " + who,
                    actor);
            if (delivery.getShipperType() == ShipperType.CARRIER) {
                notifyCustomerDelivery(order, "order-shipping", "Hàng đã gửi nhà xe", carrierSentMessage(order, delivery));
            } else {
                notifyCustomerDelivery(order, "order-shipping", "Đơn đang được giao", "Đơn #" + codeOf(order) + " đang trên đường giao.");
            }
        } else if (target == DeliveryState.FAILED) {
            String reasonLabel = delivery.getFailureReason() == null
                    ? ""
                    : ": " + delivery.getFailureReason().label();
            String extra = note == null ? "" : (reasonLabel.isEmpty() ? ": " + note : " — " + note);
            addEvent(
                    order,
                    "delivery",
                    (pickup ? "Khách không đến lấy " : "Giao thất bại ") + leg + reasonLabel + extra,
                    actor);
            notifyCustomerDelivery(
                    order,
                    "order-delivery-failed",
                    pickup ? "Chưa nhận được hàng" : "Giao hàng thất bại",
                    "Đơn #" + codeOf(order) + (pickup ? " — bạn chưa đến lấy hàng." : " giao không thành công.")
                            + (note == null || note.isBlank() ? "" : " " + note));
        } else if (target == DeliveryState.DELIVERED) {
            delivery.setDeliveredAt(Instant.now(clock));
            String costNote = delivery.getActualCost() == null
                    ? ""
                    : " · chi phí thực tế " + delivery.getActualCost().toPlainString() + "₫";
            addEvent(
                    order,
                    "delivery",
                    (pickup ? "Khách đã nhận " : "Đã giao ")
                            + leg
                            + costNote
                            + (proofUrls.isEmpty() ? "" : " · " + proofUrls.size() + " ảnh bằng chứng"),
                    actor);
            syncOrderAfterDelivery(order, actor, actorId);
        }

        Map<String, Object> detail = new HashMap<>();
        detail.put("state", target.code());
        if (note != null) {
            detail.put("note", note);
        }
        if (delivery.getShipperName() != null) {
            detail.put("shipperName", delivery.getShipperName());
            detail.put("shipperType", delivery.getShipperType() == null ? null : delivery.getShipperType().code());
        }
        if (delivery.getFailureReason() != null) {
            detail.put("failureReason", delivery.getFailureReason().code());
        }
        if (delivery.getActualCost() != null) {
            detail.put("actualCost", delivery.getActualCost());
        }
        if (!proofUrls.isEmpty()) {
            detail.put("proofImageUrls", proofUrls);
        }
        auditLogService.record(actorId, "update", "delivery", delivery.getId(), detail);
    }

    /** Chuẩn hoá URL ảnh bằng chứng: bỏ trống, tối đa {@link #MAX_PROOF_IMAGES}, chỉ https. */
    static List<String> normalizeProofUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String item : raw) {
            String url = Strings.trimToNull(item);
            if (url == null) {
                continue;
            }
            String lower = url.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("https://")) {
                throw ApiException.badRequest("Ảnh bằng chứng phải là đường dẫn https");
            }
            if (!out.contains(url)) {
                out.add(url);
            }
            if (out.size() > MAX_PROOF_IMAGES) {
                throw ApiException.badRequest("Tối đa " + MAX_PROOF_IMAGES + " ảnh bằng chứng");
            }
        }
        return List.copyOf(out);
    }

    private static void applyShipper(Delivery delivery, ShipperType type, String name) {
        if (type != null) {
            delivery.setShipperType(type);
        }
        String trimmed = Strings.trimToNull(name);
        if (trimmed != null) {
            delivery.setShipperName(trimmed);
            delivery.setCarrier(trimmed);
        }
    }

    /** «Đơn #DH-1 đã gửi Nhà xe Hải Âu, tài xế Hùng 0912345678, biển số 15B-123.45.» */
    private static String carrierSentMessage(SalesOrder order, Delivery delivery) {
        String plate = delivery.getDriverLicensePlate();
        return "Đơn #" + codeOf(order) + " đã gửi " + delivery.getShipperName()
                + ", tài xế " + delivery.getDriverName() + " " + delivery.getDriverPhone()
                + (plate == null ? "" : ", biển số " + plate) + ".";
    }

    /** Gắn snapshot điểm dừng + tài xế nhà xe khi bắt đầu gửi. */
    private void applyCarrierPickupStop(Delivery delivery, Long carrierStopId, Long carrierDriverId) {
        ShippingCarrierStop stop = shippingCarrierService.requireActiveStop(carrierStopId);
        ShippingCarrier carrier = stop.getCarrier();
        ShippingCarrierDriver driver =
                shippingCarrierService.requireDriverOfCarrier(carrier.getId(), carrierDriverId);
        delivery.setDriverName(driver.getName());
        delivery.setDriverPhone(driver.getPhone());
        delivery.setDriverLicensePlate(driver.getLicensePlate());
        String displayName = carrier.displayName();
        delivery.setShipperType(ShipperType.CARRIER);
        delivery.setShipperName(displayName);
        delivery.setCarrier(displayName);
        delivery.setCarrierPhone(Strings.trimToNull(carrier.getPhone()));
        delivery.setCarrierId(carrier.getId());
        delivery.setCarrierStopId(stop.getId());
        delivery.setPickupStopName(stop.getName());
        delivery.setPickupStopAddressText(stop.getAddressText());
        delivery.setPickupStopLat(stop.getLatitude());
        delivery.setPickupStopLng(stop.getLongitude());
        GeoPoint customer = ShippingCarrierService.resolveCustomerPoint(delivery);
        if (customer != null) {
            delivery.setPickupStopDistanceKm(
                    GeoDistance.kmBetween(customer, new GeoPoint(stop.getLatitude(), stop.getLongitude())));
        } else {
            delivery.setPickupStopDistanceKm(null);
        }
    }

    private static void clearCarrierPickupStop(Delivery delivery) {
        delivery.setCarrierId(null);
        delivery.setCarrierStopId(null);
        delivery.setCarrierPhone(null);
        delivery.setDriverName(null);
        delivery.setDriverPhone(null);
        delivery.setDriverLicensePlate(null);
        delivery.setPickupStopName(null);
        delivery.setPickupStopAddressText(null);
        delivery.setPickupStopLat(null);
        delivery.setPickupStopLng(null);
        delivery.setPickupStopDistanceKm(null);
    }

    /**
     * Người giao theo km của chuyến, cùng mốc với cách tính phí: từ {@code bus_handoff_km} trở lên gửi nhà xe,
     * gần hơn do nhân viên giao. Chuyến chưa có km hoặc chưa đặt ngưỡng thì chọn loại nào cũng được.
     */
    private void requireShipperMatchesDistance(Delivery delivery) {
        BigDecimal km = delivery.getDistanceKm();
        int handoffKm = Math.max(0, appConfigService.busHandoffKm());
        if (km == null || handoffKm == 0) {
            return;
        }
        ShipperType required =
                km.compareTo(BigDecimal.valueOf(handoffKm)) >= 0 ? ShipperType.CARRIER : ShipperType.STAFF;
        if (delivery.getShipperType() == required) {
            return;
        }
        throw ApiException.badRequest(
                required == ShipperType.CARRIER
                        ? "Đơn từ " + handoffKm + " km trở lên chỉ gửi nhà xe"
                        : "Đơn dưới " + handoffKm + " km chỉ do nhân viên cửa hàng giao");
    }

    /**
     * Giao lại luôn miễn phí — cước đã thu lúc đặt (NV) hoặc khách trả nhà xe ngoài đơn.
     * Giữ cột {@code redeliveryFee = 0} để audit / hiển thị «giao lại miễn phí».
     */
    private void applyRedeliveryFee(Delivery delivery, SalesOrder order, List<Delivery> existing) {
        delivery.setRedeliveryFee(java.math.BigDecimal.ZERO);
    }

    /** Nhãn cách giao (khớp {@code fulfillmentLabels} của web nội bộ). */
    static String methodLabel(FulfillmentMethod method) {
        if (method == null) {
            return "Giao tận nơi";
        }
        return switch (method.normalized()) {
            case SHOP_DELIVERY, PARTNER_DELIVERY -> "Giao tận nơi";
            case PICKUP -> "Nhận tại cửa hàng";
        };
    }

    /**
     * Đồng bộ trạng thái đơn theo tổng khay đã giao. Đợt giao không có danh sách hàng ({@code items} rỗng —
     * đợt "Trọn đơn" checkout web tự tạo) được tính là giao đủ cả đơn, giống cách màn Giao hàng hiển thị.
     */
    private void syncOrderAfterDelivery(SalesOrder order, AppUser actor, Long actorId) {
        Long orderId = order.getId();
        int ordered = salesOrderLineRepository.findByOrder_IdOrderByIdAsc(orderId).stream()
                .mapToInt(SalesOrderLine::getQtyKhay)
                .sum();
        int deliveredKhay = 0;
        for (Delivery d : deliveryRepository.findByOrder_IdOrderByIdAsc(orderId)) {
            if (d.getState() != DeliveryState.DELIVERED) {
                continue;
            }
            List<DeliveryItem> items = d.getItems();
            if (items == null || items.isEmpty()) {
                deliveredKhay = Math.max(deliveredKhay, ordered);
                continue;
            }
            for (DeliveryItem item : items) {
                deliveredKhay += item.qtyKhay();
            }
        }

        OrderState next;
        if (ordered > 0 && deliveredKhay >= ordered) {
            next = OrderState.DELIVERED;
        } else if (deliveredKhay > 0) {
            next = OrderState.PARTIAL;
        } else {
            return;
        }

        if (order.getState() == next
                || order.getState() == OrderState.COMPLETED
                || order.getState() == OrderState.CANCELLED) {
            return;
        }

        if (next == OrderState.DELIVERED) {
            Long orderIdForSave = order.getId();
            orderAllocationService.issueOutHeldForOrder(order, actorId);
            // clearAutomatically trong issueOutHeld detach order — reload trước khi set state.
            SalesOrder current = salesOrderRepository.findById(orderIdForSave).orElse(order);
            // Nhận tại quầy: nhân viên đã giao tận tay → hoàn tất luôn, không chờ khách xác nhận trên web.
            if (isPickup(current)) {
                current.setState(OrderState.COMPLETED);
                salesOrderRepository.save(current);
                addEvent(current, "completed", "Khách đã nhận tại quầy — hoàn tất đơn", actor);
                notifyCustomerDelivery(
                        current,
                        "order-completed",
                        "Đơn hàng hoàn tất",
                        "Đơn #" + codeOf(current) + " đã hoàn tất tại quầy. Cảm ơn bạn!");
                return;
            }
            // Giao đủ → Đã giao; khách (hoặc sale) xác nhận nhận hàng mới COMPLETED.
            current.setState(OrderState.DELIVERED);
            salesOrderRepository.save(current);
            addEvent(current, "delivered", "Đã giao đủ hàng", actor);
            notifyCustomerDelivery(
                    current,
                    "order-delivered",
                    "Đã giao hàng",
                    "Đơn #" + codeOf(current)
                            + " đã giao đủ. Vui lòng mở đơn và bấm «Đã nhận hàng» để hoàn tất.");
        } else {
            order.setState(OrderState.PARTIAL);
            salesOrderRepository.save(order);
        }
    }

    private static boolean isPickup(SalesOrder order) {
        return order.getFulfillmentMethod() == null
                || order.getFulfillmentMethod().normalized() == FulfillmentMethod.PICKUP;
    }

    private static String codeOf(SalesOrder order) {
        return order.getCode() == null ? "" : order.getCode();
    }

    private void notifyCustomerDelivery(SalesOrder order, String type, String title, String body) {
        if (customerOrderNotifier != null) {
            customerOrderNotifier.notify(order, type, title, body);
        }
    }

    private void addEvent(SalesOrder order, String type, String description, AppUser actor) {
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(type);
        event.setDescription(description);
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
    }

    private static DeliveryState parseState(String raw) {
        if (Strings.trimToNull(raw) == null) {
            return null;
        }
        try {
            return DeliveryState.fromCode(raw);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static FulfillmentMethod parseFulfillmentMethod(String raw) {
        if (Strings.trimToNull(raw) == null) {
            return null;
        }
        try {
            return FulfillmentMethod.fromCode(raw);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    /**
     * Đổi lô đang giữ chưa đủ HSD tối thiểu tính tới {@code baseDate}; thiếu lô thay thế → 409.
     * Trả đơn đã load lại nếu có đổi lô (entity cũ bị detach).
     */
    private SalesOrder requireShelfLifeForDelivery(SalesOrder order, LocalDate baseDate, Long actorId) {
        int shortage = orderAllocationService.ensureHeldLotsMeetShelfLife(order, baseDate, actorId);
        if (shortage > 0) {
            throw ApiException.conflict(orderAllocationService.shelfLifeShortageMessage(shortage));
        }
        return salesOrderRepository.findById(order.getId()).orElse(order);
    }

    /** «Hôm nay» theo lịch VN — tránh lệch UTC (nửa đêm VN vẫn là hôm trước theo UTC). */
    private LocalDate todayVn() {
        return LocalDate.now(clock.withZone(VN));
    }

    private static LocalDate parseDate(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest("Ngày giao không hợp lệ (định dạng yyyy-MM-dd): " + raw);
        }
    }
}
