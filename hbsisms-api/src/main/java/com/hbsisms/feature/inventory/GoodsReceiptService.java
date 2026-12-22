package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.catalog.PackSizes;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.catalog.SellPriceReviewService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.inventory.dto.FinishedPutAwayResponse;
import com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.FinishedReceiptLineRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptLotRequest;
import com.hbsisms.feature.inventory.dto.ReceiptDeliveryResponse;
import com.hbsisms.feature.inventory.dto.NextLotCodesResponse;
import com.hbsisms.feature.inventory.dto.ReceiptDetailResponse;
import com.hbsisms.feature.inventory.dto.ReceiptVarianceNoteRequest;
import com.hbsisms.feature.inventory.dto.ReceiptExcessRequest;
import com.hbsisms.feature.inventory.dto.ReceiptItemResponse;
import com.hbsisms.feature.inventory.dto.ReceiptLineResponse;
import com.hbsisms.feature.inventory.dto.ReceiptTotalResponse;
import com.hbsisms.feature.production.MaterialIssue;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.realtime.RealtimeEventService;
import com.hbsisms.feature.sales.PreorderFulfillmentService;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.supplier.GoodsGroup;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierService;
import com.hbsisms.feature.system.AuditLog;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.persistence.criteria.Predicate;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Phiếu nhập kho.
 * <ul>
 *   <li>Thành phẩm tay: nhập ngay (cộng tồn theo lô + vị trí), phân bổ cho đơn đang thiếu hàng.</li>
 *   <li>Thành phẩm từ lệnh SX (dòng 52): phiếu Pending → thủ kho xác nhận lô/NSX/HSD/vị trí/SL → cộng tồn,
 *       lưu giá vốn/khay, đóng lệnh {@code COMPLETED}. Task 59: không tự đổi listPrice — Chủ Áp dụng
 *       gợi ý giá bán trên màn sản phẩm.</li>
 *   <li>Nguyên vật liệu (Inter 1 dòng 46–47): tạo phiếu ở trạng thái Chờ nhập — chưa cộng tồn; hàng về thì
 *       thủ kho xác nhận SL thực nhận, lô, NSX/HSD, đơn giá → cộng tồn theo lô NVL, phiếu Hoàn thành.
 *       Phiếu chờ có thể hủy.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class GoodsReceiptService {

    private static final Logger log = LoggerFactory.getLogger(GoodsReceiptService.class);

    public static final String REF_TYPE = "goods_receipt";

    /** Nhật ký: Chủ nhận thêm phần giao dư. */
    static final String AUDIT_EXCESS = "receive_excess";
    static final String AUDIT_REJECT_EXCESS = "reject_excess";
    /** Nhật ký ở phiếu giao thiếu khi Chủ lập phiếu bù; phiếu bù ghi ngược lại trong nhật ký "create" của nó. */
    /** Số mã lô trả về để xem trước, đủ cho một nguyên liệu tách nhiều lô. */
    private static final int LOT_CODE_PREVIEW = 50;
    static final String AUDIT_COMPENSATE = "compensate";
    static final String AUDIT_COMPENSATION_COMPLETED = "compensation_completed";
    static final String AUDIT_ACCEPT_SHORT = "accept_short";
    static final String AUDIT_REQUEST_COMPLETE = "request_complete";
    static final String AUDIT_APPROVE_COMPLETE = "approve_complete";
    static final String AUDIT_REJECT_COMPLETE = "reject_complete";

    /** Theo mã phiếu: mã sinh tăng dần theo id nên sắp theo id = sắp theo mã (không lệch khi số mã vượt 4 chữ số). */
    private static final Sort LIST_SORT_NEWEST = Sort.by(Sort.Direction.DESC, "id");
    private static final Sort LIST_SORT_OLDEST = Sort.by(Sort.Direction.ASC, "id");
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /** Matches create-time summary of legacy raw receipts: {@code Name: qty unit} joined by {@code ; }. */
    private static final Pattern RAW_ITEM_SEGMENT =
            Pattern.compile("^(.+):\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(.*)$");

    private final GoodsReceiptRepository goodsReceiptRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final StockLedgerRepository stockLedgerRepository;
    private final ProductVariantRepository productVariantRepository;
    private final LocationRepository locationRepository;
    private final LotRepository lotRepository;
    private final RawMaterialRepository rawMaterialRepository;
    private final RawMaterialStockService rawMaterialStockService;
    private final StockService stockService;
    private final ProductionOrderRepository productionOrderRepository;
    private final UserRepository userRepository;
    private final PreorderFulfillmentService preorderFulfillmentService;
    private final AppConfigService appConfigService;
    private final AuditLogService auditLogService;
    private final SupplierService supplierService;
    private final Clock clock;
    private RealtimeEventService realtimeEvents;
    private OwnerNotifier ownerNotifier;
    private SellPriceReviewService sellPriceReviewService;
    private RawReceiptNotifier rawReceiptNotifier;
    private RawReceiptProperties rawReceiptProperties = new RawReceiptProperties(false, false);

    @Autowired
    void setRawReceiptProperties(RawReceiptProperties rawReceiptProperties) {
        this.rawReceiptProperties = rawReceiptProperties;
    }

    @Autowired
    void setRawReceiptNotifier(RawReceiptNotifier rawReceiptNotifier) {
        this.rawReceiptNotifier = rawReceiptNotifier;
    }

    @Autowired
    void setRealtimeEventService(RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    @Autowired(required = false)
    void setOwnerNotifier(OwnerNotifier ownerNotifier) {
        this.ownerNotifier = ownerNotifier;
    }

    @Autowired(required = false)
    void setSellPriceReviewService(SellPriceReviewService sellPriceReviewService) {
        this.sellPriceReviewService = sellPriceReviewService;
    }

    public GoodsReceiptService(
            GoodsReceiptRepository goodsReceiptRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            StockLedgerRepository stockLedgerRepository,
            ProductVariantRepository productVariantRepository,
            LocationRepository locationRepository,
            LotRepository lotRepository,
            RawMaterialRepository rawMaterialRepository,
            RawMaterialStockService rawMaterialStockService,
            StockService stockService,
            ProductionOrderRepository productionOrderRepository,
            UserRepository userRepository,
            PreorderFulfillmentService preorderFulfillmentService,
            AppConfigService appConfigService,
            AuditLogService auditLogService,
            SupplierService supplierService,
            Clock clock) {
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.stockLedgerRepository = stockLedgerRepository;
        this.productVariantRepository = productVariantRepository;
        this.locationRepository = locationRepository;
        this.lotRepository = lotRepository;
        this.rawMaterialRepository = rawMaterialRepository;
        this.rawMaterialStockService = rawMaterialStockService;
        this.stockService = stockService;
        this.productionOrderRepository = productionOrderRepository;
        this.userRepository = userRepository;
        this.preorderFulfillmentService = preorderFulfillmentService;
        this.appConfigService = appConfigService;
        this.auditLogService = auditLogService;
        this.supplierService = supplierService;
        this.clock = clock;
    }

    /** Đọc loại phiếu (không khóa) — controller chọn DTO complete RAW vs FINISHED. */
    public ReceiptType requireType(Long id) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        return receipt.getReceiptType();
    }

    public PageResponse<GoodsReceiptResponse> list(String q, String receiptType, int page, int pageSize) {
        return list(q, receiptType, null, null, page, pageSize);
    }

    public PageResponse<GoodsReceiptResponse> list(
            String q, String receiptType, String status, int page, int pageSize) {
        return list(q, receiptType, status, null, page, pageSize);
    }

    public PageResponse<GoodsReceiptResponse> list(
            String q, String receiptType, String status, String sort, int page, int pageSize) {
        return list(q, receiptType, status, sort, null, page, pageSize);
    }

    /**
     * @param sort "asc" = mã phiếu tăng dần (cũ nhất trước); còn lại (mặc định) = mã giảm dần (mới nhất trước)
     * @param supplierId chỉ phiếu của nhà cung cấp này (bỏ trống = tất cả)
     */
    public PageResponse<GoodsReceiptResponse> list(
            String q, String receiptType, String status, String sort, Long supplierId, int page, int pageSize) {
        return list(q, receiptType, status, sort, supplierId, null, page, pageSize);
    }

    /**
     * @param delivery tình trạng giao hàng ({@link DeliveryStatus#code()}), hoặc {@code short} = đã nhập nhưng
     *     giao thiếu
     */
    public PageResponse<GoodsReceiptResponse> list(
            String q,
            String receiptType,
            String status,
            String sort,
            Long supplierId,
            String delivery,
            int page,
            int pageSize) {
        return list(q, receiptType, status, sort, supplierId, delivery, null, null, page, pageSize);
    }

    /**
     * @param from / to lọc theo ngày của phiếu (cả hai đầu tính cả ngày đó): phiếu đã nhập kho theo ngày hàng
     *     về, phiếu đã hủy theo ngày hủy, phiếu đang chờ theo ngày lập phiếu
     */
    public PageResponse<GoodsReceiptResponse> list(
            String q,
            String receiptType,
            String status,
            String sort,
            Long supplierId,
            String delivery,
            LocalDate from,
            LocalDate to,
            int page,
            int pageSize) {
        LocalDate today = LocalDate.now(clock.withZone(VN));
        Sort listSort = "asc".equalsIgnoreCase(sort == null ? "" : sort.trim()) ? LIST_SORT_OLDEST : LIST_SORT_NEWEST;
        Specification<GoodsReceipt> spec = listSpec(q, receiptType, status, supplierId, delivery, from, to, today);
        Page<GoodsReceipt> receipts = goodsReceiptRepository.findAll(spec, PageRequests.of(page, pageSize, listSort));
        Map<Long, List<GoodsReceiptLine>> linesByReceipt = rawLinesOf(receipts.getContent());
        return PageResponse.from(receipts.map(receipt ->
                toResponse(receipt, linesByReceipt.getOrDefault(receipt.getId(), List.of()), today)));
    }

    /**
     * Cộng tiền (thực nhận × đơn giá) các phiếu nguyên liệu đã nhập kho khớp cùng bộ lọc với {@link #list} —
     * phiếu đang chờ / đã hủy không có tiền nên không cộng.
     */
    public ReceiptTotalResponse total(
            String q,
            String receiptType,
            String status,
            Long supplierId,
            String delivery,
            LocalDate from,
            LocalDate to) {
        LocalDate today = LocalDate.now(clock.withZone(VN));
        Specification<GoodsReceipt> spec = listSpec(q, receiptType, status, supplierId, delivery, from, to, today)
                .and((root, query, cb) -> cb.and(
                        cb.equal(root.get("receiptType"), ReceiptType.RAW),
                        cb.or(cb.equal(root.get("status"), ReceiptStatus.COMPLETED), cb.isNull(root.get("status")))));
        List<GoodsReceipt> receipts = goodsReceiptRepository.findAll(spec);
        BigDecimal amount = BigDecimal.ZERO;
        long count = 0;
        for (List<GoodsReceiptLine> lines : rawLinesOf(receipts).values()) {
            boolean counted = false;
            for (GoodsReceiptLine line : lines) {
                if (line.getRawMaterial() != null && line.getQtyReceived() != null && line.getUnitPrice() != null) {
                    amount = amount.add(line.getAmount());
                    counted = true;
                }
            }
            count += counted ? 1 : 0;
        }
        return new ReceiptTotalResponse(amount.setScale(0, RoundingMode.HALF_UP), count);
    }

    private Specification<GoodsReceipt> listSpec(
            String q,
            String receiptType,
            String status,
            Long supplierId,
            String delivery,
            LocalDate from,
            LocalDate to,
            LocalDate today) {
        String deliveryCode = Strings.trimToNull(delivery);
        boolean shortOnly = "short".equalsIgnoreCase(deliveryCode);
        boolean excessOnly = "excess_pending".equalsIgnoreCase(deliveryCode);
        boolean shortPendingOnly = "short_pending".equalsIgnoreCase(deliveryCode);
        DeliveryStatus deliveryFilter = shortOnly || excessOnly || shortPendingOnly ? null : DeliveryStatus.fromCode(deliveryCode);
        if (from != null && to != null && to.isBefore(from)) {
            throw ApiException.badRequest("Ngày kết thúc phải từ ngày bắt đầu trở đi");
        }
        ReceiptType typeFilter = parseReceiptType(receiptType);
        ReceiptStatus statusFilter = parseStatus(status);
        // Phiếu cũ chưa chốt mức lệch: gom nguyên liệu theo mức ban đầu, mỗi mức một ngưỡng "giao thiếu".
        Map<BigDecimal, List<Long>> materialIdsByTolerance = shortOnly
                ? rawMaterialRepository.findAll().stream()
                        .collect(Collectors.groupingBy(
                                QtyTolerance.DEFAULT::percentFor,
                                Collectors.mapping(RawMaterial::getId, Collectors.toList())))
                : Map.of();
        LocalDate lastAllowedDue = deliveryFilter == DeliveryStatus.WAITING || deliveryFilter == DeliveryStatus.OVERDUE
                ? today.minusDays(appConfigService.rawReceiptMaxLateDays())
                : null;
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (typeFilter != null) {
                predicates.add(cb.equal(root.get("receiptType"), typeFilter));
            }
            if (supplierId != null) {
                predicates.add(cb.equal(root.get("supplier").get("id"), supplierId));
            }
            if (deliveryFilter == DeliveryStatus.WAITING || deliveryFilter == DeliveryStatus.OVERDUE) {
                predicates.add(cb.equal(root.get("receiptType"), ReceiptType.RAW));
                predicates.add(cb.equal(root.get("status"), ReceiptStatus.PENDING));
                predicates.add(deliveryFilter == DeliveryStatus.OVERDUE
                        ? cb.lessThan(root.get("expectedDate"), lastAllowedDue)
                        : cb.greaterThanOrEqualTo(root.get("expectedDate"), lastAllowedDue));
            } else if (deliveryFilter != null) {
                predicates.add(cb.equal(root.get("deliveryStatus"), deliveryFilter));
            } else if (shortOnly) {
                var sub = query.subquery(Long.class);
                var line = sub.from(GoodsReceiptLine.class);
                // Mức 2% → nhận dưới 98% số đặt mới là giao thiếu.
                var fixedTolerance = line.<BigDecimal>get("qtyTolerancePercent");
                List<Predicate> tooFew = new ArrayList<>();
                tooFew.add(cb.and(
                        cb.isNotNull(fixedTolerance),
                        cb.lessThan(
                                cb.prod(line.<BigDecimal>get("qtyReceived"), HUNDRED),
                                cb.prod(line.<BigDecimal>get("qtyExpected"), cb.diff(HUNDRED, fixedTolerance)))));
                materialIdsByTolerance.entrySet().stream()
                        .map(e -> cb.and(
                                cb.isNull(fixedTolerance),
                                line.get("rawMaterial").get("id").in(e.getValue()),
                                cb.lessThan(
                                        line.<BigDecimal>get("qtyReceived"),
                                        cb.prod(
                                                line.<BigDecimal>get("qtyExpected"),
                                                BigDecimal.ONE.subtract(e.getKey().movePointLeft(2))))))
                        .forEach(tooFew::add);
                sub.select(line.get("id")).where(
                        cb.equal(line.get("receipt"), root),
                        cb.isNotNull(line.get("qtyReceived")),
                        cb.or(tooFew.toArray(Predicate[]::new)));
                predicates.add(cb.equal(root.get("receiptType"), ReceiptType.RAW));
                // Phiếu hủy vì hàng không đạt hạn dùng cũng là giao thiếu.
                predicates.add(cb.or(
                        cb.isTrue(root.get("shelfLifeRejected")),
                        cb.and(cb.equal(root.get("status"), ReceiptStatus.COMPLETED), cb.exists(sub))));
            }
            if (shortPendingOnly) {
                predicates.add(cb.isTrue(root.get("shortPending")));
            }
            if (excessOnly) {
                // Còn phần giao dư chờ Chủ quyết.
                var sub = query.subquery(Long.class);
                var line = sub.from(GoodsReceiptLine.class);
                sub.select(line.get("id")).where(
                        cb.equal(line.get("receipt"), root),
                        cb.greaterThan(line.<BigDecimal>get("qtyExcessPending"), BigDecimal.ZERO));
                predicates.add(cb.exists(sub));
            }
            if (statusFilter == ReceiptStatus.COMPLETED) {
                // Phiếu tạo trước khi có trạng thái (status trống) = đã hoàn thành.
                predicates.add(cb.or(cb.equal(root.get("status"), statusFilter), cb.isNull(root.get("status"))));
            } else if (statusFilter != null) {
                predicates.add(cb.equal(root.get("status"), statusFilter));
            }
            String needle = Strings.trimToNull(q);
            if (needle != null) {
                String pattern = "%" + needle.toLowerCase(Locale.ROOT) + "%";
                var supplier = root.join("supplier", jakarta.persistence.criteria.JoinType.LEFT);
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("code")), pattern),
                        cb.like(cb.lower(root.get("source")), pattern),
                        cb.like(cb.lower(supplier.get("name")), pattern),
                        cb.like(cb.lower(supplier.get("code")), pattern),
                        cb.like(cb.lower(root.get("forProductionOrderCode")), pattern)));
            }
            if (from != null || to != null) {
                predicates.add(dateRange(root, cb, from, to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    /**
     * Ngày của phiếu khớp cột "Ngày" trên giao diện: đã nhập kho → ngày hàng về (phiếu cũ chưa có thì ngày
     * hoàn tất); đã hủy → ngày hủy; đang chờ (hoặc phiếu cũ thiếu ngày hoàn tất) → ngày lập phiếu.
     */
    private static Predicate dateRange(
            jakarta.persistence.criteria.Root<GoodsReceipt> root,
            jakarta.persistence.criteria.CriteriaBuilder cb,
            LocalDate from,
            LocalDate to) {
        jakarta.persistence.criteria.Path<ReceiptStatus> status = root.get("status");
        jakarta.persistence.criteria.Path<LocalDate> deliveredOn = root.get("deliveredOn");
        jakarta.persistence.criteria.Path<Instant> completedAt = root.get("completedAt");
        Predicate completed = cb.or(cb.equal(status, ReceiptStatus.COMPLETED), cb.isNull(status));
        Predicate closed = cb.or(completed, cb.equal(status, ReceiptStatus.CANCELLED));
        Predicate byDeliveredOn = cb.and(completed, cb.isNotNull(deliveredOn), betweenDays(cb, deliveredOn, from, to));
        Predicate byCompletedAt = cb.and(
                closed, cb.isNull(deliveredOn), cb.isNotNull(completedAt), betweenTimes(cb, completedAt, from, to));
        Predicate byReceivedAt = cb.and(
                cb.or(cb.equal(status, ReceiptStatus.PENDING), cb.and(closed, cb.isNull(deliveredOn), cb.isNull(completedAt))),
                betweenTimes(cb, root.<Instant>get("receivedAt"), from, to));
        return cb.or(byDeliveredOn, byCompletedAt, byReceivedAt);
    }

    private static Predicate betweenDays(
            jakarta.persistence.criteria.CriteriaBuilder cb,
            jakarta.persistence.criteria.Path<LocalDate> day,
            LocalDate from,
            LocalDate to) {
        List<Predicate> bounds = new ArrayList<>();
        if (from != null) {
            bounds.add(cb.greaterThanOrEqualTo(day, from));
        }
        if (to != null) {
            bounds.add(cb.lessThanOrEqualTo(day, to));
        }
        return cb.and(bounds.toArray(Predicate[]::new));
    }

    /** Mốc thời gian theo giờ Việt Nam: từ 0h ngày {@code from} tới trước 0h ngày sau {@code to}. */
    private static Predicate betweenTimes(
            jakarta.persistence.criteria.CriteriaBuilder cb,
            jakarta.persistence.criteria.Expression<Instant> at,
            LocalDate from,
            LocalDate to) {
        List<Predicate> bounds = new ArrayList<>();
        if (from != null) {
            bounds.add(cb.greaterThanOrEqualTo(at, from.atStartOfDay(VN).toInstant()));
        }
        if (to != null) {
            bounds.add(cb.lessThan(at, to.plusDays(1).atStartOfDay(VN).toInstant()));
        }
        return cb.and(bounds.toArray(Predicate[]::new));
    }

    /** Chi tiết phiếu (kèm các dòng NVL). */
    public GoodsReceiptResponse get(Long id) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        return toResponse(receipt, goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id));
    }

    /** Mã lô sẽ được cấp nếu xác nhận nhập kho lúc này, theo từng nguyên liệu của phiếu. */
    public List<NextLotCodesResponse> nextLotCodes(Long id) {
        if (requireType(id) != ReceiptType.RAW) {
            throw ApiException.badRequest("Chỉ phiếu nguyên liệu mới xem trước được mã lô");
        }
        return goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id).stream()
                .map(line -> line.getRawMaterial().getId())
                .distinct()
                .map(materialId -> new NextLotCodesResponse(
                        materialId, rawMaterialStockService.nextLotCodes(materialId, LOT_CODE_PREVIEW)))
                .toList();
    }

    /** Trang chi tiết: phiếu + các lô đã nhập + lịch sử lập / nhập / nhận thêm / hủy. */
    public ReceiptDetailResponse detail(Long id) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        GoodsReceiptResponse view = toResponse(receipt, goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id));
        List<ReceiptDetailResponse.Lot> lots = receipt.getReceiptType() != ReceiptType.RAW
                ? List.of()
                : rawMaterialStockService.lotsOfReceipt(id).stream()
                        .map(lot -> new ReceiptDetailResponse.Lot(
                                lot.getId(),
                                lot.getRawMaterial().getId(),
                                lot.getLotCode(),
                                lot.getMfgDate(),
                                lot.getExpDate(),
                                lot.getQtyReceived()))
                        .toList();
        List<AuditLog> logs = new ArrayList<>(auditLogService.historyOf(REF_TYPE, id));
        Collections.reverse(logs);
        Long originalId = detailId(firstLog(logs, "create"), "compensatesReceiptId");
        List<Long> compensationIds = compensationIdsOf(logs);
        return new ReceiptDetailResponse(
                view,
                lots,
                historyOf(receipt, logs),
                originalId == null ? null : linksOf(List.of(originalId)).stream().findFirst().orElse(null),
                compensationIds.isEmpty() ? List.of() : linksOf(compensationIds));
    }

    private static List<Long> compensationIdsOf(List<AuditLog> logs) {
        return logs.stream()
                .filter(entry -> AUDIT_COMPENSATE.equals(entry.getAction()))
                .map(entry -> detailId(entry, "receiptId"))
                .filter(Objects::nonNull)
                .toList();
    }

    /** Phiếu giao thiếu mà phiếu này lập bù; trống nếu là phiếu thường. */
    private Optional<GoodsReceipt> originalOf(GoodsReceipt receipt) {
        Long originalId = receipt.getReceiptType() != ReceiptType.RAW
                ? null
                : detailId(firstLog(auditLogService.historyOf(REF_TYPE, receipt.getId()), "create"), "compensatesReceiptId");
        return originalId == null ? Optional.empty() : goodsReceiptRepository.findById(originalId);
    }

    /** Phiếu đã có phiếu bù chưa hủy. */
    private boolean hasActiveCompensation(Long id) {
        List<Long> ids = compensationIdsOf(auditLogService.historyOf(REF_TYPE, id));
        return !ids.isEmpty()
                && goodsReceiptRepository.findAllById(ids).stream().anyMatch(r -> r.getStatus() != ReceiptStatus.CANCELLED);
    }

    private List<ReceiptDetailResponse.Link> linksOf(List<Long> ids) {
        return goodsReceiptRepository.findAllById(ids).stream()
                .sorted(Comparator.comparing(GoodsReceipt::getId))
                .map(r -> new ReceiptDetailResponse.Link(r.getId(), r.getCode(), r.getStatus()))
                .toList();
    }

    /**
     * Lịch sử phiếu, cũ nhất trước. Giờ và người lấy từ phiếu; ghi chú của từng bước lấy từ nhật ký, phần ghi chú còn
     * lại của phiếu là của người lập phiếu.
     */
    private List<ReceiptDetailResponse.Event> historyOf(GoodsReceipt receipt, List<AuditLog> logs) {
        AuditLog created = firstLog(logs, "create");
        AuditLog completed = firstLog(logs, "complete");
        AuditLog cancelled = firstLog(logs, "cancel");
        String completeNote = detailText(completed, "note");
        String cancelReason = detailText(cancelled, "reason");
        String excessItems = detailText(completed, "excessItems");
        String createNote = withoutTail(
                withoutTail(receipt.getNote(), cancelReason == null ? null : "Hủy: " + cancelReason), completeNote);

        List<ReceiptDetailResponse.Event> events = new ArrayList<>();
        // Phiếu cũ bị ghi đè giờ lập bằng giờ nhập kho: lấy giờ trong nhật ký, không có thì bỏ trống.
        Instant createdAt = created != null
                ? created.getCreatedAt()
                : receipt.getReceivedAt() != null && receipt.getReceivedAt().equals(receipt.getCompletedAt())
                        ? null
                        : receipt.getReceivedAt();
        events.add(new ReceiptDetailResponse.Event(
                "created",
                fullName(created != null && created.getUser() != null ? created.getUser() : receipt.getReceivedBy()),
                createdAt,
                null,
                createNote));
        // Nhân viên kho gửi duyệt rồi Chủ duyệt / từ chối: nằm giữa lúc lập phiếu và lúc nhập kho.
        boolean viaApproval = false;
        for (AuditLog entry : logs) {
            String type = AUDIT_REQUEST_COMPLETE.equals(entry.getAction())
                    ? "completion_requested"
                    : AUDIT_APPROVE_COMPLETE.equals(entry.getAction())
                            ? "completion_approved"
                            : AUDIT_REJECT_COMPLETE.equals(entry.getAction()) ? "completion_rejected" : null;
            if (type == null) {
                continue;
            }
            viaApproval = true;
            events.add(new ReceiptDetailResponse.Event(
                    type,
                    fullName(entry.getUser()),
                    entry.getCreatedAt(),
                    detailText(entry, "items"),
                    detailText(entry, "note")));
        }
        if (receipt.getStatus() == ReceiptStatus.COMPLETED) {
            events.add(new ReceiptDetailResponse.Event(
                    "completed",
                    fullName(receipt.getCompletedBy()),
                    receipt.getCompletedAt(),
                    excessItems == null ? null : "Giao dư " + excessItems,
                    // Nhập qua duyệt thì ghi chú của kho đã hiện ở dòng "Gửi Chủ duyệt".
                    viaApproval ? null : completeNote));
        }
        for (AuditLog entry : logs) {
            if (AUDIT_EXCESS.equals(entry.getAction()) || AUDIT_REJECT_EXCESS.equals(entry.getAction())) {
                events.add(new ReceiptDetailResponse.Event(
                        AUDIT_EXCESS.equals(entry.getAction()) ? "excess" : "excess_rejected",
                        fullName(entry.getUser()),
                        entry.getCreatedAt(),
                        detailText(entry, "items"),
                        detailText(entry, "note")));
            } else if (AUDIT_COMPENSATE.equals(entry.getAction())) {
                events.add(new ReceiptDetailResponse.Event(
                        "compensated",
                        fullName(entry.getUser()),
                        entry.getCreatedAt(),
                        detailText(entry, "receiptCode"),
                        null));
            } else if (AUDIT_COMPENSATION_COMPLETED.equals(entry.getAction()) || AUDIT_ACCEPT_SHORT.equals(entry.getAction())) {
                events.add(new ReceiptDetailResponse.Event(
                        AUDIT_ACCEPT_SHORT.equals(entry.getAction()) ? "short_accepted" : "compensation_completed",
                        fullName(entry.getUser()),
                        entry.getCreatedAt(),
                        detailText(entry, "items"),
                        detailText(entry, "note")));
            }
        }
        if (receipt.getStatus() == ReceiptStatus.CANCELLED) {
            events.add(new ReceiptDetailResponse.Event(
                    "cancelled", fullName(receipt.getCompletedBy()), receipt.getCompletedAt(), null, cancelReason));
        }
        return events;
    }

    private static AuditLog firstLog(List<AuditLog> logs, String action) {
        return logs.stream().filter(entry -> action.equals(entry.getAction())).findFirst().orElse(null);
    }

    private static String detailText(AuditLog entry, String key) {
        Object value = entry == null || entry.getDetail() == null ? null : entry.getDetail().get(key);
        return value == null ? null : Strings.trimToNull(value.toString());
    }

    private static Long detailId(AuditLog entry, String key) {
        return entry != null && entry.getDetail() != null && entry.getDetail().get(key) instanceof Number id
                ? id.longValue()
                : null;
    }

    /** Bỏ phần {@code tail} ở cuối ghi chú phiếu (các bước sau nối vào bằng " - "). */
    private static String withoutTail(String note, String tail) {
        if (note == null || tail == null) {
            return note;
        }
        if (note.equals(tail)) {
            return null;
        }
        return note.endsWith(" - " + tail) ? note.substring(0, note.length() - tail.length() - 3) : note;
    }

    private static String fullName(AppUser user) {
        return user == null ? null : user.getFullName();
    }

    @Transactional
    public GoodsReceiptResponse create(GoodsReceiptRequest request, Long actorId) {
        if (request.receiptType() == ReceiptType.FINISHED) {
            // Thành phẩm chỉ nhập qua lệnh sản xuất — phiếu nhập kho cửa hàng chỉ nhận nguyên liệu.
            throw ApiException.badRequest(
                    "Không tạo phiếu nhập thành phẩm tại đây. Thành phẩm nhập qua lệnh sản xuất.");
        }
        if (request.receiptType() != ReceiptType.RAW) {
            throw ApiException.badRequest("Loại phiếu không hỗ trợ");
        }
        // Phiếu NVL: chọn nhà cung cấp từ danh mục (không gõ tay nguồn hàng nữa).
        Supplier supplier = supplierService.requireActive(request.supplierId());
        if (request.expectedDate() == null) {
            throw ApiException.badRequest("Vui lòng chọn ngày nhà cung cấp hẹn giao");
        }
        if (!rawReceiptProperties.allowPastDueDate()
                && request.expectedDate().isBefore(LocalDate.now(clock.withZone(VN)))) {
            throw ApiException.badRequest("Ngày hẹn giao không được trước hôm nay");
        }
        ProductionOrder forOrder = null;
        if (request.forProductionOrderId() != null) {
            forOrder = productionOrderRepository
                    .findById(request.forProductionOrderId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
            if (forOrder.getStatus() == ProductionOrderStatus.CANCELLED
                    || forOrder.getStatus() == ProductionOrderStatus.COMPLETED) {
                if (request.compensatesReceiptId() == null) {
                    throw ApiException.badRequest("Lệnh " + forOrder.getCode() + " đã kết thúc, không nhập thêm nguyên liệu cho lệnh này");
                }
                // Phiếu bù lấy lệnh từ phiếu gốc, người lập không bỏ được: lệnh đã xong thì chỉ là mua thêm vào kho.
                forOrder = null;
            }
        }
        String source = supplier.getName();

        AppUser actor = actorId == null
                ? null
                : userRepository
                        .findById(actorId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));

        GoodsReceipt original = request.compensatesReceiptId() == null
                ? null
                : requireShortReceipt(request.compensatesReceiptId(), actor);

        Instant now = Instant.now(clock);
        GoodsReceipt receipt = new GoodsReceipt();
        receipt.setCode(nextPnCode());
        receipt.setReceiptType(request.receiptType());
        receipt.setSource(source);
        receipt.setNote(Strings.trimToNull(request.note()));
        receipt.setReceivedBy(actor);
        receipt.setReceivedAt(now);
        receipt.setSupplier(supplier);
        if (forOrder != null) {
            receipt.setForProductionOrderId(forOrder.getId());
            receipt.setForProductionOrderCode(forOrder.getCode());
        }

        // Inter 1 dòng 46: phiếu NVL chờ nhập — chưa cộng tồn.
        receipt.setStatus(ReceiptStatus.PENDING);
        receipt.setExpectedDate(request.expectedDate());
        List<RawMaterial> materials = validateRawLines(request.rawLines());
        requireSupplierSells(supplier, materials);
        receipt = goodsReceiptRepository.saveAndFlush(receipt);
        List<GoodsReceiptLine> lines = new ArrayList<>();
        for (int i = 0; i < materials.size(); i++) {
            GoodsReceiptLine line = new GoodsReceiptLine();
            line.setReceipt(receipt);
            line.setRawMaterial(materials.get(i));
            line.setLineNo(i + 1);
            line.setQtyExpected(request.rawLines().get(i).qty());
            lines.add(line);
        }
        lines = goodsReceiptLineRepository.saveAll(lines);
        Map<String, Object> audit = new LinkedHashMap<>();
        audit.put("code", receipt.getCode());
        audit.put("receiptType", ReceiptType.RAW.code());
        audit.put("status", ReceiptStatus.PENDING.code());
        audit.put("lines", lines.size());
        audit.put("supplierId", supplier.getId());
        audit.put("supplierCode", supplier.getCode());
        audit.put("expectedDate", request.expectedDate().toString());
        if (forOrder != null) {
            audit.put("forProductionOrderCode", forOrder.getCode());
        }
        if (original != null) {
            audit.put("compensatesReceiptId", original.getId());
            audit.put("compensatesReceiptCode", original.getCode());
        }
        auditLogService.record(actorId, "create", REF_TYPE, receipt.getId(), audit);
        if (original != null) {
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("code", original.getCode());
            link.put("receiptId", receipt.getId());
            link.put("receiptCode", receipt.getCode());
            auditLogService.record(actorId, AUDIT_COMPENSATE, REF_TYPE, original.getId(), link);
            original.setShortPending(false);
            goodsReceiptRepository.save(original);
        }
        if (rawReceiptNotifier != null) {
            rawReceiptNotifier.created(receipt, lines.size(), original, actor);
        }
        return toResponse(receipt, lines);
    }

    /** Phiếu TP đã gắn lệnh (nếu có) — dùng heal double-click «Báo làm xong». */
    public Optional<GoodsReceipt> findByProductionOrderId(Long productionOrderId) {
        if (productionOrderId == null) {
            return Optional.empty();
        }
        return goodsReceiptRepository.findByProductionOrderId(productionOrderId);
    }

    /**
     * Task 51 (Cường): phiếu nhập thành phẩm Pending từ lệnh SX — chưa cộng tồn.
     * Có thể nhiều dòng (chia khay 1 kg / 0,5 kg). Thủ kho xác nhận lô / vị trí ở bước sau.
     */
    @Transactional
    public GoodsReceipt createPendingFinishedFromProduction(
            Long productionOrderId,
            String productionOrderCode,
            List<FinishedPackLine> packs,
            Long actorId) {
        if (productionOrderId == null) {
            throw ApiException.badRequest("Thiếu lệnh sản xuất");
        }
        // Bấm «Báo làm xong» 2 lần: phiếu đã tạo (unique production_order_id) → tái dùng.
        Optional<GoodsReceipt> existing = goodsReceiptRepository.findByProductionOrderId(productionOrderId);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (packs == null || packs.isEmpty()) {
            throw ApiException.badRequest("Thiếu quy cách thành phẩm");
        }
        StringBuilder notePacks = new StringBuilder();
        int lineNo = 1;
        for (FinishedPackLine pack : packs) {
            if (pack == null || pack.variant() == null) {
                throw ApiException.badRequest("Thiếu quy cách thành phẩm");
            }
            if (pack.qty() == null || pack.qty().signum() <= 0) {
                throw ApiException.badRequest("Số lượng thành phẩm phải lớn hơn 0");
            }
            if (notePacks.length() > 0) {
                notePacks.append(" + ");
            }
            notePacks
                    .append(pack.variant().getSku())
                    .append(" × ")
                    .append(pack.qty().stripTrailingZeros().toPlainString());
            lineNo++;
        }
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        Instant now = Instant.now(clock);
        GoodsReceipt receipt = new GoodsReceipt();
        receipt.setCode(nextPnCode());
        receipt.setReceiptType(ReceiptType.FINISHED);
        receipt.setStatus(ReceiptStatus.PENDING);
        receipt.setProductionOrderId(productionOrderId);
        receipt.setSource(productionOrderCode);
        receipt.setNote("Chờ nhập TP từ lệnh " + productionOrderCode + " · " + notePacks);
        receipt.setReceivedBy(actor);
        receipt.setReceivedAt(now);
        try {
            GoodsReceipt saved = goodsReceiptRepository.saveAndFlush(receipt);
            lineNo = 1;
            List<Long> variantIds = new ArrayList<>();
            for (FinishedPackLine pack : packs) {
                GoodsReceiptLine line = new GoodsReceiptLine();
                line.setReceipt(saved);
                line.setProductVariant(pack.variant());
                line.setLineNo(lineNo++);
                line.setQtyExpected(pack.qty());
                goodsReceiptLineRepository.save(line);
                variantIds.add(pack.variant().getId());
            }
            Map<String, Object> audit = new LinkedHashMap<>();
            audit.put("code", saved.getCode());
            audit.put("receiptType", ReceiptType.FINISHED.code());
            audit.put("status", ReceiptStatus.PENDING.code());
            audit.put("productionOrderId", productionOrderId);
            audit.put("variantIds", variantIds);
            audit.put("packCount", packs.size());
            auditLogService.record(actorId, "create", REF_TYPE, saved.getId(), audit);
            return saved;
        } catch (DataIntegrityViolationException race) {
            return goodsReceiptRepository
                    .findByProductionOrderId(productionOrderId)
                    .orElseThrow(() -> race);
        }
    }

    /** Một dòng đóng gói khi tạo phiếu TP từ lệnh SX. */
    public record FinishedPackLine(ProductVariant variant, BigDecimal qty) {}

    /**
     * Inter 1 dòng 47: thủ kho xác nhận nhập kho phiếu NVL — mỗi dòng nhập SL thực nhận (có thể khác dự kiến,
     * 0 = không về), mã lô (trống = tự sinh), NSX/HSD, đơn giá. Cộng tồn theo lô NVL, phiếu → Hoàn thành.
     * Một dòng có thể tách nhiều lô khác NSX/HSD: tổng các lô phải bằng SL thực nhận, đơn giá chung cả dòng.
     * Nhận thiếu thì nhập số thực nhận và đóng phiếu. Giao dư quá mức cho phép thì chỉ đúng số đặt vào tồn, phần dư chờ
     * Chủ / Admin nhập thêm hoặc không lấy. Nhập muộn (hàng về trước hôm nay) phải có ghi chú.
     * Khóa phiếu để 2 người xác nhận cùng lúc không cộng tồn 2 lần.
     */
    @Transactional
    public GoodsReceiptResponse complete(Long id, RawReceiptCompleteRequest request, Long actorId) {
        return completeRaw(id, request, actorId, false);
    }

    /**
     * Chủ duyệt yêu cầu nhập kho của nhân viên kho: nhập đúng dữ liệu đã khai, người nhập kho vẫn là nhân viên đã khai.
     * Duyệt sang ngày sau thì không bắt ghi lại lý do nhập muộn.
     */
    @Transactional
    public GoodsReceiptResponse completeApproved(Long id, RawReceiptCompleteRequest request, Long requesterId) {
        return completeRaw(id, request, requesterId, true);
    }

    /**
     * Nhân viên kho gửi duyệt nhập kho: kiểm tra như lúc nhập thật nhưng không cộng tồn.
     *
     * @return yêu cầu đã chốt ngày hàng về (để Chủ duyệt hôm sau vẫn đúng ngày)
     */
    @Transactional
    public RawReceiptCompleteRequest validateForApproval(Long id, RawReceiptCompleteRequest request) {
        GoodsReceipt receipt = lockPendingRaw(id, false);
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        Map<Long, RawReceiptCompleteLineRequest> inputs = indexCompleteLines(request, lines);
        RawCompletionCheck check = checkRawCompletion(receipt, lines, inputs, request, false);
        return new RawReceiptCompleteRequest(request.lines(), request.note(), check.deliveredOn());
    }

    /** Đánh dấu / bỏ đánh dấu phiếu đang chờ Chủ duyệt nhập kho. */
    @Transactional
    public void markCompletionPending(Long id, boolean pending) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        receipt.setCompletionPending(pending ? Boolean.TRUE : null);
        goodsReceiptRepository.save(receipt);
    }

    private GoodsReceipt lockPendingRaw(Long id, boolean fromApproval) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        if (receipt.getReceiptType() != ReceiptType.RAW) {
            throw ApiException.conflict("Chỉ phiếu nhập nguyên liệu mới xác nhận nhập kho theo bước này");
        }
        assertPending(receipt);
        if (!fromApproval && Boolean.TRUE.equals(receipt.getCompletionPending())) {
            throw ApiException.conflict("Phiếu " + receipt.getCode() + " đang chờ Chủ cửa hàng duyệt nhập kho");
        }
        return receipt;
    }

    private record RawCompletionCheck(BigDecimal totalReceived, LocalDate deliveredOn, String note) {}

    private GoodsReceiptResponse completeRaw(
            Long id, RawReceiptCompleteRequest request, Long actorId, boolean fromApproval) {
        GoodsReceipt receipt = lockPendingRaw(id, fromApproval);
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        Map<Long, RawReceiptCompleteLineRequest> inputs = indexCompleteLines(request, lines);
        RawCompletionCheck check = checkRawCompletion(receipt, lines, inputs, request, fromApproval);
        BigDecimal totalReceived = check.totalReceived();
        LocalDate deliveredOn = check.deliveredOn();
        String note = check.note();
        receipt.setCompletionPending(null);
        return applyRawCompletion(receipt, lines, inputs, actorId, totalReceived, deliveredOn, note);
    }

    private RawCompletionCheck checkRawCompletion(
            GoodsReceipt receipt,
            List<GoodsReceiptLine> lines,
            Map<Long, RawReceiptCompleteLineRequest> inputs,
            RawReceiptCompleteRequest request,
            boolean fromApproval) {
        // Chốt mức lệch cho phép và hạn sử dụng tối thiểu ngay lúc nhập: sau này đổi Cấu hình thì phiếu này giữ nguyên kết quả.
        QtyTolerance tolerance = appConfigService.rawReceiptTolerance();
        MinShelfLife minShelfLife = appConfigService.rawReceiptMinShelfLife();
        lines.forEach(line -> {
            line.setQtyTolerancePercent(tolerance.percentFor(line.getRawMaterial()));
            line.setMinShelfLifeDays(minShelfLife.daysFor(line.getRawMaterial()));
        });
        LocalDate today = LocalDate.now(clock.withZone(VN));
        BigDecimal totalReceived = BigDecimal.ZERO;
        for (GoodsReceiptLine line : lines) {
            RawReceiptCompleteLineRequest input = inputs.get(line.getId());
            String name = line.getRawMaterial().getName();
            if (input.qtyReceived().signum() > 0) {
                if (input.unitPrice() == null || input.unitPrice().signum() <= 0) {
                    throw ApiException.badRequest("Vui lòng nhập đơn giá nhập lớn hơn 0 cho " + name);
                }
                RawQuantityRules.requireWholeIfPiece(line.getRawMaterial().getUnit(), input.qtyReceived(), name);
                BigDecimal stockQty = stockQtyOf(line, input);
                requireLotsMatchStock(input, stockQty, name);
                for (RawReceiptLotRequest lot : input.lotsFor(stockQty)) {
                    if (lot.mfgDate() != null && lot.expDate() != null && lot.expDate().isBefore(lot.mfgDate())) {
                        throw ApiException.badRequest("HSD của " + name + " không được trước ngày sản xuất");
                    }
                    if (lot.expDate() != null && lot.expDate().isBefore(today)) {
                        throw ApiException.badRequest("HSD của " + name + " đã qua - không nhập kho lô hết hạn");
                    }
                }
            }
            totalReceived = totalReceived.add(stockQtyOf(line, input));
        }
        if (totalReceived.signum() <= 0) {
            throw ApiException.badRequest(
                    "Không có món nào được nhận. Hãy hủy phiếu.");
        }
        LocalDate deliveredOn = request.deliveredOn() == null ? today : request.deliveredOn();
        if (deliveredOn.isAfter(today)) {
            throw ApiException.badRequest("Ngày hàng về không được sau hôm nay");
        }
        LocalDate createdOn = receipt.getReceivedAt() == null ? null : LocalDate.ofInstant(receipt.getReceivedAt(), VN);
        if (!rawReceiptProperties.allowDeliveredBeforeCreated()
                && createdOn != null && deliveredOn.isBefore(createdOn)) {
            throw ApiException.badRequest("Ngày hàng về không được trước ngày lập phiếu ("
                    + createdOn.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ")");
        }
        // Ngày sản xuất phải bằng hoặc trước ngày hàng về: hàng chưa sản xuất thì không thể về kho.
        for (GoodsReceiptLine line : lines) {
            RawReceiptCompleteLineRequest input = inputs.get(line.getId());
            if (input.qtyReceived().signum() > 0
                    && input.lotsFor(input.qtyReceived()).stream()
                            .anyMatch(lot -> lot.mfgDate() != null && lot.mfgDate().isAfter(deliveredOn))) {
                throw ApiException.badRequest("Ngày sản xuất của " + line.getRawMaterial().getName()
                        + " không được sau ngày hàng về ("
                        + deliveredOn.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ")");
            }
        }
        for (GoodsReceiptLine line : lines) {
            RawReceiptCompleteLineRequest input = inputs.get(line.getId());
            if (input.qtyReceived().signum() > 0) {
                input.lotsFor(input.qtyReceived()).forEach(lot -> requireEnoughShelfLife(line, lot.expDate(), deliveredOn));
            }
        }
        String note = Strings.trimToNull(request.note());
        if (!fromApproval && deliveredOn.isBefore(today) && note == null) {
            throw ApiException.badRequest("Hàng về trước hôm nay - vui lòng ghi lý do nhập kho muộn");
        }
        return new RawCompletionCheck(totalReceived, deliveredOn, note);
    }

    private GoodsReceiptResponse applyRawCompletion(
            GoodsReceipt receipt,
            List<GoodsReceiptLine> lines,
            Map<Long, RawReceiptCompleteLineRequest> inputs,
            Long actorId,
            BigDecimal totalReceived,
            LocalDate deliveredOn,
            String note) {
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        // Khóa NVL theo thứ tự id để 2 phiếu cùng NVL không khóa chéo nhau.
        Map<Long, RawMaterial> locked = new HashMap<>();
        lines.stream()
                .map(line -> line.getRawMaterial().getId())
                .distinct()
                .sorted()
                .forEach(materialId -> locked.put(materialId, rawMaterialRepository
                        .findByIdForUpdate(materialId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"))));

        List<String> excessItems = new ArrayList<>();
        for (GoodsReceiptLine line : lines) {
            RawReceiptCompleteLineRequest input = inputs.get(line.getId());
            BigDecimal stockQty = stockQtyOf(line, input);
            BigDecimal excess = input.qtyReceived().subtract(stockQty);
            line.setQtyReceived(stockQty);
            if (excess.signum() > 0) {
                line.setQtyDelivered(input.qtyReceived());
                line.setQtyExcessPending(excess);
                excessItems.add(itemText(line.getRawMaterial(), excess));
            }
            if (input.qtyReceived().signum() <= 0) {
                line.setMfgDate(input.mfgDate());
                line.setExpDate(input.expDate());
                line.setLotCode(null);
                line.setUnitPrice(null);
                continue;
            }
            line.setUnitPrice(input.unitPrice());
            boolean first = true;
            for (RawReceiptLotRequest lotInput : input.lotsFor(stockQty)) {
                RawMaterialLot lot = rawMaterialStockService.receive(
                        locked.get(line.getRawMaterial().getId()),
                        // Mã lô nguyên liệu luôn tự sinh (NVL-yyMMdd-NN), bỏ qua mã gửi lên.
                        null,
                        lotInput.mfgDate(),
                        lotInput.expDate(),
                        input.unitPrice(),
                        lotInput.qty(),
                        receipt,
                        actor,
                        "Nhập nguyên liệu " + receipt.getCode());
                // Dòng phiếu chỉ giữ được một lô → lấy lô hết hạn sớm nhất (xuất trước theo FEFO).
                if (first || expiresBefore(lotInput.expDate(), line.getExpDate())) {
                    line.setLotCode(lot.getLotCode());
                    line.setMfgDate(lotInput.mfgDate());
                    line.setExpDate(lotInput.expDate());
                    line.setRawLot(lot);
                }
                first = false;
            }
        }
        goodsReceiptLineRepository.saveAll(lines);

        Instant now = Instant.now(clock);
        receipt.setStatus(ReceiptStatus.COMPLETED);
        // Giữ nguyên receivedAt = giờ lập phiếu; giờ nhập kho nằm ở completedAt.
        receipt.setCompletedAt(now);
        receipt.setCompletedBy(actor);
        if (note != null) {
            receipt.setNote(receipt.getNote() == null ? note : receipt.getNote() + " - " + note);
        }
        receipt.setDeliveredOn(deliveredOn);
        LocalDate due = receipt.getDueDate();
        if (due != null) {
            receipt.setDeliveryStatus(DeliveryStatus.judge(deliveredOn, due));
            receipt.setDeliveryDays((int) Math.abs(ChronoUnit.DAYS.between(due, deliveredOn)));
        }
        List<String> shortItems = shortItemsOf(lines);
        receipt.setShortPending(shortItems.isEmpty() ? null : true);
        goodsReceiptRepository.save(receipt);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("status", ReceiptStatus.COMPLETED.code());
        detail.put("lines", lines.size());
        detail.put("qtyReceived", totalReceived);
        detail.put("deliveredOn", deliveredOn.toString());
        if (!excessItems.isEmpty()) {
            detail.put("excessItems", String.join(", ", excessItems));
        }
        if (note != null) {
            detail.put("note", note);
        }
        if (receipt.getDeliveryStatus() != null) {
            detail.put("deliveryStatus", receipt.getDeliveryStatus().code());
            detail.put("deliveryDays", receipt.getDeliveryDays());
        }
        auditLogService.record(actorId, "complete", REF_TYPE, receipt.getId(), detail);
        GoodsReceipt original = originalOf(receipt).orElse(null);
        if (original != null) {
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("code", original.getCode());
            link.put("items", receipt.getCode()
                    + (shortItems.isEmpty() ? ", giao đủ" : ", còn thiếu " + String.join(", ", shortItems)));
            auditLogService.record(actorId, AUDIT_COMPENSATION_COMPLETED, REF_TYPE, original.getId(), link);
        }
        if (rawReceiptNotifier != null) {
            rawReceiptNotifier.completed(receipt, lines, original, note, actor);
        }
        return toResponse(receipt, lines);
    }

    /**
     * Chủ / Admin nhận thêm phần giao dư đang chờ: mỗi dòng thành một lô mới, cộng vào số thực nhận. Quyết
     * một lần cho cả phiếu: phần còn lại của lượt này coi như không lấy, trả nhà cung cấp.
     */
    @Transactional
    public GoodsReceiptResponse receiveExcess(Long id, ReceiptExcessRequest request, Long actorId) {
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        GoodsReceipt receipt = lockForExcess(id, actor);
        LocalDate today = LocalDate.now(clock.withZone(VN));
        LocalDate deliveredOn = receipt.getDeliveredOn() == null ? today : receipt.getDeliveredOn();
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        Map<Long, GoodsReceiptLine> linesById =
                lines.stream().collect(Collectors.toMap(GoodsReceiptLine::getId, line -> line));
        Set<Long> seen = new HashSet<>();
        for (ReceiptExcessRequest.Line input : request.lines()) {
            GoodsReceiptLine line = linesById.get(input.lineId());
            if (line == null) {
                throw ApiException.badRequest("Dòng không thuộc phiếu này");
            }
            if (!seen.add(input.lineId())) {
                throw ApiException.badRequest("Dòng phiếu bị lặp");
            }
            String name = line.getRawMaterial().getName();
            if (!line.hasPendingExcess()) {
                throw ApiException.badRequest(name + " không còn phần dư nào chờ nhập");
            }
            if (input.qty().compareTo(line.getQtyExcessPending()) > 0) {
                throw ApiException.badRequest(name + " chỉ dư " + plain(line.getQtyExcessPending()) + " "
                        + RawReceiptNotifier.unitOf(line.getRawMaterial()));
            }
            if (input.mfgDate() != null && input.mfgDate().isAfter(deliveredOn)) {
                throw ApiException.badRequest("Ngày sản xuất của " + name + " không được sau ngày hàng về");
            }
            if (input.mfgDate() != null && input.expDate() != null && input.expDate().isBefore(input.mfgDate())) {
                throw ApiException.badRequest("HSD của " + name + " không được trước ngày sản xuất");
            }
            if (input.expDate() != null && input.expDate().isBefore(today)) {
                throw ApiException.badRequest("HSD của " + name + " đã qua - không nhập kho lô hết hạn");
            }
        }

        // Khóa NVL theo thứ tự id để 2 phiếu cùng NVL không khóa chéo nhau.
        Map<Long, RawMaterial> locked = new HashMap<>();
        request.lines().stream()
                .map(input -> linesById.get(input.lineId()).getRawMaterial().getId())
                .sorted()
                .forEach(materialId -> locked.put(materialId, rawMaterialRepository
                        .findByIdForUpdate(materialId)
                        .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"))));
        List<String> items = new ArrayList<>();
        for (ReceiptExcessRequest.Line input : request.lines()) {
            GoodsReceiptLine line = linesById.get(input.lineId());
            RawMaterial material = locked.get(line.getRawMaterial().getId());
            BigDecimal price = input.unitPrice() == null ? line.getUnitPrice() : input.unitPrice();
            RawMaterialLot lot = rawMaterialStockService.receive(
                    material,
                    null,
                    input.mfgDate(),
                    input.expDate(),
                    price,
                    input.qty(),
                    receipt,
                    actor,
                    "Nhập thêm phần dư " + receipt.getCode());
            line.setQtyReceived(line.getQtyReceived().add(input.qty()));
            BigDecimal left = line.getQtyExcessPending().subtract(input.qty());
            line.setQtyExcessPending(left.signum() > 0 ? left : null);
            line.setExcessUnitPrice(price.compareTo(line.getUnitPrice()) == 0 ? null : price);
            if (expiresBefore(input.expDate(), line.getExpDate())) {
                line.setLotCode(lot.getLotCode());
                line.setMfgDate(input.mfgDate());
                line.setExpDate(input.expDate());
                line.setRawLot(lot);
            }
            items.add(itemText(material, input.qty()));
        }
        List<String> rejected = closePendingExcess(lines);
        goodsReceiptLineRepository.saveAll(lines);

        String note = Strings.trimToNull(request.note());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("items", String.join(", ", items)
                + (rejected.isEmpty() ? "" : ". Không lấy " + String.join(", ", rejected) + ", trả nhà cung cấp"));
        if (note != null) {
            detail.put("note", note);
        }
        auditLogService.record(actorId, AUDIT_EXCESS, REF_TYPE, receipt.getId(), detail);
        if (rawReceiptNotifier != null) {
            rawReceiptNotifier.excessReceived(receipt, items, rejected, actor);
        }
        return toResponse(receipt, lines);
    }

    /** Chủ / Admin không lấy phần giao dư còn chờ: kho trả lại nhà cung cấp, tồn không đổi, phiếu vẫn ghi giao dư. */
    @Transactional
    public GoodsReceiptResponse rejectExcess(Long id, ReceiptVarianceNoteRequest request, Long actorId) {
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        GoodsReceipt receipt = lockForExcess(id, actor);
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        List<String> items = closePendingExcess(lines);
        if (items.isEmpty()) {
            throw ApiException.conflict("Phiếu " + receipt.getCode() + " không còn phần dư nào chờ quyết định");
        }
        goodsReceiptLineRepository.saveAll(lines);

        String note = request == null ? null : Strings.trimToNull(request.note());
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("items", String.join(", ", items));
        if (note != null) {
            detail.put("note", note);
        }
        auditLogService.record(actorId, AUDIT_REJECT_EXCESS, REF_TYPE, receipt.getId(), detail);
        if (rawReceiptNotifier != null) {
            rawReceiptNotifier.excessRejected(receipt, items, note, actor);
        }
        return toResponse(receipt, lines);
    }

    /** Chủ / Admin chấp nhận phần giao thiếu, không nhập bù: tồn và tiền không đổi, phiếu vẫn ghi giao thiếu. */
    @Transactional
    public GoodsReceiptResponse acceptShort(Long id, ReceiptVarianceNoteRequest request, Long actorId) {
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        if (!RawReceiptNotifier.isOwnerSide(actor)) {
            throw ApiException.forbidden("Chỉ Chủ cửa hàng được quyết định phần giao thiếu");
        }
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        List<String> items = receipt.getReceiptType() == ReceiptType.RAW && receipt.getStatus() == ReceiptStatus.COMPLETED
                ? shortItemsOf(lines)
                : List.of();
        if (items.isEmpty()) {
            throw ApiException.conflict("Phiếu " + receipt.getCode() + " không giao thiếu");
        }
        if (Boolean.FALSE.equals(receipt.getShortPending()) || hasActiveCompensation(id)) {
            throw ApiException.conflict("Phần giao thiếu của phiếu " + receipt.getCode() + " đã được quyết định");
        }
        receipt.setShortPending(false);
        goodsReceiptRepository.save(receipt);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("items", String.join(", ", items));
        String note = request == null ? null : Strings.trimToNull(request.note());
        if (note != null) {
            detail.put("note", note);
        }
        auditLogService.record(actorId, AUDIT_ACCEPT_SHORT, REF_TYPE, id, detail);
        if (rawReceiptNotifier != null) {
            rawReceiptNotifier.shortAccepted(receipt, items, note, actor);
        }
        return toResponse(receipt, lines);
    }

    /** Các món giao thiếu quá mức cho phép, kèm số lượng thiếu. */
    private List<String> shortItemsOf(List<GoodsReceiptLine> lines) {
        return lines.stream()
                .filter(rawReceiptProperties::isShort)
                .map(line -> itemText(line.getRawMaterial(), line.getQtyExpected().subtract(line.getQtyReceived())))
                .toList();
    }

    /** Đóng mọi phần dư còn chờ; trả về tên món kèm số lượng không lấy. */
    private static List<String> closePendingExcess(List<GoodsReceiptLine> lines) {
        List<String> rejected = new ArrayList<>();
        for (GoodsReceiptLine line : lines) {
            if (line.hasPendingExcess()) {
                rejected.add(itemText(line.getRawMaterial(), line.getQtyExcessPending()));
                line.setQtyExcessPending(null);
            }
        }
        return rejected;
    }

    /** Khóa phiếu để hai người không cùng quyết một phần dư. */
    private GoodsReceipt lockForExcess(Long id, AppUser actor) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        if (!RawReceiptNotifier.isOwnerSide(actor)) {
            throw ApiException.forbidden("Chỉ Chủ cửa hàng được quyết định phần giao dư");
        }
        if (receipt.getReceiptType() != ReceiptType.RAW || receipt.getStatus() != ReceiptStatus.COMPLETED) {
            throw ApiException.conflict("Chỉ phiếu nguyên liệu đã nhập kho mới có phần giao dư");
        }
        return receipt;
    }

    /**
     * Lô / HSD / vị trí của phiếu thành phẩm đã nhập kho (màn Hoàn thành của lệnh SX).
     * {@code null} khi phiếu chưa nhập. Vị trí đọc từ dòng sổ kho IN của phiếu.
     */
    public FinishedPutAwayResponse finishedPutAway(Long receiptId) {
        if (receiptId == null) {
            return null;
        }
        List<GoodsReceiptLine> received = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(receiptId).stream()
                .filter(l -> l.getProductVariant() != null
                        && l.getQtyReceived() != null
                        && l.getQtyReceived().signum() > 0)
                .toList();
        if (received.isEmpty()) {
            return null;
        }
        GoodsReceiptLine line = received.get(0);
        BigDecimal receivedQty = BigDecimal.ZERO;
        BigDecimal receivedKg = BigDecimal.ZERO;
        for (GoodsReceiptLine l : received) {
            receivedQty = receivedQty.add(l.getQtyReceived());
            receivedKg = receivedKg.add(l.getQtyReceived().multiply(PackSizes.trayWeightKg(l.getProductVariant())));
        }
        Location location = stockLedgerRepository.findByRefTypeAndRefIdForAllocation(REF_TYPE, receiptId).stream()
                .filter(e -> e.getEntryType() == LedgerEntryType.IN && e.getLocation() != null)
                .map(StockLedger::getLocation)
                .findFirst()
                .orElse(null);
        Lot lot = line.getLotCode() == null || line.getLotCode().isBlank()
                ? null
                : lotRepository.findByLotCodeIgnoreCase(line.getLotCode()).orElse(null);
        return new FinishedPutAwayResponse(
                line.getLotCode(),
                line.getExpDate(),
                location == null ? null : location.getCode(),
                location == null ? null : location.getZone(),
                location == null || location.getWarehouse() == null ? null : location.getWarehouse().getName(),
                lot == null ? null : lot.getUnitCost(),
                lot == null ? null : lot.getUnitCostFinal(),
                receivedQty,
                receivedKg.setScale(4, RoundingMode.HALF_UP));
    }

    /**
     * Inter 1 dòng 52: xác nhận nhập kho phiếu TP pending từ lệnh SX — lô / NSX / HSD / vị trí / SL,
     * giá vốn/khay = (NVL thật + chi phí SX) ÷ SL nhập, cộng tồn, phiếu + lệnh → Hoàn thành.
     */
    @Transactional
    public GoodsReceiptResponse completeFinished(Long id, FinishedReceiptCompleteRequest request, Long actorId) {
        try {
            return doCompleteFinished(id, request, actorId);
        } catch (ApiException ex) {
            throw ex;
        } catch (DataIntegrityViolationException ex) {
            String root = ex.getMostSpecificCause() == null ? ex.getMessage() : ex.getMostSpecificCause().getMessage();
            log.warn("completeFinished integrity id={}: {}", id, root);
            if (root != null && root.toLowerCase(Locale.ROOT).contains("production_order_status")) {
                throw ApiException.conflict(
                        "DB chưa nhận trạng thái COMPLETED của lệnh SX — restart API rồi thử lại");
            }
            throw ApiException.conflict("Không nhập kho được: " + root);
        } catch (RuntimeException ex) {
            Throwable root = ex;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            log.error("completeFinished failed id={}", id, ex);
            throw ApiException.badRequest("Không nhập kho được: " + root.getMessage());
        }
    }

    private GoodsReceiptResponse doCompleteFinished(
            Long id, FinishedReceiptCompleteRequest request, Long actorId) {
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        if (receipt.getReceiptType() != ReceiptType.FINISHED) {
            throw ApiException.conflict("Chỉ phiếu nhập thành phẩm mới xác nhận theo bước này");
        }
        // Dùng field thô — getStatus() coi null là COMPLETED (phiếu cũ).
        if (receipt.getStatus() == ReceiptStatus.COMPLETED) {
            return toResponse(receipt, goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id));
        }
        assertPending(receipt);
        if (receipt.getProductionOrderId() == null) {
            throw ApiException.conflict("Phiếu thành phẩm này không gắn lệnh sản xuất — hãy tạo phiếu nhập tay");
        }
        LocalDate today = LocalDate.now(clock.withZone(VN));
        Location putAway = locationRepository
                .findById(request.locationId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí"));
        String zone = putAway.getZone() == null ? "" : putAway.getZone().trim();
        String locCode = putAway.getCode() == null ? "" : putAway.getCode();
        if ("Ngừng dùng".equalsIgnoreCase(zone) || locCode.toUpperCase(Locale.ROOT).startsWith("XX-")) {
            throw ApiException.badRequest("Vị trí đã ngừng dùng — chọn vị trí kho thường (vd. A-01)");
        }
        if (putAway.getWarehouse() != null && !putAway.getWarehouse().isActive()) {
            throw ApiException.badRequest("Kho của vị trí đã ngừng dùng");
        }

        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id);
        List<GoodsReceiptLine> fgLines = lines.stream()
                .filter(l -> l.getProductVariant() != null)
                .sorted(Comparator.comparingInt(GoodsReceiptLine::getLineNo))
                .toList();
        if (fgLines.isEmpty()) {
            throw ApiException.badRequest("Phiếu thiếu dòng thành phẩm");
        }

        // Chỉ đọc chi phí/mã lệnh — không findByIdForUpdate (tránh conflict OneToOne finishedReceipt
        // trùng phiếu đang khóa → Hibernate entityEntry is null).
        ProductionOrder order = productionOrderRepository
                .findById(receipt.getProductionOrderId())
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy lệnh sản xuất"));
        if (order.getStatus() == ProductionOrderStatus.COMPLETED) {
            return toResponse(receipt, lines);
        }
        if (order.getStatus() != ProductionOrderStatus.AWAITING_RECEIPT) {
            throw ApiException.conflict("Lệnh sản xuất không ở trạng thái chờ nhập kho");
        }

        LocalDate finishedDate = order.getFinishedDate();
        LocalDate mfg = request.mfgDate() != null
                ? request.mfgDate()
                : (finishedDate != null ? finishedDate : today);
        if (mfg.isAfter(today)) {
            throw ApiException.badRequest("Ngày sản xuất không được sau hôm nay");
        }
        MaterialIssue issue = order.getMaterialIssue();
        LocalDate issuedOn = issue == null || issue.getCompletedAt() == null
                ? null
                : LocalDate.ofInstant(issue.getCompletedAt(), VN);
        if (issuedOn != null && mfg.isBefore(issuedOn)) {
            throw ApiException.badRequest(
                    "Ngày sản xuất không được trước ngày xuất nguyên liệu (" + issuedOn + ")");
        }
        // Thành phẩm từ lệnh SX: HSD cố định = NSX + 6 tháng.
        LocalDate lockedExp = mfg.plusMonths(6);
        if (request.expDate() != null && !request.expDate().equals(lockedExp)) {
            throw ApiException.badRequest(
                    "HSD thành phẩm từ lệnh SX cố định NSX + 6 tháng (" + lockedExp + ")");
        }
        if (lockedExp.isBefore(today)) {
            throw ApiException.badRequest("HSD đã qua — không nhập kho lô hết hạn");
        }
        LocalDate expDate = lockedExp;

        // Một dòng: cho phép sửa SL nhập (giống cũ). Nhiều dòng (chia 1kg/0,5kg): giữ đúng qtyExpected.
        List<Integer> receiveQtys = new ArrayList<>();
        if (fgLines.size() == 1) {
            receiveQtys.add(request.qty());
        } else {
            int expectedSum = 0;
            for (GoodsReceiptLine line : fgLines) {
                BigDecimal expected = line.getQtyExpected();
                if (expected == null || expected.signum() <= 0 || expected.stripTrailingZeros().scale() > 0) {
                    throw ApiException.badRequest("Số khay từng quy cách phải là số nguyên dương");
                }
                int q = expected.intValueExact();
                receiveQtys.add(q);
                expectedSum += q;
            }
            if (request.qty() != expectedSum) {
                throw ApiException.badRequest(
                        "Số khay nhập phải đúng tổng đóng gói (" + expectedSum + " khay)");
            }
        }

        // Giá tạm TP = NVL; OH tháng vào giá chốt lúc khóa sổ (không cộng actual_production_cost).
        BigDecimal material = order.getActualMaterialCost() == null ? BigDecimal.ZERO : order.getActualMaterialCost();
        BigDecimal totalCost = material;

        BigDecimal totalWeightKg = BigDecimal.ZERO;
        List<ProductVariant> variants = new ArrayList<>();
        for (int i = 0; i < fgLines.size(); i++) {
            Long variantId = fgLines.get(i).getProductVariant().getId();
            ProductVariant variant = productVariantRepository
                    .findWithProductById(variantId)
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy quy cách sản phẩm"));
            variants.add(variant);
            totalWeightKg = totalWeightKg.add(
                    PackSizes.trayWeightKg(variant).multiply(BigDecimal.valueOf(receiveQtys.get(i))));
        }
        if (totalWeightKg.signum() <= 0) {
            throw ApiException.badRequest("Tổng khối lượng thành phẩm không hợp lệ");
        }
        // ĐG bình quân TP trước khi nhập lô mới — để thông báo giá nêu "từ … lên …".
        BigDecimal wacOneKgBefore = sellPriceReviewService == null || variants.isEmpty()
                ? null
                : sellPriceReviewService.currentWacOneKg(variants.get(0).getId());
        BigDecimal costPerKg = totalCost.divide(totalWeightKg, 4, RoundingMode.HALF_UP);
        // Giá vốn quy đổi khay 1 kg — gợi ý bán (Task 59: không tự đổi listPrice).
        BigDecimal unitCostOneKg = costPerKg.setScale(2, RoundingMode.HALF_UP);
        int markupPercent = appConfigService.sellPriceMarkupPercent();
        BigDecimal priceOneKg = appConfigService.sellPriceFromUnitCost(unitCostOneKg);

        String orderCode = order.getCode();
        Long orderId = order.getId();

        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        String baseLot = Strings.trimToNull(request.lotCode());
        List<ReceiptItemResponse> items = new ArrayList<>();
        BigDecimal totalAmount = BigDecimal.ZERO;
        int totalQty = 0;

        for (int i = 0; i < fgLines.size(); i++) {
            GoodsReceiptLine line = fgLines.get(i);
            ProductVariant variant = variants.get(i);
            int qty = receiveQtys.get(i);
            BigDecimal unitCost = costPerKg
                    .multiply(PackSizes.trayWeightKg(variant))
                    .setScale(2, RoundingMode.HALF_UP);
            String lotCode = baseLot;
            if (lotCode != null && fgLines.size() > 1) {
                lotCode = lotCode + "-" + (i + 1);
            }
            FinishedReceiptLineRequest stockLine = new FinishedReceiptLineRequest(
                    variant.getId(), lotCode, mfg, expDate, request.locationId(), qty);
            Lot lot = resolveLot(variant, stockLine);
            lot.setUnitCost(unitCost);
            lotRepository.save(lot);
            stockService.receiveIn(StockMutation.of(
                    variant.getId(),
                    lot.getId(),
                    request.locationId(),
                    qty,
                    REF_TYPE,
                    receipt.getId(),
                    "Nhập thành phẩm từ lệnh " + orderCode,
                    actorId));

            line.setQtyReceived(BigDecimal.valueOf(qty));
            line.setLotCode(lot.getLotCode());
            line.setMfgDate(mfg);
            line.setExpDate(expDate);
            line.setUnitPrice(unitCost);
            goodsReceiptLineRepository.save(line);

            items.add(new ReceiptItemResponse(
                    variant.getSku() + " · " + lot.getLotCode(), (double) qty, "khay"));
            totalAmount = totalAmount.add(unitCost.multiply(BigDecimal.valueOf(qty)));
            totalQty += qty;
        }

        Instant now = Instant.now(clock);
        receipt.setStatus(ReceiptStatus.COMPLETED);
        receipt.setReceivedAt(now);
        receipt.setCompletedAt(now);
        receipt.setCompletedBy(actor);
        String note = Strings.trimToNull(request.note());
        if (note != null) {
            receipt.setNote(receipt.getNote() == null ? note : receipt.getNote() + " - " + note);
        }
        goodsReceiptRepository.save(receipt);

        // Snapshot trước markCompleted (clearAutomatically) — tránh lazy fail.
        final String receiptCode = receipt.getCode();
        final Long preferSalesOrderId =
                order.getSalesOrder() == null ? null : order.getSalesOrder().getId();
        Long productId = order.getProduct() == null ? null : order.getProduct().getId();
        String productName = order.getProduct() == null ? null : order.getProduct().getName();
        String productionCode = order.getCode();

        int closed = productionOrderRepository.markCompletedAfterFinishedReceipt(orderId);
        if (closed == 0) {
            throw ApiException.conflict("Lệnh sản xuất không còn ở trạng thái chờ nhập kho");
        }
        if (realtimeEvents != null) {
            realtimeEvents.productionUpdated(orderId);
        }

        // Sau commit: ưu tiên đơn gắn lệnh SX này, hold/reclaim TP + chuyển Chờ tất toán.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        int advanced =
                                preorderFulfillmentService.reconcileInProductionPreorders(preferSalesOrderId);
                        if (advanced > 0) {
                            log.info(
                                    "Post-receipt {}: advanced {} preorder(s) to AWAITING_SETTLEMENT (preferOrderId={})",
                                    receiptCode,
                                    advanced,
                                    preferSalesOrderId);
                        }
                    } catch (RuntimeException ex) {
                        log.warn(
                                "post-receipt settlement after {} failed: {}",
                                receiptCode,
                                ex.getMessage());
                    }
                }
            });
        }

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("status", ReceiptStatus.COMPLETED.code());
        detail.put("productionOrderId", orderId);
        detail.put("qty", totalQty);
        detail.put("unitCostOneKg", unitCostOneKg);
        detail.put("suggestedSellPrice", priceOneKg);
        detail.put("markupPercent", markupPercent);
        detail.put("locationId", request.locationId());
        detail.put("packLines", fgLines.size());
        auditLogService.record(actorId, "complete", REF_TYPE, receipt.getId(), detail);

        if (sellPriceReviewService != null) {
            try {
                sellPriceReviewService.notifyAfterFinishedReceipt(
                        productId, productName, productionCode, variants, wacOneKgBefore);
            } catch (RuntimeException ex) {
                log.warn("sell-price review notify after {} failed: {}", receiptCode, ex.getMessage());
            }
        }

        // Không gọi GoodsReceiptResponse.from(receipt) — tránh lazy receivedBy/completedBy
        // (Hibernate entityEntry null khi phiếu/lệnh OneToOne vừa flush).
        String source = receipt.getSource();
        return new GoodsReceiptResponse(
                receipt.getId(),
                receipt.getCode(),
                ReceiptType.FINISHED,
                source,
                actorId,
                now,
                receipt.getNote(),
                actor == null ? null : actor.getFullName(),
                source == null || source.isBlank() ? "—" : source,
                items,
                ReceiptStatus.COMPLETED,
                null,
                now,
                actor == null ? null : actor.getFullName(),
                totalAmount,
                List.of(),
                null,
                null,
                null,
                null,
                null,
                false);
    }

    /**
     * Hủy phiếu còn chờ nhập (chưa cộng tồn nên không phải hoàn tồn). Lý do bắt buộc. Hủy vì lý do của cửa hàng thì
     * không ghi kết quả giao hàng; hủy vì nhà cung cấp trễ hẹn thì tính một lần giao trễ, số ngày trễ tính đến hôm hủy;
     * hủy vì hàng không đạt hạn dùng (lúc nào cũng chọn được) thì tính một phiếu giao thiếu, không đụng tỷ lệ đúng hẹn.
     * Phiếu nguyên liệu: nhân viên kho chỉ hủy được phiếu do mình tạo, Chủ / Admin hủy được mọi phiếu.
     */
    @Transactional
    public GoodsReceiptResponse cancel(
            Long id, String reason, boolean supplierLate, boolean shelfLifeRejected, Long actorId) {
        String why = Strings.trimToNull(reason);
        if (why == null) {
            throw ApiException.badRequest("Vui lòng nhập lý do hủy phiếu");
        }
        GoodsReceipt receipt = goodsReceiptRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu nhập"));
        assertPending(receipt);
        if (Boolean.TRUE.equals(receipt.getCompletionPending())) {
            throw ApiException.conflict("Phiếu " + receipt.getCode()
                    + " đang chờ Chủ cửa hàng duyệt nhập kho — Chủ từ chối yêu cầu trước rồi mới hủy phiếu");
        }
        AppUser actor = actorId == null ? null : userRepository.findById(actorId).orElse(null);
        if (receipt.getReceiptType() == ReceiptType.RAW && !canCancelRaw(receipt, actor)) {
            throw ApiException.forbidden("Bạn chỉ hủy được phiếu do chính mình tạo. Phiếu " + receipt.getCode()
                    + " cần Chủ cửa hàng hủy.");
        }
        if (supplierLate && shelfLifeRejected) {
            throw ApiException.badRequest("Chỉ chọn một lý do hủy phiếu");
        }
        if (shelfLifeRejected) {
            if (receipt.getReceiptType() != ReceiptType.RAW) {
                throw ApiException.badRequest("Lý do này chỉ dùng cho phiếu nhập nguyên liệu");
            }
            receipt.setShelfLifeRejected(true);
        }
        if (supplierLate) {
            LocalDate due = receipt.getReceiptType() == ReceiptType.RAW ? receipt.getDueDate() : null;
            long lateDays = due == null ? 0 : ChronoUnit.DAYS.between(due, LocalDate.now(clock.withZone(VN)));
            if (lateDays <= 0) {
                throw ApiException.badRequest("Phiếu " + receipt.getCode()
                        + " chưa quá ngày hẹn giao nên không thể hủy vì nhà cung cấp trễ");
            }
            receipt.setDeliveryStatus(DeliveryStatus.LATE);
            receipt.setDeliveryDays((int) lateDays);
        }
        receipt.setStatus(ReceiptStatus.CANCELLED);
        receipt.setCompletedAt(Instant.now(clock));
        receipt.setCompletedBy(actor);
        String cancelNote = "Hủy: " + why;
        receipt.setNote(receipt.getNote() == null ? cancelNote : receipt.getNote() + " - " + cancelNote);
        goodsReceiptRepository.save(receipt);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("code", receipt.getCode());
        detail.put("status", ReceiptStatus.CANCELLED.code());
        detail.put("reason", why);
        if (supplierLate) {
            detail.put("deliveryStatus", DeliveryStatus.LATE.code());
            detail.put("deliveryDays", receipt.getDeliveryDays());
        }
        if (shelfLifeRejected) {
            detail.put("shelfLifeRejected", true);
        }
        auditLogService.record(actorId, "cancel", REF_TYPE, receipt.getId(), detail);
        // Hủy phiếu bù duy nhất thì phần thiếu của phiếu gốc lại chờ Chủ quyết.
        originalOf(receipt).filter(original -> !hasActiveCompensation(original.getId())).ifPresent(original -> {
            original.setShortPending(true);
            goodsReceiptRepository.save(original);
        });
        if (rawReceiptNotifier != null && receipt.getReceiptType() == ReceiptType.RAW) {
            rawReceiptNotifier.cancelled(receipt, why, actor);
        }
        return toResponse(receipt, goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id));
    }

    /** Số vào tồn của một dòng: giao dư quá mức cho phép thì chỉ nhập đúng số đặt, phần dư chờ Chủ quyết. */
    private BigDecimal stockQtyOf(GoodsReceiptLine line, RawReceiptCompleteLineRequest input) {
        return rawReceiptProperties.exceeded(line, input.qtyReceived()) > 0 ? line.getQtyExpected() : input.qtyReceived();
    }

    private static String itemText(RawMaterial material, BigDecimal qty) {
        return material.getName() + " " + plain(qty) + " " + RawReceiptNotifier.unitOf(material);
    }

    /** Phiếu gốc để lập phiếu bù: chỉ Chủ / Admin, và phiếu phải đã nhập kho mà giao thiếu quá mức cho phép. */
    private GoodsReceipt requireShortReceipt(Long id, AppUser actor) {
        if (!RawReceiptNotifier.isOwnerSide(actor)) {
            throw ApiException.forbidden("Chỉ Chủ cửa hàng được lập phiếu cho phần thiếu");
        }
        GoodsReceipt original = goodsReceiptRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu giao thiếu"));
        if (original.getReceiptType() != ReceiptType.RAW
                || original.getStatus() != ReceiptStatus.COMPLETED
                || goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id).stream()
                        .noneMatch(rawReceiptProperties::isShort)) {
            throw ApiException.conflict("Phiếu " + original.getCode() + " không giao thiếu nên không cần lập phiếu bù");
        }
        return original;
    }

    private static boolean canCancelRaw(GoodsReceipt receipt, AppUser actor) {
        if (actor == null) {
            return false;
        }
        if (RawReceiptNotifier.isOwnerSide(actor)) {
            return true;
        }
        return receipt.getReceivedBy() != null
                && actor.getId() != null
                && actor.getId().equals(receipt.getReceivedBy().getId());
    }

    private static void assertPending(GoodsReceipt receipt) {
        if (receipt.getStatus() == ReceiptStatus.COMPLETED) {
            throw ApiException.conflict("Phiếu " + receipt.getCode() + " đã nhập kho");
        }
        if (receipt.getStatus() == ReceiptStatus.CANCELLED) {
            throw ApiException.conflict("Phiếu " + receipt.getCode() + " đã hủy");
        }
    }

    /** Dòng tách lô: mỗi lô phải có số lượng, tổng các lô bằng đúng SL thực nhận của dòng. */
    private static void requireLotsMatchStock(RawReceiptCompleteLineRequest input, BigDecimal stockQty, String name) {
        BigDecimal sum = BigDecimal.ZERO;
        for (RawReceiptLotRequest lot : input.lotsFor(stockQty)) {
            if (lot == null || lot.qty() == null || lot.qty().signum() <= 0) {
                throw ApiException.badRequest("Số lượng từng lô của " + name + " phải lớn hơn 0");
            }
            sum = sum.add(lot.qty());
        }
        if (sum.compareTo(stockQty) != 0) {
            throw ApiException.badRequest("Tổng số lượng các lô của " + name + " (" + plain(sum)
                    + ") phải bằng số vào kho (" + plain(stockQty) + ")");
        }
    }

    /** Lô hải sản, gia vị phải còn đủ số ngày hạn sử dụng tính từ ngày hàng về; lô không ghi HSD thì không xét được. */
    private static void requireEnoughShelfLife(GoodsReceiptLine line, LocalDate expDate, LocalDate deliveredOn) {
        Integer min = line.getMinShelfLifeDays();
        if (min == null || expDate == null) {
            return;
        }
        long left = ChronoUnit.DAYS.between(deliveredOn, expDate);
        if (left < min) {
            throw ApiException.badRequest(line.getRawMaterial().getName() + " còn " + left + " ngày, cần tối thiểu " + min
                    + " ngày. Không nhận lô này.");
        }
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /** Lô không có HSD coi như hết hạn sau cùng (giống thứ tự FEFO). */
    private static boolean expiresBefore(LocalDate candidate, LocalDate current) {
        return candidate != null && (current == null || candidate.isBefore(current));
    }

    /** Mỗi dòng phiếu phải có đúng 1 dòng xác nhận, không thừa, không trùng. */
    private static Map<Long, RawReceiptCompleteLineRequest> indexCompleteLines(
            RawReceiptCompleteRequest request, List<GoodsReceiptLine> lines) {
        if (request == null || request.lines() == null || request.lines().isEmpty()) {
            throw ApiException.badRequest("Phiếu phải có ít nhất một dòng");
        }
        Set<Long> lineIds = lines.stream().map(GoodsReceiptLine::getId).collect(Collectors.toSet());
        Map<Long, RawReceiptCompleteLineRequest> inputs = new HashMap<>();
        for (RawReceiptCompleteLineRequest input : request.lines()) {
            if (input == null || input.lineId() == null || !lineIds.contains(input.lineId())) {
                throw ApiException.badRequest("Dòng không thuộc phiếu này");
            }
            if (input.qtyReceived() == null || input.qtyReceived().signum() < 0) {
                throw ApiException.badRequest("Số lượng thực nhận không được âm");
            }
            if (inputs.put(input.lineId(), input) != null) {
                throw ApiException.badRequest("Dòng phiếu bị lặp");
            }
        }
        for (GoodsReceiptLine line : lines) {
            if (!inputs.containsKey(line.getId())) {
                throw ApiException.badRequest("Thiếu số lượng thực nhận cho " + line.getRawMaterial().getName());
            }
        }
        return inputs;
    }

    /**
     * Nhà cung cấp phải được đánh dấu bán đúng nhóm hàng của mọi nguyên liệu trong phiếu (Hải sản / Khay / Túi /
     * Gia vị). Món không đoán được nhóm thì bỏ qua.
     */
    private static void requireSupplierSells(Supplier supplier, List<RawMaterial> materials) {
        java.util.Set<GoodsGroup> sells = supplier.getGoodsGroups() == null ? java.util.Set.of() : supplier.getGoodsGroups();
        List<String> wrong = new ArrayList<>();
        java.util.Set<GoodsGroup> missing = new java.util.LinkedHashSet<>();
        for (RawMaterial m : materials) {
            String loc = m.getStorageLocation() == null ? null : m.getStorageLocation().getCode();
            GoodsGroup group = GoodsGroup.ofMaterial(m.getName(), loc);
            if (group != null && !sells.contains(group)) {
                wrong.add(m.getName());
                missing.add(group);
            }
        }
        if (!wrong.isEmpty()) {
            String groups = missing.stream().map(GoodsGroup::label).collect(java.util.stream.Collectors.joining(", "));
            throw ApiException.badRequest(supplier.getName() + " chưa được đánh dấu bán " + groups + " ("
                    + String.join(", ", wrong) + "). Vào trang Nhà cung cấp tick thêm nhóm hàng, hoặc chọn nhà cung cấp khác.");
        }
    }

    private List<RawMaterial> validateRawLines(List<RawReceiptLineRequest> lines) {
        if (lines == null || lines.isEmpty()) {
            throw ApiException.badRequest("Phiếu phải có ít nhất một dòng");
        }
        Set<Long> seen = new HashSet<>();
        List<RawMaterial> materials = new ArrayList<>();
        for (RawReceiptLineRequest line : lines) {
            if (line == null || line.rawMaterialId() == null) {
                throw ApiException.badRequest("Nguyên liệu là bắt buộc");
            }
            if (line.qty() == null || line.qty().signum() <= 0) {
                throw ApiException.badRequest("Số lượng dự kiến phải lớn hơn 0");
            }
            if (!seen.add(line.rawMaterialId())) {
                throw ApiException.badRequest("Mỗi nguyên liệu chỉ nhập một dòng trên phiếu");
            }
            RawMaterial material = rawMaterialRepository
                    .findById(line.rawMaterialId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));
            if (!material.isActive()) {
                throw ApiException.conflict(material.getName() + " đã ngừng dùng");
            }
            RawQuantityRules.requireWholeIfPiece(material.getUnit(), line.qty(), material.getName());
            materials.add(material);
        }
        return materials;
    }

    private List<ReceiptItemResponse> receiveFinished(
            GoodsReceipt receipt, List<FinishedReceiptLineRequest> lines, Long actorId) {
        if (lines == null || lines.isEmpty()) {
            throw ApiException.badRequest("Phiếu phải có ít nhất một dòng");
        }
        List<ReceiptItemResponse> items = new ArrayList<>();
        for (FinishedReceiptLineRequest line : lines) {
            if (line.mfgDate() != null && line.expDate().isBefore(line.mfgDate())) {
                throw ApiException.badRequest("HSD không được trước ngày sản xuất");
            }
            ProductVariant variant = productVariantRepository
                    .findWithProductById(line.variantId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy quy cách sản phẩm"));
            locationRepository
                    .findById(line.locationId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy vị trí"));

            Lot lot = resolveLot(variant, line);
            stockService.receiveIn(StockMutation.of(
                    variant.getId(),
                    lot.getId(),
                    line.locationId(),
                    line.qty(),
                    REF_TYPE,
                    receipt.getId(),
                    "Nhập thành phẩm",
                    actorId));
            items.add(new ReceiptItemResponse(
                    variant.getSku() + " · " + lot.getLotCode(), line.qty(), "khay"));
        }
        return items;
    }

    private Lot resolveLot(ProductVariant variant, FinishedReceiptLineRequest line) {
        String lotCode = Strings.trimToNull(line.lotCode());
        if (lotCode == null) {
            lotCode = autoLotCode();
        }
        String finalCode = lotCode;
        return lotRepository
                .findByLotCodeIgnoreCase(finalCode)
                .map(existing -> {
                    if (!existing.getVariant().getId().equals(variant.getId())) {
                        throw ApiException.conflict("Mã lô " + finalCode + " đã thuộc quy cách khác");
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    Lot lot = new Lot();
                    lot.setLotCode(finalCode);
                    lot.setVariant(variant);
                    lot.setMfgDate(line.mfgDate());
                    lot.setExpDate(line.expDate());
                    lot.setReceivedAt(Instant.now(clock));
                    return lotRepository.saveAndFlush(lot);
                });
    }

    private Map<Long, List<GoodsReceiptLine>> rawLinesOf(List<GoodsReceipt> receipts) {
        List<Long> ids = receipts.stream().map(GoodsReceipt::getId).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return goodsReceiptLineRepository.findByReceipt_IdInOrderByLineNoAsc(ids).stream()
                .collect(Collectors.groupingBy(line -> line.getReceipt().getId()));
    }

    private GoodsReceiptResponse toResponse(GoodsReceipt receipt, List<GoodsReceiptLine> rawLines) {
        return toResponse(receipt, rawLines, LocalDate.now(clock.withZone(VN)));
    }

    private GoodsReceiptResponse toResponse(GoodsReceipt receipt, List<GoodsReceiptLine> rawLines, LocalDate today) {
        GoodsReceiptResponse response = toBaseResponse(receipt, rawLines);
        return receipt.getReceiptType() == ReceiptType.RAW
                ? response.withDelivery(deliveryOf(receipt, rawLines, today))
                : response;
    }

    /**
     * Tình trạng giao hàng: kết quả đã chốt (sớm / đúng hẹn / trễ / không giao); phiếu còn chờ thì so ngày hẹn
     * hiện tại với hôm nay (chờ giao / quá hẹn khi trễ hơn số ngày cho phép).
     */
    private ReceiptDeliveryResponse deliveryOf(GoodsReceipt receipt, List<GoodsReceiptLine> lines, LocalDate today) {
        DeliveryStatus status = receipt.getDeliveryStatus();
        if (status == DeliveryStatus.NOT_DELIVERED) {
            // Dữ liệu cũ (trước khi bỏ "không giao"): hủy không còn là kết quả giao hàng.
            status = null;
        }
        Integer days = receipt.getDeliveryDays();
        if (status == null && receipt.getStatus() == ReceiptStatus.PENDING && receipt.getExpectedDate() != null) {
            long diff = ChronoUnit.DAYS.between(today, receipt.getExpectedDate());
            boolean overdue = -diff > appConfigService.rawReceiptMaxLateDays();
            status = overdue ? DeliveryStatus.OVERDUE : DeliveryStatus.WAITING;
            days = (int) (overdue ? -diff : diff);
        }
        boolean completed = receipt.getStatus() == ReceiptStatus.COMPLETED;
        return new ReceiptDeliveryResponse(
                status,
                days,
                receipt.getDueDate(),
                receipt.getDeliveredOn(),
                Boolean.TRUE.equals(receipt.getShelfLifeRejected())
                        || completed && lines.stream().anyMatch(rawReceiptProperties::isShort),
                completed && Boolean.TRUE.equals(receipt.getShortPending()),
                completed && lines.stream().anyMatch(rawReceiptProperties::isOver));
    }

    private GoodsReceiptResponse toBaseResponse(GoodsReceipt receipt, List<GoodsReceiptLine> rawLines) {
        if (receipt.getReceiptType() == ReceiptType.FINISHED) {
            BigDecimal finishedAmount = finishedReceiptAmount(rawLines);
            List<ReceiptItemResponse> ledgerItems = stockLedgerRepository
                    .findByRefTypeAndRefIdWithDetails(REF_TYPE, receipt.getId())
                    .stream()
                    .map(e -> {
                        String sku = e.getVariant().getSku();
                        String lotCode = e.getLot() == null ? "?" : e.getLot().getLotCode();
                        return new ReceiptItemResponse(sku + " · " + lotCode, e.getQtyDelta(), "khay");
                    })
                    .toList();
            if (!ledgerItems.isEmpty()) {
                return GoodsReceiptResponse.from(receipt, ledgerItems, finishedAmount);
            }
            // PN TP pending từ SX: dòng variant + qtyExpected (ReceiptPanel prefill).
            List<GoodsReceiptLine> fgLines = rawLines.stream()
                    .filter(line -> line.getProductVariant() != null)
                    .sorted(Comparator.comparingInt(GoodsReceiptLine::getLineNo))
                    .toList();
            if (!fgLines.isEmpty()) {
                List<ReceiptItemResponse> items = fgLines.stream()
                        .map(line -> new ReceiptItemResponse(
                                line.getProductVariant().getSku(),
                                line.getQtyExpected().doubleValue(),
                                "khay"))
                        .toList();
                return GoodsReceiptResponse.from(receipt, items, finishedAmount);
            }
            return GoodsReceiptResponse.from(receipt, List.of(), finishedAmount);
        }
        List<GoodsReceiptLine> nvlLines = rawLines.stream()
                .filter(line -> line.getRawMaterial() != null)
                .toList();
        if (nvlLines.isEmpty()) {
            // Phiếu NVL cũ (trước dòng 46): dòng chỉ lưu dạng tóm tắt trong ghi chú.
            return GoodsReceiptResponse.from(receipt, parseRawItemsFromNote(receipt.getNote()));
        }
        List<GoodsReceiptLine> sorted = nvlLines.stream()
                .sorted(Comparator.comparingInt(GoodsReceiptLine::getLineNo))
                .toList();
        boolean received = receipt.getStatus() == ReceiptStatus.COMPLETED;
        List<ReceiptItemResponse> items = sorted.stream()
                .map(line -> new ReceiptItemResponse(
                        line.getRawMaterial().getName(),
                        (received && line.getQtyReceived() != null ? line.getQtyReceived() : line.getQtyExpected())
                                .doubleValue(),
                        line.getRawMaterial().getUnit()))
                .toList();
        // Phiếu còn chờ: mức đang cấu hình; đã đóng mà chưa chốt mức riêng (phiếu cũ): mức ban đầu.
        boolean pending = receipt.getStatus() == ReceiptStatus.PENDING;
        QtyTolerance tolerance = pending ? appConfigService.rawReceiptTolerance() : QtyTolerance.DEFAULT;
        MinShelfLife minShelfLife = pending ? appConfigService.rawReceiptMinShelfLife() : MinShelfLife.DEFAULT;
        List<ReceiptLineResponse> lines = sorted.stream()
                .map(line -> ReceiptLineResponse.from(line, tolerance, minShelfLife))
                .toList();
        return GoodsReceiptResponse.from(receipt, items, lines);
    }

    /** Tổng vốn phiếu TP = Σ (SL thực nhận × đơn giá vốn/khay); null nếu chưa nhập hoặc thiếu đơn giá. */
    private static BigDecimal finishedReceiptAmount(List<GoodsReceiptLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        BigDecimal total = null;
        for (GoodsReceiptLine line : lines) {
            if (line.getProductVariant() == null
                    || line.getQtyReceived() == null
                    || line.getUnitPrice() == null) {
                continue;
            }
            BigDecimal lineAmount =
                    line.getQtyReceived().multiply(line.getUnitPrice()).setScale(2, RoundingMode.HALF_UP);
            total = total == null ? lineAmount : total.add(lineAmount);
        }
        return total;
    }

    /**
     * Rebuilds list {@code items} from the note summary written at create time
     * ({@code [userNote — ]name: qty unit; ...}) — chỉ còn dùng cho phiếu NVL tạo trước dòng 46.
     */
    static List<ReceiptItemResponse> parseRawItemsFromNote(String note) {
        String raw = Strings.trimToNull(note);
        if (raw == null) {
            return List.of();
        }
        String summary = raw;
        int sep = raw.lastIndexOf(" — ");
        if (sep >= 0) {
            String after = raw.substring(sep + 3).trim();
            if (!after.isEmpty() && looksLikeRawItemSummary(after)) {
                summary = after;
            }
        }
        if (!looksLikeRawItemSummary(summary)) {
            return List.of();
        }
        List<ReceiptItemResponse> items = new ArrayList<>();
        for (String segment : summary.split(";")) {
            String part = segment.trim();
            if (part.isEmpty()) {
                continue;
            }
            Matcher m = RAW_ITEM_SEGMENT.matcher(part);
            if (!m.matches()) {
                continue;
            }
            items.add(new ReceiptItemResponse(
                    m.group(1).trim(), Double.parseDouble(m.group(2)), m.group(3).trim()));
        }
        return items;
    }

    private static boolean looksLikeRawItemSummary(String text) {
        String first = text.split(";", 2)[0].trim();
        return RAW_ITEM_SEGMENT.matcher(first).matches();
    }

    private String nextPnCode() {
        int next = goodsReceiptRepository
                .findMaxPnCode()
                .map(code -> {
                    String digits = code.replaceAll("\\D+", "");
                    try {
                        return Integer.parseInt(digits) + 1;
                    } catch (NumberFormatException ex) {
                        return 1;
                    }
                })
                .orElse(1);
        return "PN-" + String.format(Locale.ROOT, "%04d", next);
    }

    private String autoLotCode() {
        String day = LocalDate.now(clock.withZone(ZoneOffset.UTC)).format(DateTimeFormatter.BASIC_ISO_DATE);
        for (int i = 1; i <= 99; i++) {
            String candidate = "LOT-" + day.substring(2) + "-" + String.format(Locale.ROOT, "%02d", i);
            if (lotRepository.findByLotCodeIgnoreCase(candidate).isEmpty()) {
                return candidate;
            }
        }
        return "LOT-" + day.substring(2) + "-" + System.currentTimeMillis() % 10000;
    }

    private static ReceiptType parseReceiptType(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return ReceiptType.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Loại phiếu không hợp lệ: " + value);
        }
    }

    private static ReceiptStatus parseStatus(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return ReceiptStatus.fromCode(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Trạng thái phiếu không hợp lệ: " + value);
        }
    }
}
