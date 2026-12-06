package com.hbsisms.feature.inventory;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.feature.costing.CostItemType;
import com.hbsisms.feature.costing.CostRunningBalance;
import com.hbsisms.feature.costing.CostRunningWacService;
import com.hbsisms.feature.costing.CostingMovementService;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyRequest;
import com.hbsisms.feature.inventory.dto.PurchasePriceApplyResponse;
import com.hbsisms.feature.inventory.dto.PurchasePriceAsOfResponse;
import com.hbsisms.feature.inventory.dto.PurchasePriceHistoryResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Giá mua NVL theo hiệu lực + revalue WAC tồn mở khi áp giá mới. */
@Service
public class PurchasePriceService {

    private static final int MONEY_SCALE = 2;
    private static final String REF_TYPE = "purchase_price";

    private final RawMaterialRepository rawMaterialRepository;
    private final PurchasePriceHistoryRepository historyRepository;
    private final CostingMovementService costingMovementService;
    private final CostRunningWacService runningWacService;
    private final UserRepository userRepository;

    public PurchasePriceService(
            RawMaterialRepository rawMaterialRepository,
            PurchasePriceHistoryRepository historyRepository,
            CostingMovementService costingMovementService,
            CostRunningWacService runningWacService,
            UserRepository userRepository) {
        this.rawMaterialRepository = rawMaterialRepository;
        this.historyRepository = historyRepository;
        this.costingMovementService = costingMovementService;
        this.runningWacService = runningWacService;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<PurchasePriceHistoryResponse> history(Long rawMaterialId) {
        requireRaw(rawMaterialId);
        return withActorNames(historyRepository.findByRawMaterial_IdOrderByEffectiveFromDescIdDesc(rawMaterialId));
    }

    @Transactional(readOnly = true)
    public PurchasePriceAsOfResponse asOf(Long rawMaterialId, LocalDate date) {
        requireRaw(rawMaterialId);
        LocalDate asOf = date == null ? LocalDate.now() : date;
        Optional<PurchasePriceHistory> hit =
                historyRepository.findCoveringAsOf(rawMaterialId, asOf).stream().findFirst();
        if (hit.isEmpty()) {
            return new PurchasePriceAsOfResponse(rawMaterialId, asOf, null, null, false);
        }
        PurchasePriceHistory row = hit.get();
        return new PurchasePriceAsOfResponse(
                rawMaterialId, asOf, row.getUnitPrice(), row.getId(), true);
    }

    @Transactional
    public PurchasePriceApplyResponse apply(Long rawMaterialId, PurchasePriceApplyRequest request, Long actorId) {
        RawMaterial raw = requireRaw(rawMaterialId);
        if (request.unitPrice() == null || request.unitPrice().signum() <= 0) {
            throw ApiException.badRequest("Đơn giá phải > 0");
        }
        if (request.effectiveFrom() == null) {
            throw ApiException.badRequest("Nhập ngày hiệu lực từ");
        }
        LocalDate from = request.effectiveFrom();
        BigDecimal price = request.unitPrice().setScale(MONEY_SCALE, RoundingMode.HALF_UP);

        Optional<PurchasePriceHistory> open =
                historyRepository.findFirstByRawMaterial_IdAndEffectiveToIsNullOrderByEffectiveFromDesc(
                        rawMaterialId);
        if (open.isPresent()) {
            PurchasePriceHistory prev = open.get();
            if (from.isBefore(prev.getEffectiveFrom())) {
                throw ApiException.badRequest(
                        "Ngày hiệu lực phải từ "
                                + prev.getEffectiveFrom()
                                + " trở đi (không trước phiên bản đang mở)");
            }
            if (price.compareTo(prev.getUnitPrice()) == 0 && from.equals(prev.getEffectiveFrom())) {
                throw ApiException.badRequest("Giá và ngày hiệu lực trùng phiên bản hiện tại");
            }
            LocalDate closeTo = from.minusDays(1);
            if (closeTo.isBefore(prev.getEffectiveFrom())) {
                // Cùng ngày: đóng ngay tại from (phiên bản cũ hết trước khi cái mới bắt đầu cùng ngày)
                closeTo = from;
            }
            prev.setEffectiveTo(closeTo);
            historyRepository.save(prev);
        }

        PurchasePriceHistory row = new PurchasePriceHistory();
        row.setRawMaterial(raw);
        row.setUnitPrice(price);
        row.setEffectiveFrom(from);
        row.setEffectiveTo(null);
        row.setNote(blankToNull(request.note()));
        row.setCreatedByUserId(actorId);
        row = historyRepository.save(row);

        CostRunningBalance before = runningWacService
                .findBalance(CostItemType.RAW_MATERIAL, rawMaterialId)
                .orElse(null);
        BigDecimal qty =
                before == null || before.getQtyOnHand() == null ? BigDecimal.ZERO : before.getQtyOnHand();
        BigDecimal previousAvg = before == null ? null : before.getAvgUnitCost();
        boolean revalued = false;
        BigDecimal valueDelta = BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        BigDecimal newAvg = price;
        if (qty.signum() > 0) {
            valueDelta = costingMovementService.recordRevalue(
                    CostItemType.RAW_MATERIAL, rawMaterialId, price, REF_TYPE, row.getId());
            revalued = true;
            newAvg = runningWacService
                    .currentAvgUnitCost(CostItemType.RAW_MATERIAL, rawMaterialId)
                    .orElse(price);
        }

        String actorName = null;
        if (actorId != null) {
            actorName = userRepository.findById(actorId).map(AppUser::getFullName).orElse(null);
        }
        return new PurchasePriceApplyResponse(
                PurchasePriceHistoryResponse.from(row, actorName),
                revalued,
                qty,
                previousAvg,
                revalued ? newAvg : null,
                valueDelta);
    }

    private RawMaterial requireRaw(Long id) {
        return rawMaterialRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy nguyên liệu"));
    }

    private List<PurchasePriceHistoryResponse> withActorNames(List<PurchasePriceHistory> rows) {
        Set<Long> userIds = new HashSet<>();
        for (PurchasePriceHistory row : rows) {
            if (row.getCreatedByUserId() != null) {
                userIds.add(row.getCreatedByUserId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!userIds.isEmpty()) {
            for (AppUser user : userRepository.findAllById(userIds)) {
                names.put(user.getId(), user.getFullName());
            }
        }
        return rows.stream()
                .map(row -> PurchasePriceHistoryResponse.from(
                        row, row.getCreatedByUserId() == null ? null : names.get(row.getCreatedByUserId())))
                .toList();
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
