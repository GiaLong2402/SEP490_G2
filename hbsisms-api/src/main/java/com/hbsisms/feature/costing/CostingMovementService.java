package com.hbsisms.feature.costing;

import com.hbsisms.common.exception.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ghi nhận nhập/xuất vào WAC liên hoàn ({@link CostRunningWacService}) luôn;
 * nếu có kỳ OPEN thì mirror sang {@link CostItemBalance} (báo cáo sổ kỳ);
 * luôn ghi {@link CostMovement} (lịch sử hội đồng).
 */
@Service
public class CostingMovementService {

    private static final Logger log = LoggerFactory.getLogger(CostingMovementService.class);
    private static final int MONEY_SCALE = 2;
    private static final int QTY_SCALE = 3;

    private final CostPeriodRepository periodRepository;
    private final CostItemBalanceRepository balanceRepository;
    private final CostRunningWacService runningWacService;
    private final CostMovementRepository movementRepository;
    private final Clock clock;

    public CostingMovementService(
            CostPeriodRepository periodRepository,
            CostItemBalanceRepository balanceRepository,
            CostRunningWacService runningWacService,
            CostMovementRepository movementRepository,
            Clock clock) {
        this.periodRepository = periodRepository;
        this.balanceRepository = balanceRepository;
        this.runningWacService = runningWacService;
        this.movementRepository = movementRepository;
        this.clock = clock;
    }

    /**
     * Cộng nhập vào WAC chạy; mirror kỳ OPEN nếu có; ghi lịch sử.
     */
    @Transactional
    public void recordInbound(
            CostItemType itemType, Long itemId, BigDecimal qty, BigDecimal unitPrice, String refType, Long refId) {
        if (itemId == null || qty == null || qty.signum() <= 0) {
            return;
        }
        runningWacService.applyInbound(itemType, itemId, qty, unitPrice);
        BigDecimal price = unitPrice == null ? BigDecimal.ZERO : unitPrice;
        BigDecimal value = qty.multiply(price).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        Optional<CostPeriod> open = periodRepository.findByStatus(CostPeriodStatus.OPEN);
        appendMovement(
                itemType,
                itemId,
                CostMovementDirection.IN,
                qty,
                price,
                value,
                refType,
                refId,
                open.map(CostPeriod::getId).orElse(null));

        if (open.isEmpty()) {
            log.debug("WAC running ok, no OPEN period to mirror {} #{} ({}/{})", itemType, itemId, refType, refId);
            return;
        }
        CostPeriod period = open.get();
        assertMutable(period);
        CostItemBalance row = getOrCreateForUpdate(period, itemType, itemId);
        row.applyInbound(qty, value);
        balanceRepository.save(row);
    }

