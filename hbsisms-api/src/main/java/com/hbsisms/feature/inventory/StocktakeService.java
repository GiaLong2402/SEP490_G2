package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.inventory.dto.StocktakeCompleteResponse;
import com.hbsisms.feature.inventory.dto.StocktakeCountHistoryResponse;
import com.hbsisms.feature.inventory.dto.StocktakeCountItem;
import com.hbsisms.feature.inventory.dto.StocktakeDetailResponse;
import com.hbsisms.feature.inventory.dto.StocktakeInput;
import com.hbsisms.feature.inventory.dto.StocktakeLineResponse;
import com.hbsisms.feature.inventory.dto.StocktakeListItemResponse;
import com.hbsisms.feature.inventory.dto.StocktakeSaveCountsRequest;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StocktakeService {

    public static final String REF_TYPE = "stocktake";
    /** Số lần Owner được “Yêu cầu kiểm kê lại” trước khi phải Duyệt hoặc Hủy. */
    public static final int MAX_RECOUNT_REQUESTS = 2;

    private static final Sort LIST_SORT = Sort.by(Sort.Direction.DESC, "id");

    private final StocktakeRepository stocktakeRepository;
    private final StocktakeLineRepository stocktakeLineRepository;
    private final StocktakeCountHistoryRepository countHistoryRepository;
    private final StockRepository stockRepository;
    private final LocationRepository locationRepository;
    private final WarehouseRepository warehouseRepository;
    private final ApprovalTaskRepository approvalTaskRepository;
    private final StockService stockService;
    private final UserRepository userRepository;
    private NotificationService notificationService;
    private OwnerNotifier ownerNotifier;

    public StocktakeService(
            StocktakeRepository stocktakeRepository,
            StocktakeLineRepository stocktakeLineRepository,
            StocktakeCountHistoryRepository countHistoryRepository,
            StockRepository stockRepository,
            LocationRepository locationRepository,
            WarehouseRepository warehouseRepository,
            ApprovalTaskRepository approvalTaskRepository,
            StockService stockService,
            UserRepository userRepository) {
        this.stocktakeRepository = stocktakeRepository;
        this.stocktakeLineRepository = stocktakeLineRepository;
        this.countHistoryRepository = countHistoryRepository;
        this.stockRepository = stockRepository;
        this.locationRepository = locationRepository;
        this.warehouseRepository = warehouseRepository;
        this.approvalTaskRepository = approvalTaskRepository;
        this.stockService = stockService;
        this.userRepository = userRepository;
    }

    @Autowired(required = false)
    void setNotificationService(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Autowired
    void setOwnerNotifier(OwnerNotifier ownerNotifier) {
        this.ownerNotifier = ownerNotifier;
    }

    public PageResponse<StocktakeListItemResponse> list(String q, String status, int page, int pageSize) {
        StocktakeStatus statusFilter = parseStatus(status);
        Specification<Stocktake> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (statusFilter != null) {
                predicates.add(cb.equal(root.get("status"), statusFilter));
            }
            String needle = Strings.trimToNull(q);
            if (needle != null) {
                String pattern = "%" + needle.toLowerCase(Locale.ROOT) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("code")), pattern),
                        cb.like(cb.lower(root.get("scope")), pattern)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return PageResponse.from(stocktakeRepository
                .findAll(spec, PageRequests.of(page, pageSize, LIST_SORT))
                .map(this::toListItem));
    }

    public StocktakeDetailResponse get(Long id) {
        Stocktake stocktake = requireWithActors(id);
        return toDetail(stocktake);
    }

    @Transactional
    public StocktakeDetailResponse create(StocktakeInput input, Long actorId) {
        AppUser actor = requireUser(actorId);
        Long warehouseId = input == null ? null : input.warehouseId();
        String zone = Strings.trimToNull(input == null ? null : input.zone());

        List<Location> scoped = locationRepository.findAllWithWarehouse().stream()
                .filter(l -> l.getWarehouse() != null && l.getWarehouse().isActive())
                // Kiểm kê thành phẩm: bỏ khu của kho nguyên liệu.
                .filter(l -> !l.getWarehouse().isRaw())
                .filter(l -> warehouseId == null || warehouseId.equals(l.getWarehouse().getId()))
                .filter(l -> zone == null || zone.equals(l.getZone()))
                .filter(l -> !QuarantineLocationSeeder.isQuarantineZone(l))
                .toList();
        if (scoped.isEmpty()) {
            throw ApiException.conflict(
                    zone == null ? "Chưa có vị trí kho đang dùng" : "Khu vực này không có vị trí trong kho đã chọn");
        }
        Set<Long> locationIds = scoped.stream().map(Location::getId).collect(Collectors.toCollection(HashSet::new));

        List<Stock> stocks = stockRepository.findAllWithDetails().stream()
                .filter(s -> locationIds.contains(s.getLocation().getId()))
                .filter(s -> onHandForStocktake(s) > 0)
                .toList();
        if (stocks.isEmpty()) {
            throw ApiException.conflict("Khu vực này không có hàng để kiểm kê");
        }

        Stocktake stocktake = new Stocktake();
        stocktake.setCode(nextKkCode());
        stocktake.setScope(formatScope(scoped.get(0).getWarehouse(), warehouseId, zone));
        stocktake.setStatus(StocktakeStatus.COUNTING);
        stocktake.setCreatedBy(actor);
        stocktake.setCountedBy(actor);
        stocktake.setStartedAt(Instant.now());
        stocktake.setNote(Strings.trimToNull(input == null ? null : input.note()));
        stocktake = stocktakeRepository.saveAndFlush(stocktake);

        for (Stock stock : stocks) {
            StocktakeLine line = new StocktakeLine();
            line.setVariant(stock.getVariant());
            line.setLot(stock.getLot());
            line.setLocation(stock.getLocation());
            line.setSystemQty(onHandForStocktake(stock));
            line.setCountedQty(null);
            stocktake.addLine(line);
        }
        stocktakeRepository.save(stocktake);
        return toDetail(requireWithActors(stocktake.getId()));
    }

    /** Tồn kiểm kê: khả dụng + đang giữ. */
    private static int onHandForStocktake(Stock stock) {
        return stock.getQtyAvailable() + stock.getQtyHeld();
    }

    private static String formatScope(Warehouse warehouse, Long warehouseId, String zone) {
        String area = zone == null ? "Toàn kho" : zone;
        if (warehouseId == null || warehouse == null) {
            return area;
        }
        String code = Strings.trimToNull(warehouse.getCode());
        return code == null ? area : code + " · " + area;
    }

    @Transactional
    public void saveCounts(Long id, StocktakeSaveCountsRequest request, Long actorId) {
        Stocktake stocktake = requireWithActors(id);
        assertCountingEditable(stocktake);
        AppUser actor = requireUser(actorId);

        Map<Long, StocktakeLine> byId = stocktakeLineRepository.findByStocktake_Id(id).stream()
                .collect(Collectors.toMap(StocktakeLine::getId, l -> l));
        if (request.counts() != null) {
            for (StocktakeCountItem item : request.counts()) {
                StocktakeLine line = byId.get(item.lineId());
                if (line == null) {
                    continue;
                }
                if (item.countedQty() != null && item.countedQty() < 0) {
                    throw ApiException.badRequest("Số đếm không được âm");
                }
                line.setCountedQty(item.countedQty());
            }
        }
        stocktake.setCountedBy(actor);
        stocktakeRepository.save(stocktake);
    }

    @Transactional
    public StocktakeCompleteResponse complete(Long id, Long actorId) {
        Stocktake stocktake = requireWithActors(id);
        assertCountingEditable(stocktake);
        List<StocktakeLine> lines = stocktakeLineRepository.findByStocktake_Id(id);
        if (lines.stream().anyMatch(l -> l.getCountedQty() == null)) {
            throw ApiException.conflict("Còn dòng chưa đếm");
        }
        AppUser actor = requireUser(actorId);

        snapshotRound(stocktake, lines, actor);
        stocktake.setCountedBy(actor);

        List<StocktakeLine> diffs = lines.stream()
                .filter(l -> !Objects.equals(l.getCountedQty(), l.getSystemQty()))
                .toList();
        if (diffs.isEmpty()) {
            markDecided(stocktake, actor, "Khớp — không chênh lệch", StocktakeStatus.DONE);
            stocktakeRepository.save(stocktake);
            return new StocktakeCompleteResponse(false);
        }

        openApproval(stocktake, diffs, actorId);
        stocktake.setStatus(StocktakeStatus.PENDING_APPROVAL);
        stocktakeRepository.save(stocktake);
        return new StocktakeCompleteResponse(true);
    }

    /**
     * Kho bắt đầu vòng đếm lại sau khi Owner yêu cầu (B).
     * Giữ lịch sử vòng trước; xóa số đếm hiện tại và làm mới systemQty.
     */
    @Transactional
    public StocktakeDetailResponse resumeRecount(Long id, Long actorId) {
        Stocktake stocktake = requireWithActors(id);
        if (stocktake.getStatus() != StocktakeStatus.AWAITING_RECOUNT) {
            throw ApiException.conflict("Phiếu không ở trạng thái chờ kiểm kê lại");
        }
        AppUser actor = requireUser(actorId);
        List<StocktakeLine> lines = stocktakeLineRepository.findByStocktake_Id(id);
        for (StocktakeLine line : lines) {
            refreshSystemQty(line);
            line.setCountedQty(null);
        }
        stocktake.setStatus(StocktakeStatus.COUNTING);
        stocktake.setCountedBy(actor);
        stocktakeRepository.save(stocktake);
        return toDetail(requireWithActors(id));
    }

    @Transactional
    public void cancel(Long id, String note, Long actorId) {
        Stocktake stocktake = requireWithActors(id);
        if (stocktake.getStatus() != StocktakeStatus.COUNTING
                && stocktake.getStatus() != StocktakeStatus.AWAITING_RECOUNT) {
            throw ApiException.conflict("Chỉ hủy được phiếu đang đếm hoặc chờ kiểm kê lại");
        }
        if (stocktake.getStatus() == StocktakeStatus.COUNTING && hasPendingApproval(stocktake.getId())) {
            throw ApiException.conflict("Phiếu đang chờ duyệt, không thể hủy từ kho");
        }
        String reason = Strings.trimToNull(note);
        if (reason == null) {
            throw ApiException.badRequest("Lý do hủy là bắt buộc");
        }
        AppUser actor = requireUser(actorId);
        markDecided(stocktake, actor, reason, StocktakeStatus.CANCELLED);
        String stamp = "Hủy phiếu: " + reason;
        String existing = Strings.trimToNull(stocktake.getNote());
        stocktake.setNote(existing == null ? stamp : existing + " · " + stamp);
        stocktakeRepository.save(stocktake);
    }

    /** Còn được yêu cầu kiểm kê lại không (theo recount_count trên phiếu). */
    @Transactional(readOnly = true)
    public boolean canRequestRecount(Long stocktakeId) {
        return stocktakeRepository
                .findById(stocktakeId)
                .map(s -> s.getRecountCount() < MAX_RECOUNT_REQUESTS)
                .orElse(false);
    }

    /**
     * Owner quyết định phiếu chờ duyệt (PENDING_APPROVAL).
     * A Duyệt → chỉnh tồn từng dòng/lô, DONE.
     * B Yêu cầu đếm lại (tối đa {@link #MAX_RECOUNT_REQUESTS}) → AWAITING_RECOUNT + thông báo kho.
     * C Hủy phiếu → CANCELLED, không chỉnh tồn.
     */
    @Transactional
    public void applyApprovalDecision(
            Long stocktakeId, boolean approved, Long actorId, String decisionNote, boolean closeWithoutAdjust) {
        Stocktake stocktake = requireWithActors(stocktakeId);
        // PENDING_APPROVAL = luồng mới; COUNTING + task PENDING = phiếu tạo trước khi thêm status.
        if (stocktake.getStatus() == StocktakeStatus.COUNTING && hasPendingApproval(stocktakeId)) {
            stocktake.setStatus(StocktakeStatus.PENDING_APPROVAL);
        }
        if (stocktake.getStatus() != StocktakeStatus.PENDING_APPROVAL) {
            throw ApiException.conflict("Phiếu kiểm kê không còn chờ duyệt");
        }
        AppUser actor = requireUser(actorId);
        String reason = Strings.trimToNull(decisionNote);

        if (!approved) {
            if (closeWithoutAdjust) {
                if (reason == null) {
                    throw ApiException.badRequest("Lý do hủy phiếu là bắt buộc");
                }
                markDecided(stocktake, actor, reason, StocktakeStatus.CANCELLED);
                String stamp = "Chủ hủy phiếu: " + reason;
                String existing = Strings.trimToNull(stocktake.getNote());
                stocktake.setNote(existing == null ? stamp : existing + " · " + stamp);
                stocktakeRepository.save(stocktake);
                return;
            }
            if (stocktake.getRecountCount() >= MAX_RECOUNT_REQUESTS) {
                throw ApiException.conflict(
                        "Đã yêu cầu kiểm kê lại "
                                + MAX_RECOUNT_REQUESTS
                                + " lần — hãy Duyệt (chỉnh tồn) hoặc Hủy phiếu");
            }
            if (reason == null) {
                throw ApiException.badRequest("Lý do yêu cầu kiểm kê lại là bắt buộc");
            }
            int next = stocktake.getRecountCount() + 1;
            stocktake.setRecountCount(next);
            stocktake.setDecidedBy(actor);
            stocktake.setDecidedAt(Instant.now());
            stocktake.setDecisionNote(reason);
            stocktake.setStatus(StocktakeStatus.AWAITING_RECOUNT);
            String stamp = "Chủ yêu cầu kiểm kê lại (" + next + "/" + MAX_RECOUNT_REQUESTS + "): " + reason;
            String existing = Strings.trimToNull(stocktake.getNote());
            stocktake.setNote(existing == null ? stamp : existing + " · " + stamp);
            stocktakeRepository.save(stocktake);
            notifyWarehouseRecount(stocktake, reason);
            return;
        }

        List<StocktakeLine> lines = stocktakeLineRepository.findByStocktake_Id(stocktakeId);
        for (StocktakeLine line : lines) {
            if (line.getCountedQty() == null) {
                continue;
            }
            int diff = line.getCountedQty() - line.getSystemQty();
            if (diff == 0 || line.getLot() == null || line.getLocation() == null) {
                continue;
            }
            Stock stock = stockRepository
                    .findByVariant_IdAndLot_IdAndLocation_Id(
                            line.getVariant().getId(), line.getLot().getId(), line.getLocation().getId())
                    .orElseThrow(() -> ApiException.notFound("Không tìm thấy dòng tồn để điều chỉnh"));
            stockService.adjustByStockId(
                    stock.getId(),
                    diff,
                    "Điều chỉnh theo kiểm kê " + stocktake.getCode(),
                    actorId);
        }
        markDecided(
                stocktake,
                actor,
                reason != null ? reason : "Duyệt — điều chỉnh tồn theo số đếm",
                StocktakeStatus.DONE);
        stocktakeRepository.save(stocktake);
    }

    private void snapshotRound(Stocktake stocktake, List<StocktakeLine> lines, AppUser actor) {
        int nextRound = countHistoryRepository.findMaxRound(stocktake.getId()) + 1;
        Instant now = Instant.now();
        for (StocktakeLine line : lines) {
            if (line.getCountedQty() == null || line.getId() == null) {
                continue;
            }
            StocktakeCountHistory row = new StocktakeCountHistory();
            row.setStocktake(stocktake);
            row.setRoundNo(nextRound);
            row.setLineId(line.getId());
            row.setSystemQty(line.getSystemQty());
            row.setCountedQty(line.getCountedQty());
            row.setRecordedAt(now);
            row.setRecordedBy(actor);
            countHistoryRepository.save(row);
        }
    }

    private void refreshSystemQty(StocktakeLine line) {
        if (line.getVariant() == null || line.getLot() == null || line.getLocation() == null) {
            return;
        }
        stockRepository
                .findByVariant_IdAndLot_IdAndLocation_Id(
                        line.getVariant().getId(), line.getLot().getId(), line.getLocation().getId())
                .ifPresent(stock -> line.setSystemQty(onHandForStocktake(stock)));
    }

    private void markDecided(Stocktake stocktake, AppUser actor, String note, StocktakeStatus status) {
        stocktake.setDecidedBy(actor);
        stocktake.setDecidedAt(Instant.now());
        stocktake.setDecisionNote(Strings.trimToNull(note));
        stocktake.setStatus(status);
        stocktake.setClosedAt(Instant.now());
    }

    private void notifyWarehouseRecount(Stocktake stocktake, String reason) {
        if (notificationService == null) {
            return;
        }
        String title = "Yêu cầu kiểm kê lại " + stocktake.getCode();
        String body = reason;
        String link = "/stocktakes/" + stocktake.getId();
        Set<Long> seen = new HashSet<>();
        for (AppUser user : userRepository.findByRole_CodeAndActiveTrue(DefaultRoles.WAREHOUSE)) {
            if (user.getId() != null && seen.add(user.getId())) {
                notificationService.notifyUser(user, "stocktake-recount", title, body, link);
            }
        }
        AppUser countedBy = stocktake.getCountedBy();
        if (countedBy != null && countedBy.getId() != null && seen.add(countedBy.getId())) {
            notificationService.notifyUser(countedBy, "stocktake-recount", title, body, link);
        }
        AppUser createdBy = stocktake.getCreatedBy();
        if (createdBy != null && createdBy.getId() != null && seen.add(createdBy.getId())) {
            notificationService.notifyUser(createdBy, "stocktake-recount", title, body, link);
        }
    }

    private void openApproval(Stocktake stocktake, List<StocktakeLine> diffs, Long actorId) {
        approvalTaskRepository
                .findByRefTypeAndRefIdAndStatus(REF_TYPE, stocktake.getId(), ApprovalStatus.PENDING)
                .ifPresent(existing -> {
                    throw ApiException.conflict("Phiếu đã gửi duyệt");
                });

        AppUser requester = requireUser(actorId);
        int diffTotal = diffs.stream().mapToInt(l -> l.getCountedQty() - l.getSystemQty()).sum();
        ApprovalTask task = new ApprovalTask();
        task.setApprovalType(ApprovalType.STOCKTAKE);
        task.setRefType(REF_TYPE);
        task.setRefId(stocktake.getId());
        task.setTitle(stocktake.getCode()
                + ": chênh lệch "
                + diffs.size()
                + " dòng, tổng "
                + diffTotal
                + " khay");
        task.setStatus(ApprovalStatus.PENDING);
        task.setRequestedBy(requester);
        approvalTaskRepository.save(task);
        if (ownerNotifier != null) {
            ownerNotifier.notifyOwners("approval", "Có việc chờ duyệt", task.getTitle(), "/approvals");
        }
    }

    private void assertCountingEditable(Stocktake stocktake) {
        if (stocktake.getStatus() != StocktakeStatus.COUNTING) {
            throw ApiException.conflict("Phiếu không còn ở trạng thái đang đếm");
        }
        if (hasPendingApproval(stocktake.getId())) {
            throw ApiException.conflict("Phiếu đang chờ duyệt, không thể sửa số đếm");
        }
    }

    private boolean hasPendingApproval(Long stocktakeId) {
        return approvalTaskRepository
                .findByRefTypeAndRefIdAndStatus(REF_TYPE, stocktakeId, ApprovalStatus.PENDING)
                .isPresent();
    }

    private boolean isPendingApproval(Stocktake stocktake) {
        if (stocktake.getStatus() == StocktakeStatus.PENDING_APPROVAL) {
            return true;
        }
        // Legacy: phiếu cũ có thể còn COUNTING + task PENDING.
        if (stocktake.getStatus() == StocktakeStatus.COUNTING) {
            return hasPendingApproval(stocktake.getId());
        }
        return false;
    }

    private StocktakeListItemResponse toListItem(Stocktake stocktake) {
        List<StocktakeLine> lines = stocktakeLineRepository.findByStocktake_Id(stocktake.getId());
        return StocktakeListItemResponse.from(stocktake, lines, isPendingApproval(stocktake));
    }

    private StocktakeDetailResponse toDetail(Stocktake stocktake) {
        boolean multiWarehouse = warehouseRepository.count() > 1;
        List<StocktakeLine> lines = stocktakeLineRepository.findDetailedByStocktakeId(stocktake.getId());
        StocktakeListItemResponse header =
                StocktakeListItemResponse.from(stocktake, lines, isPendingApproval(stocktake));
        List<StocktakeLineResponse> lineResponses =
                lines.stream().map(l -> StocktakeLineResponse.from(l, multiWarehouse)).toList();
        List<StocktakeCountHistoryResponse> history = countHistoryRepository
                .findByStocktake_IdOrderByRoundNoAscLineIdAsc(stocktake.getId())
                .stream()
                .map(StocktakeCountHistoryResponse::from)
                .toList();
        return StocktakeDetailResponse.from(header, lineResponses, history);
    }

    private Stocktake requireWithActors(Long id) {
        return stocktakeRepository
                .findWithActorsById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy phiếu kiểm kê"));
    }

    private AppUser requireUser(Long actorId) {
        if (actorId == null) {
            throw ApiException.forbidden("Cần đăng nhập");
        }
        return userRepository
                .findById(actorId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy người dùng"));
    }

    private String nextKkCode() {
        int next = stocktakeRepository
                .findMaxKkCode()
                .map(code -> {
                    try {
                        return Integer.parseInt(code.substring(3));
                    } catch (NumberFormatException | StringIndexOutOfBoundsException ex) {
                        return 0;
                    }
                })
                .orElse(0)
                + 1;
        return "KK-" + String.format("%04d", next);
    }

    private static StocktakeStatus parseStatus(String raw) {
        String value = Strings.trimToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return StocktakeStatus.fromCode(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
