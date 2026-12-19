package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.customer.Customer;
import com.hbsisms.feature.payment.PaymentStatus;
import com.hbsisms.feature.payment.payos.PayosLinkCanceller;
import com.hbsisms.feature.production.BomExplosionService;
import com.hbsisms.feature.production.LinkedProductionCanceller;
import com.hbsisms.feature.production.PreorderDueDates;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderPlannedPack;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.CustomerOrderNotifier;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sau khi thu đủ cọc: không hold tồn web; tạo lệnh SX nháp đủ số lượng theo đơn
 * → {@link OrderState#IN_PRODUCTION}. Khi SX/nhập kho xong (hold sau nhập TP): chuyển
 * {@link OrderState#AWAITING_SETTLEMENT}.
 */
@Service
public class PreorderFulfillmentService {

    private static final Logger log = LoggerFactory.getLogger(PreorderFulfillmentService.class);

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final SalesOrderRepository salesOrderRepository;
    private final OrderEventRepository orderEventRepository;
    private final OrderAllocationService orderAllocationService;
    private final ProductionOrderRepository productionOrderRepository;
    private final BomExplosionService bomExplosionService;
    private final BusinessCodeService businessCodeService;
    private final NotificationService notificationService;
    private final Clock clock;
    private final TransactionTemplate requiresNewTx;
    private RealtimeEventService realtimeEvents;
    private CustomerOrderNotifier customerOrderNotifier;
    private OwnerNotifier ownerNotifier;
    private StaffNotifier staffNotifier;
    private AppConfigService appConfigService;
    private PayosLinkCanceller payosLinkCanceller;
    private LinkedProductionCanceller linkedProductionCanceller;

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

    @Autowired
    void setStaffNotifier(StaffNotifier staffNotifier) {
        this.staffNotifier = staffNotifier;
    }

    @Autowired
    void setAppConfigService(AppConfigService appConfigService) {
        this.appConfigService = appConfigService;
    }

    @Autowired
    void setPayosLinkCanceller(PayosLinkCanceller payosLinkCanceller) {
        this.payosLinkCanceller = payosLinkCanceller;
    }

    @Autowired
    void setLinkedProductionCanceller(LinkedProductionCanceller linkedProductionCanceller) {
        this.linkedProductionCanceller = linkedProductionCanceller;
    }

    private void emitOrder(SalesOrder order) {
        if (realtimeEvents != null && order != null) {
            realtimeEvents.orderUpdated(order);
        }
    }

    public PreorderFulfillmentService(
            SalesOrderRepository salesOrderRepository,
            OrderEventRepository orderEventRepository,
            OrderAllocationService orderAllocationService,
            ProductionOrderRepository productionOrderRepository,
            BomExplosionService bomExplosionService,
            BusinessCodeService businessCodeService,
            NotificationService notificationService,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.salesOrderRepository = salesOrderRepository;
        this.orderEventRepository = orderEventRepository;
        this.orderAllocationService = orderAllocationService;
        this.productionOrderRepository = productionOrderRepository;
        this.bomExplosionService = bomExplosionService;
        this.businessCodeService = businessCodeService;
        this.notificationService = notificationService;
        this.clock = clock;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
    }

    /**
     * Gọi sau khi phiếu thu cọc SUCCESS. Idempotent nếu đã {@link PaymentStatus#DEPOSITED}
     * và đã sang sản xuất.
     */
    @Transactional
    public void onDepositReceived(Long orderId, AppUser actor) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy đơn hàng"));
        if (!order.isPreorder()) {
            return;
        }
        if (order.getState() == OrderState.CANCELLED || order.getState() == OrderState.EXPIRED) {
            throw ApiException.conflict("Đơn đã hủy hoặc hết hạn");
        }
        if (order.getState() == OrderState.IN_PRODUCTION
                || order.getState() == OrderState.AWAITING_SETTLEMENT
                || order.getState() == OrderState.PREPARING
                || order.getState() == OrderState.TO_SHIP
                || order.getState() == OrderState.DELIVERED
                || order.getState() == OrderState.COMPLETED) {
            return;
        }
        if (order.getPaymentStatus() != PaymentStatus.DEPOSITED
                && order.getPaymentStatus() != PaymentStatus.PAID) {
            throw ApiException.conflict("Chưa thu đủ tiền cọc");
        }

        // Không hold tồn web lúc cọc — SX đủ số lượng yêu cầu; hold sau khi nhập TP.
        markFullOutstandingForProduction(order);
        order.setAllocationStatus(AllocationStatus.INCOMING);
        salesOrderRepository.save(order);

        int drafts = createProductionDraftsForOrderQty(order, actor);
        order.setState(OrderState.IN_PRODUCTION);
        order.setDepositDueAt(null);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("deposit_confirmed");
        event.setDescription(
                "Đã cọc — không giữ tồn web, tạo " + drafts + " lệnh SX nháp đủ SL; chuyển Đang sản xuất");
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
        emitOrder(order);
        notifyOwnersProductionDraftsFromPreorder(order, drafts);
    }

    private void notifyOwnersProductionDraftsFromPreorder(SalesOrder order, int drafts) {
        if (ownerNotifier == null || drafts <= 0 || order == null) {
            return;
        }
        String code = order.getCode() == null ? "" : order.getCode();
        ownerNotifier.notifyOwners(
                "production-draft",
                "Lệnh SX chờ duyệt",
                "Đơn đặt trước "
                        + code
                        + " đã tạo "
                        + drafts
                        + " lệnh SX nháp — cần duyệt",
                "/production-orders");
    }

    /** Ghi outstanding = đủ số khay đơn để sau nhập TP còn hold được. */
    private void markFullOutstandingForProduction(SalesOrder order) {
        for (SalesOrderLine line : order.getLines()) {
            line.setOutstandingQty(Math.max(0, line.getQtyKhay()));
        }
    }

    /** Chuyển đơn đặt trước sang Chờ tất toán khi phần thiếu đã được đáp ứng. */
    @Transactional
    public void tryAdvanceToSettlement(Long orderId) {
        advanceToSettlement(orderId, null);
    }

    /**
     * Sau thanh toán đủ (PayOS / thu tay): chuyển {@link OrderState#PREPARING} khi đã giữ đủ hàng.
     * <ul>
     *   <li>Preorder: từ {@link OrderState#AWAITING_SETTLEMENT} (sau tất toán)</li>
     *   <li>Đơn thường (báo giá / checkout): từ {@link OrderState#PENDING} hoặc {@link OrderState#CONFIRMED}</li>
     * </ul>
     */
    @Transactional
    public void onFullyPaid(Long orderId, AppUser actor) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElse(null);
        if (order == null) {
            return;
        }
        if (order.getPaymentStatus() != PaymentStatus.PAID) {
            return;
        }

        OrderState state = order.getState();
        boolean fromSettlement = order.isPreorder() && state == OrderState.AWAITING_SETTLEMENT;
        boolean fromUnpaidHold =
                !order.isPreorder() && (state == OrderState.PENDING || state == OrderState.CONFIRMED);
        if (!fromSettlement && !fromUnpaidHold) {
            return;
        }

        orderAllocationService.syncOutstandingFromHolds(order);
        if (order.getAllocationStatus() != AllocationStatus.FULL) {
            log.warn(
                    "Skip auto PREPARING for {}: allocationStatus={}",
                    order.getCode(),
                    order.getAllocationStatus());
            return;
        }
        order.setState(OrderState.PREPARING);
        order.setHoldExpiresAt(null);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("preparing");
        event.setDescription(
                fromSettlement
                        ? "Tất toán xong — bắt đầu chuẩn bị hàng"
                        : "Đã thanh toán đủ — bắt đầu chuẩn bị hàng");
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
        emitOrder(order);
        if (customerOrderNotifier != null) {
            String code = order.getCode() == null ? "" : order.getCode();
            customerOrderNotifier.notify(
                    order,
                    "order-preparing",
                    "Đang chuẩn bị hàng",
                    "Đơn #" + code + " đã tất toán — cửa hàng đang chuẩn bị hàng.");
        }
    }

    /**
     * Sửa đơn kẹt {@link OrderState#IN_PRODUCTION} sau khi TP đã vào kho nhưng allocate/afterCommit lỗi:
     * giữ thêm phần outstanding rồi thử chuyển Chờ tất toán + thông báo.
     *
     * @return số đơn đã chuyển sang {@link OrderState#AWAITING_SETTLEMENT}
     */
    public int reconcileInProductionPreorders() {
        return reconcileInProductionPreorders(null);
    }

    /**
     * @param preferOrderId đơn gắn lệnh SX vừa nhập TP — ưu tiên hold + reclaim lô của lệnh đó
     */
    public int reconcileInProductionPreorders(Long preferOrderId) {
        List<SalesOrder> stuck = salesOrderRepository.findInProductionPreorders();
        if (stuck.isEmpty()) {
            return 0;
        }
        if (preferOrderId != null) {
            stuck = stuck.stream()
                    .sorted((a, b) -> {
                        boolean ap = preferOrderId.equals(a.getId());
                        boolean bp = preferOrderId.equals(b.getId());
                        if (ap == bp) {
                            return 0;
                        }
                        return ap ? -1 : 1;
                    })
                    .toList();
        }
        log.info(
                "Reconciling {} IN_PRODUCTION preorder(s): {} (preferOrderId={})",
                stuck.size(),
                stuck.stream().map(SalesOrder::getCode).toList(),
                preferOrderId);
        // Bắt buộc REQUIRES_NEW: gọi từ afterCommit nhập TP thì @Transactional thường
        // dính session đã đóng → "no transaction is in progress", hàng nằm khả dụng không hold.
        try {
            Integer held = requiresNewTx.execute(status ->
                    orderAllocationService.allocateOutstandingAfterReceipt(null, preferOrderId));
            log.info(
                    "Reconcile allocateOutstandingAfterReceipt held {} tray(s)",
                    held == null ? 0 : held);
        } catch (RuntimeException ex) {
            log.warn(
                    "reconcile allocateOutstandingAfterReceipt failed: {}",
                    ex.getMessage(),
                    ex);
        }
        int advanced = 0;
        for (SalesOrder order : stuck) {
            Long orderId = order.getId();
            String code = order.getCode();
            try {
                requiresNewTx.executeWithoutResult(status -> {
                    SalesOrder fresh = salesOrderRepository
                            .findWithDetailsById(orderId)
                            .orElse(null);
                    if (fresh != null) {
                        int reclaimed = orderAllocationService.reclaimLotsFromLinkedProduction(fresh, null);
                        if (reclaimed > 0) {
                            log.info("Reclaimed {} tray(s) from linked LSX for {}", reclaimed, code);
                            fresh = salesOrderRepository
                                    .findWithDetailsById(orderId)
                                    .orElse(fresh);
                        }
                        orderAllocationService.syncOutstandingFromHolds(fresh);
                        salesOrderRepository.save(fresh);
                        // TẠM (chờ Cường + Khôi chốt): createProductionDraftsForShortage đã bị bỏ ở 20693c7.
                        // LSX nháp đủ số lượng đơn đã tạo lúc khách đặt cọc (createProductionDraftsForOrderQty),
                        // nên không tạo thêm nháp cho phần còn thiếu ở đây để tránh trùng lệnh.
                        if (fresh.getLines().stream().anyMatch(l -> l.getOutstandingQty() > 0)) {
                            log.info("Preorder {} still short after reclaim — production drafts were created at deposit", code);
                        }
                    }
                    advanceToSettlement(orderId, null);
                });
            } catch (RuntimeException ex) {
                log.warn("reconcile tryAdvanceToSettlement {} failed: {}", code, ex.getMessage());
                continue;
            }
            SalesOrder fresh = salesOrderRepository.findWithDetailsById(orderId).orElse(null);
            if (fresh != null && fresh.getState() == OrderState.AWAITING_SETTLEMENT) {
                advanced++;
                log.info("Reconciled preorder {} → AWAITING_SETTLEMENT", fresh.getCode());
            } else if (fresh != null) {
                int outstanding = fresh.getLines().stream().mapToInt(SalesOrderLine::getOutstandingQty).sum();
                log.warn(
                        "Preorder {} still {} after reconcile (outstandingQty={})",
                        fresh.getCode(),
                        fresh.getState(),
                        outstanding);
            }
        }
        return advanced;
    }

    /**
     * Đơn đã tất toán đủ nhưng còn kẹt {@link OrderState#AWAITING_SETTLEMENT} (trước khi có auto PREPARING).
     *
     * @return số đơn chuyển sang {@link OrderState#PREPARING}
     */
    public int reconcileFullyPaidAwaitingPreparing() {
        List<SalesOrder> stuck = salesOrderRepository.findAwaitingSettlementFullyPaidPreorders();
        int advanced = 0;
        for (SalesOrder order : stuck) {
            try {
                requiresNewTx.executeWithoutResult(status -> onFullyPaid(order.getId(), null));
            } catch (RuntimeException ex) {
                log.warn("reconcile onFullyPaid {} failed: {}", order.getCode(), ex.getMessage());
                continue;
            }
            SalesOrder fresh = salesOrderRepository.findById(order.getId()).orElse(null);
            if (fresh != null && fresh.getState() == OrderState.PREPARING) {
                advanced++;
                log.info("Reconciled preorder {} → PREPARING after full payment", fresh.getCode());
            }
        }
        return advanced;
    }

    private void advanceToSettlement(Long orderId, AppUser actor) {
        SalesOrder order = salesOrderRepository
                .findWithDetailsById(orderId)
                .orElse(null);
        if (order == null || !order.isPreorder()) {
            return;
        }
        if (order.getState() != OrderState.IN_PRODUCTION) {
            return;
        }
        // Chỉ chuyển khi đã giữ đủ (không còn outstanding) — nhập kho / SX đều phải đủ số khay.
        boolean stillShort = order.getLines().stream().anyMatch(l -> l.getOutstandingQty() > 0);
        if (stillShort) {
            return;
        }

        // Hủy lệnh SX nháp còn lại (đã nhập kho đủ, không cần SX nữa).
        for (ProductionOrder po : productionOrderRepository.findBySalesOrder_Id(orderId)) {
            if (po.getStatus() == ProductionOrderStatus.DRAFT) {
                po.setStatus(ProductionOrderStatus.CANCELLED);
                po.setNote((po.getNote() == null ? "" : po.getNote() + " — ")
                        + "Hủy vì đã nhập kho đủ hàng cho đơn");
                productionOrderRepository.save(po);
            }
        }

        order.setState(OrderState.AWAITING_SETTLEMENT);
        salesOrderRepository.save(order);

        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType("awaiting_settlement");
        event.setDescription("Hàng sẵn sàng — chờ tất toán phần còn lại");
        event.setCreatedBy(actor);
        orderEventRepository.save(event);
        emitOrder(order);

        try {
            notifyCustomerSettlementReady(order);
        } catch (RuntimeException ex) {
            // Không rollback chuyển trạng thái vì lỗi chuông portal.
            log.warn("notify settlement-ready for {} failed: {}", order.getCode(), ex.getMessage());
        }
        try {
            notifySalesSettlementReady(order);
        } catch (RuntimeException ex) {
            log.warn("notify sales goods-ready for {} failed: {}", order.getCode(), ex.getMessage());
        }
    }

    /** Chuông nhân viên bán hàng: thành phẩm đã nhập kho và giữ đủ cho đơn, chờ khách trả phần còn lại. */
    private void notifySalesSettlementReady(SalesOrder order) {
        if (staffNotifier == null) {
            return;
        }
        staffNotifier.notifyRoles(
                List.of(DefaultRoles.SALES),
                "order-goods-ready",
                "Đơn hàng đã đủ hàng",
                "Đơn " + order.getCode() + " đã đủ hàng trong kho. Khách cần thanh toán phần còn lại "
                        + remainingText(order) + " đồng.",
                "/orders/" + order.getId());
    }

    private static String remainingText(SalesOrder order) {
        BigDecimal paid = order.getPaidAmount() == null ? BigDecimal.ZERO : order.getPaidAmount();
        BigDecimal total = order.getTotal() == null ? BigDecimal.ZERO : order.getTotal();
        return NumberFormat.getInstance(Locale.forLanguageTag("vi-VN"))
                .format(total.subtract(paid).max(BigDecimal.ZERO).setScale(0, RoundingMode.HALF_UP));
    }

    /** Chuông portal: đủ hàng → khách PayOS tất toán phần còn lại. */
    private void notifyCustomerSettlementReady(SalesOrder order) {
        Customer customer = order.getCustomer();
        if (customer == null || customer.getAccountUser() == null) {
            return;
        }
        String amountText = remainingText(order);
        String code = order.getCode() == null ? "" : order.getCode();
        int days = settlementDays();
        String deadlineText = days > 0
                ? " trước " + formatVn(Instant.now(clock).plus(days, ChronoUnit.DAYS))
                        + ", quá hạn đơn sẽ tự hủy và không hoàn cọc"
                : "";
        notificationService.notifyUser(
                customer.getAccountUser(),
                "settlement-ready",
                "Hàng đã sẵn sàng — tất toán phần còn lại",
                "Đơn #"
                        + code
                        + " đã đủ hàng. Vui lòng thanh toán phần còn lại "
                        + amountText
                        + "đ qua PayOS"
                        + deadlineText
                        + ".",
                "/thanh-toan/don/" + code);
    }

    /**
     * Tạo lệnh SX nháp đủ số lượng theo đơn (gom theo quy cách khay).
     * {@code plannedQty} = khay quy đổi 1 kg (= số khay vật lý × cân nặng khay); khóa
     * {@code finishedVariant} để đóng gói đúng khay khách đặt.
     */
    private int createProductionDraftsForOrderQty(SalesOrder order, AppUser actor) {
        Map<Long, BigDecimal> physicalByVariant = new LinkedHashMap<>();
        Map<Long, ProductVariant> variantById = new HashMap<>();
        for (SalesOrderLine line : order.getLines()) {
            int qty = line.getQtyKhay();
            if (qty <= 0) {
                continue;
            }
            ProductVariant variant = line.getVariant();
            if (variant == null || variant.getProduct() == null) {
                continue;
            }
            variantById.put(variant.getId(), variant);
            physicalByVariant.merge(
                    variant.getId(),
                    BigDecimal.valueOf(qty).setScale(4, RoundingMode.HALF_UP),
                    BigDecimal::add);
        }

        List<ProductionOrder> existing = productionOrderRepository.findBySalesOrder_Id(order.getId());
        int created = 0;
        for (Map.Entry<Long, BigDecimal> entry : physicalByVariant.entrySet()) {
            if (entry.getValue().signum() <= 0) {
                continue;
            }
            ProductVariant variant = variantById.get(entry.getKey());
            Product product = variant.getProduct();
            // Lệnh cũ không ghi quy cách khay: coi như đã cover mọi quy cách của SP (không tạo trùng).
            boolean legacyCoversProduct = existing.stream()
                    .anyMatch(po -> isActiveProduction(po)
                            && po.getProduct() != null
                            && product.getId().equals(po.getProduct().getId())
                            && po.getFinishedVariant() == null);
            if (legacyCoversProduct) {
                continue;
            }
            BigDecimal trayKg = PackSizes.trayWeightKg(variant);
            BigDecimal needOneKg =
                    entry.getValue().multiply(trayKg).setScale(4, RoundingMode.HALF_UP);
            // Trừ phần đã có lệnh đang chạy cùng quy cách (COMPLETED/CANCELLED không tính — còn thiếu thì LSX mới).
            // plannedQty lệnh SX = khay quy đổi 1 kg.
            BigDecimal alreadyPlanned = existing.stream()
                    .filter(po -> isActiveProduction(po)
                            && po.getProduct() != null
                            && product.getId().equals(po.getProduct().getId())
                            && po.getFinishedVariant() != null
                            && variant.getId().equals(po.getFinishedVariant().getId()))
                    .map(po -> po.getPlannedQty() == null ? needOneKg : po.getPlannedQty())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal plannedOneKg = needOneKg.subtract(alreadyPlanned);
            if (plannedOneKg.signum() <= 0) {
                continue;
            }
            try {
                BomExplosionService.ExplosionResult explosion =
                        bomExplosionService.explode(product.getId(), plannedOneKg);
                ProductionOrder po = new ProductionOrder();
                po.setCode(businessCodeService.nextProductionOrderCode());
                po.setProduct(product);
                po.setFinishedVariant(variant);
                po.setPlannedQty(plannedOneKg);
                po.setPlannedDueDate(PreorderDueDates.suggest(
                        PreorderDueDates.promisedDate(order), LocalDate.now(clock.withZone(VN))));
                po.setNote("Tự tạo từ đơn đặt trước " + order.getCode()
                        + (alreadyPlanned.signum() > 0 ? " (phần còn thiếu)" : ""));
                po.setStatus(ProductionOrderStatus.DRAFT);
                po.setCreatedBy(actor);
                po.setSalesOrder(order);
                po.replaceMaterialLines(explosion.lines());
                BigDecimal physical =
                        plannedOneKg.divide(trayKg, 0, RoundingMode.HALF_UP);
                if (physical.signum() > 0) {
                    ProductionOrderPlannedPack pack = new ProductionOrderPlannedPack();
                    pack.setVariant(variant);
                    pack.setQty(physical);
                    po.replacePlannedPacks(List.of(pack));
                }
                // Dự tính = NVL theo kg + VT đóng gói theo khay vật lý (khớp Giá vốn tạm / Summary).
                BigDecimal estimated = explosion.estimatedMaterialCost() == null
                        ? BigDecimal.ZERO
                        : explosion.estimatedMaterialCost();
                if (physical.signum() > 0) {
                    BomExplosionService.ExplosionResult packExplosion =
                            bomExplosionService.explodePackaging(product.getId(), physical);
                    if (packExplosion != null && packExplosion.estimatedMaterialCost() != null) {
                        estimated = estimated.add(packExplosion.estimatedMaterialCost());
                    }
                }
                po.setEstimatedMaterialCost(estimated);
                productionOrderRepository.save(po);
                existing.add(po);
                created++;
            } catch (RuntimeException ex) {
                log.warn(
                        "Không tạo được lệnh SX cho quy cách {} từ đơn {}: {}",
                        variant.getSku(),
                        order.getCode(),
                        ex.getMessage());
            }
        }
        return created;
    }

    private static boolean isActiveProduction(ProductionOrder po) {
        ProductionOrderStatus status = po.getStatus();
        return status != null
                && status != ProductionOrderStatus.CANCELLED
                && status != ProductionOrderStatus.COMPLETED;
    }

    /**
     * Job: nhắc khách sắp hết hạn trả cọc (còn ≤ 6 giờ). Mỗi đơn chỉ nhắc 1 lần
     * ({@code deposit_reminded}).
     */
    @Transactional
    public int remindDepositsDueSoon() {
        Instant now = Instant.now(clock);
        Instant warnBefore = now.plus(6, ChronoUnit.HOURS);
        List<SalesOrder> dueSoon = salesOrderRepository.findPreorderDepositsNeedingRemind(now, warnBefore);
        int count = 0;
        for (SalesOrder order : dueSoon) {
            try {
                if (orderEventRepository.existsByOrder_IdAndEventType(order.getId(), "deposit_reminded")) {
                    continue;
                }
                String code = order.getCode() == null ? "" : order.getCode();
                if (customerOrderNotifier != null) {
                    customerOrderNotifier.notify(
                            order,
                            "deposit-reminder",
                            "Nhắc nộp cọc đặt trước",
                            "Đơn #"
                                    + code
                                    + " sắp hết hạn trả cọc. Vui lòng thanh toán để giữ đơn.");
                }
                OrderEvent event = new OrderEvent();
                event.setOrder(order);
                event.setEventType("deposit_reminded");
                event.setDescription("Đã nhắc khách nộp cọc (còn ≤ 6 giờ)");
                orderEventRepository.save(event);
                count++;
            } catch (RuntimeException ex) {
                log.warn("remind deposit order {}: {}", order.getCode(), ex.getMessage());
            }
        }
        return count;
    }

    /** Job: hủy đơn đặt trước quá hạn cọc. */
    @Transactional
    public int expireOverdueDeposits() {
        Instant now = Instant.now(clock);
        List<SalesOrder> overdue = salesOrderRepository.findOverduePreorderDeposits(now);
        int count = 0;
        for (SalesOrder order : overdue) {
            try {
                Long orderId = order.getId();
                orderAllocationService.releaseForOrder(order, null, "Hết hạn trả cọc");
                // releaseForOrder đã save + bump @Version — load lại trước CANCELLED.
                SalesOrder fresh = salesOrderRepository
                        .findWithDetailsById(orderId)
                        .orElse(order);
                fresh.setState(OrderState.CANCELLED);
                fresh.setPaymentStatus(PaymentStatus.UNPAID);
                fresh.setHoldExpiresAt(null);
                fresh.setDepositDueAt(null);
                salesOrderRepository.save(fresh);

                OrderEvent event = new OrderEvent();
                event.setOrder(fresh);
                event.setEventType("deposit_expired");
                event.setDescription("Hủy đơn đặt trước — quá hạn trả cọc");
                orderEventRepository.save(event);
                emitOrder(fresh);
                if (customerOrderNotifier != null) {
                    String code = fresh.getCode() == null ? "" : fresh.getCode();
                    customerOrderNotifier.notify(
                            fresh,
                            "order-cancelled",
                            "Đơn hết hạn cọc",
                            "Đơn #" + code + " đã hủy vì quá hạn trả cọc đặt trước.");
                }
                count++;
            } catch (RuntimeException ex) {
                log.warn("expire deposit order {}: {}", order.getCode(), ex.getMessage());
            }
        }
        return count;
    }

    private static final DateTimeFormatter VN_DATE_TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");
    static final String SETTLEMENT_REMINDED = "settlement_reminded";

    private int settlementDays() {
        return appConfigService == null ? 0 : appConfigService.settlementPaymentDays();
    }

    private static String formatVn(Instant instant) {
        return VN_DATE_TIME.format(instant.atZone(VN));
    }

    /** Hạn tất toán = lúc sang chờ tất toán (event, không có thì {@code updatedAt}) + N ngày cấu hình. */
    Instant settlementDeadline(SalesOrder order, int days) {
        Instant readyAt = orderEventRepository.findLatestCreatedAt(order.getId(), "awaiting_settlement");
        if (readyAt == null) {
            readyAt = order.getUpdatedAt() != null ? order.getUpdatedAt() : order.getPlacedAt();
        }
        return readyAt == null ? null : readyAt.plus(days, ChronoUnit.DAYS);
    }

    /**
     * Job: đơn đặt trước đã cọc, chờ tất toán — nhắc khách khi còn ≤ 24 giờ (1 lần), quá hạn thì tự hủy,
     * cửa hàng giữ cọc, hàng trả kho. Mỗi đơn chạy giao dịch riêng để một đơn lỗi không chặn đơn khác.
     *
     * @return số đơn đã hủy
     */
    public int expireOverdueSettlements() {
        int days = settlementDays();
        if (days <= 0) {
            return 0;
        }
        Instant now = Instant.now(clock);
        int cancelled = 0;
        for (SalesOrder candidate : salesOrderRepository.findAwaitingSettlementDepositedPreorders()) {
            Long orderId = candidate.getId();
            try {
                Boolean done = requiresNewTx.execute(status -> processSettlementDeadline(orderId, days, now));
                if (Boolean.TRUE.equals(done)) {
                    cancelled++;
                }
            } catch (RuntimeException ex) {
                log.warn("settlement deadline order {}: {}", candidate.getCode(), ex.getMessage());
            }
        }
        return cancelled;
    }

    private boolean processSettlementDeadline(Long orderId, int days, Instant now) {
        salesOrderRepository.findByIdForUpdate(orderId);
        SalesOrder order = salesOrderRepository.findWithDetailsById(orderId).orElse(null);
        if (order == null
                || order.getState() != OrderState.AWAITING_SETTLEMENT
                || order.getPaymentStatus() != PaymentStatus.DEPOSITED) {
            return false;
        }
        Instant deadline = settlementDeadline(order, days);
        if (deadline == null) {
            return false;
        }
        if (now.isBefore(deadline)) {
            if (!now.isBefore(deadline.minus(24, ChronoUnit.HOURS))
                    && !orderEventRepository.existsByOrder_IdAndEventType(orderId, SETTLEMENT_REMINDED)) {
                remindSettlement(order, deadline);
            }
            return false;
        }
        cancelOverdueSettlement(order, days);
        return true;
    }

    private void remindSettlement(SalesOrder order, Instant deadline) {
        String code = order.getCode() == null ? "" : order.getCode();
        if (customerOrderNotifier != null) {
            customerOrderNotifier.notify(
                    order,
                    "settlement-reminder",
                    "Nhắc tất toán đơn đặt trước",
                    "Đơn #" + code + " cần thanh toán phần còn lại " + remainingText(order) + "đ trước "
                            + formatVn(deadline) + ". Quá hạn đơn sẽ tự hủy và không hoàn cọc.");
        }
        OrderEvent event = new OrderEvent();
        event.setOrder(order);
        event.setEventType(SETTLEMENT_REMINDED);
        event.setDescription("Đã nhắc khách tất toán (hạn " + formatVn(deadline) + ")");
        orderEventRepository.save(event);
    }

    private void cancelOverdueSettlement(SalesOrder order, int days) {
        Long orderId = order.getId();
        String reason = "Quá hạn tất toán " + days + " ngày kể từ khi hàng sẵn sàng";
        orderAllocationService.releaseForOrder(order, null, "Quá hạn tất toán — giải phóng hold (giữ cọc)");
        // releaseForOrder đã save + bump @Version — load lại trước CANCELLED.
        SalesOrder fresh = salesOrderRepository.findWithDetailsById(orderId).orElse(order);
        fresh.setState(OrderState.CANCELLED);
        // Giữ DEPOSITED: cửa hàng giữ tiền cọc, không đánh needsRefund.
        fresh.setHoldExpiresAt(null);
        salesOrderRepository.save(fresh);
        if (payosLinkCanceller != null) {
            payosLinkCanceller.cancelPendingLinks(fresh, "Quá hạn tất toán");
        }

        OrderEvent event = new OrderEvent();
        event.setOrder(fresh);
        event.setEventType("cancelled");
        event.setDescription("Tự hủy — " + reason + ", cửa hàng giữ tiền cọc, hàng trả kho");
        orderEventRepository.save(event);
        if (linkedProductionCanceller != null) {
            linkedProductionCanceller.onSalesOrderCancelled(fresh, reason, null);
        }
        emitOrder(fresh);

        String code = fresh.getCode() == null ? "" : fresh.getCode();
        if (customerOrderNotifier != null) {
            customerOrderNotifier.notify(
                    fresh,
                    "order-cancelled",
                    "Đơn đã hủy do quá hạn tất toán",
                    "Đơn #" + code + " đã tự hủy vì quá hạn tất toán. Tiền cọc không được hoàn theo chính sách.");
        }
        if (staffNotifier != null) {
            staffNotifier.notifyRoles(
                    List.of(DefaultRoles.SALES, DefaultRoles.OWNER),
                    "order-settlement-expired",
                    "Đơn quá hạn tất toán đã tự hủy",
                    "Đơn " + code + " đã tự hủy (" + reason + "). Cửa hàng giữ cọc, hàng đã trả kho.",
                    "/orders/" + orderId);
        }
        log.info("Auto-cancelled preorder {} — settlement overdue ({} days)", code, days);
    }
}