    /**
     * Đánh giá lại tồn (giữ SL, đổi WAC) theo ĐG mới; mirror kỳ OPEN nếu có; ghi {@code ADJUST}.
     * Không đụng kỳ CLOSED. Trả về chênh lệch GT (mới − cũ); 0 nếu không còn tồn.
     */
    @Transactional
    public BigDecimal recordRevalue(
            CostItemType itemType, Long itemId, BigDecimal newAvgUnitCost, String refType, Long refId) {
        if (itemId == null || newAvgUnitCost == null || newAvgUnitCost.signum() < 0) {
            return BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        }
        CostRunningBalance before = runningWacService
                .findBalance(itemType, itemId)
                .orElse(CostRunningBalance.empty(itemType, itemId));
        if (before.getQtyOnHand() == null || before.getQtyOnHand().signum() <= 0) {
            return BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal delta = runningWacService.revalueTo(itemType, itemId, newAvgUnitCost);
        Optional<CostPeriod> open = periodRepository.findByStatus(CostPeriodStatus.OPEN);
        appendMovement(
                itemType,
                itemId,
                CostMovementDirection.ADJUST,
                BigDecimal.ZERO.setScale(QTY_SCALE, RoundingMode.HALF_UP),
                newAvgUnitCost.setScale(MONEY_SCALE, RoundingMode.HALF_UP),
                delta,
                refType,
                refId,
                open.map(CostPeriod::getId).orElse(null));

        if (open.isEmpty()) {
            log.debug("WAC revalue ok, no OPEN period to mirror {} #{} ({}/{})", itemType, itemId, refType, refId);
            return delta;
        }
        CostPeriod period = open.get();
        assertMutable(period);
        CostItemBalance row = getOrCreateForUpdate(period, itemType, itemId);
        CostRunningBalance after = runningWacService
                .findBalance(itemType, itemId)
                .orElse(CostRunningBalance.empty(itemType, itemId));
        row.applyRevalueTo(
                after.getInventoryValue() == null ? BigDecimal.ZERO : after.getInventoryValue());
        balanceRepository.save(row);
        return delta;
    }

    /**
     * Cộng xuất theo ĐG WAC chạy; mirror kỳ OPEN nếu có; ghi lịch sử. Không dùng giá lô vật lý.
     */
    @Transactional
    public void recordOutbound(
            CostItemType itemType, Long itemId, BigDecimal qty, String refType, Long refId) {
        if (itemId == null || qty == null || qty.signum() <= 0) {
            return;
        }
        BigDecimal unit = runningWacService.applyOutbound(itemType, itemId, qty);
        BigDecimal value = qty.multiply(unit).setScale(MONEY_SCALE, RoundingMode.HALF_UP);
        Optional<CostPeriod> open = periodRepository.findByStatus(CostPeriodStatus.OPEN);
        appendMovement(
                itemType,
                itemId,
                CostMovementDirection.OUT,
                qty,
                unit,
                value,
                refType,
                refId,
                open.map(CostPeriod::getId).orElse(null));

        if (open.isEmpty()) {
            log.debug("WAC running ok, no OPEN period to mirror {} #{} ({}/{})", itemType, itemId, refType, refId);
            return;
        }
        CostPeriod period = open.get();
        assertMutable(period);
        CostItemBalance row = getOrCreateForUpdate(period, itemType, itemId);
        // Sổ kỳ có thể lệch tồn vật lý (NVL nhập trước khi mở kỳ). Không để closing_qty âm
        // → chk_cost_bal_nonneg → toast "vi phạm ràng buộc" khi xác nhận xuất kho.
        BigDecimal available = row.getClosingQty() == null ? BigDecimal.ZERO : row.getClosingQty();
        if (available.signum() <= 0) {
            log.warn(
                    "Skip period outbound mirror — sổ kỳ hết tồn {} #{} (xuất {}, {}/{})",
                    itemType,
                    itemId,
                    qty,
                    refType,
                    refId);
            return;
        }
        BigDecimal mirrored = qty.min(available);
        if (mirrored.compareTo(qty) < 0) {
            log.warn(
                    "Period balance short for {} #{}: xuất {}, mirror {} ({}/{})",
                    itemType,
                    itemId,
                    qty,
                    mirrored,
                    refType,
                    refId);
        }
        row.applyOutbound(mirrored, unit);
        balanceRepository.save(row);
    }

    private void appendMovement(
            CostItemType itemType,
            Long itemId,
            CostMovementDirection direction,
            BigDecimal qty,
            BigDecimal unitCost,
            BigDecimal value,
            String refType,
            Long refId,
            Long periodId) {
        CostRunningBalance after = runningWacService
                .findBalance(itemType, itemId)
                .orElse(CostRunningBalance.empty(itemType, itemId));
        Instant now = Instant.now(clock);
        CostMovement mov = new CostMovement();
        mov.setMovedAt(now);
        mov.setDocDate(LocalDate.ofInstant(now, clock.getZone()));
        mov.setItemType(itemType);
        mov.setItemId(itemId);
        mov.setDirection(direction);
        mov.setQty(qty.setScale(QTY_SCALE, RoundingMode.HALF_UP));
        mov.setUnitCost(unitCost == null ? BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP) : unitCost);
        mov.setValue(value);
        mov.setAvgAfter(after.getAvgUnitCost());
        mov.setQtyAfter(
                after.getQtyOnHand() == null
                        ? BigDecimal.ZERO.setScale(QTY_SCALE, RoundingMode.HALF_UP)
                        : after.getQtyOnHand());
        mov.setValueAfter(
                after.getInventoryValue() == null
                        ? BigDecimal.ZERO.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
                        : after.getInventoryValue());
        mov.setRefType(refType);
        mov.setRefId(refId);
        mov.setPeriodId(periodId);
        movementRepository.save(mov);
    }

    private CostItemBalance getOrCreateForUpdate(CostPeriod period, CostItemType type, Long itemId) {
        Optional<CostItemBalance> existing =
                balanceRepository.findForUpdate(period.getId(), type, itemId);
        if (existing.isPresent()) {
            return existing.get();
        }
        CostItemBalance created = CostItemBalance.opening(period, type, itemId, BigDecimal.ZERO, BigDecimal.ZERO);
        try {
            balanceRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException race) {
            // Concurrent create cùng (period, item) — đọc lại dòng đã có.
            return balanceRepository
                    .findForUpdate(period.getId(), type, itemId)
                    .orElseThrow(() -> race);
        }
        return balanceRepository
                .findForUpdate(period.getId(), type, itemId)
                .orElse(created);
    }

    private static void assertMutable(CostPeriod period) {
        if (period.getStatus() == CostPeriodStatus.CLOSED) {
            throw ApiException.conflict("Kỳ đã khóa — không sửa phiếu; điều chỉnh ở kỳ sau");
        }
    }
}
