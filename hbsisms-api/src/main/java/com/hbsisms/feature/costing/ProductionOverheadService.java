package com.hbsisms.feature.costing;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.costing.dto.ProductionOverheadLineRequest;
import com.hbsisms.feature.costing.dto.ProductionOverheadMonthResponse;
import com.hbsisms.feature.costing.dto.UpsertProductionOverheadRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductionOverheadService {

    private static final DateTimeFormatter YM = DateTimeFormatter.ofPattern("yyyy-MM");
    /** Ngày chốt điện/nước trong chu kỳ. */
    public static final int BILLING_DAY = 25;

    private final ProductionOverheadMonthRepository monthRepository;
    private final CostPeriodRepository periodRepository;

    public ProductionOverheadService(
            ProductionOverheadMonthRepository monthRepository, CostPeriodRepository periodRepository) {
        this.monthRepository = monthRepository;
        this.periodRepository = periodRepository;
    }

    @Transactional(readOnly = true)
    public List<ProductionOverheadMonthResponse> list() {
        Set<String> closedYm = closedCostPeriodYearMonths();
        return monthRepository.findAllWithLines().stream()
                .sorted((a, b) -> b.getYearMonth().compareTo(a.getYearMonth()))
                .map(m -> ProductionOverheadMonthResponse.summary(m, closedYm.contains(m.getYearMonth())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductionOverheadMonthResponse get(String yearMonth) {
        String ym = normalizeYearMonth(yearMonth);
        ProductionOverheadMonth month = requireWithLines(ym);
        return ProductionOverheadMonthResponse.detail(month, isCostPeriodClosed(ym));
    }

    @Transactional
    public ProductionOverheadMonthResponse upsert(String yearMonth, UpsertProductionOverheadRequest request) {
        String ym = normalizeYearMonth(yearMonth);
        assertNotFutureMonth(ym);
        assertCostPeriodAllowsEdit(ym);
        if (request.lines() == null) {
            throw ApiException.badRequest("Danh sách chi phí là bắt buộc");
        }
        ProductionOverheadMonth month =
                monthRepository.findWithLinesByYearMonth(ym).orElseGet(ProductionOverheadMonth::new);
        month.setYearMonth(ym);
        month.setNote(blankToNull(request.note()));

        List<ProductionOverheadLine> next = new ArrayList<>(request.lines().size());
        for (ProductionOverheadLineRequest lineReq : request.lines()) {
            ProductionOverheadLine line = new ProductionOverheadLine();
            line.setCategory(lineReq.category());
            line.setAmount(lineReq.amount().setScale(2, RoundingMode.HALF_UP));
            line.setDescription(blankToNull(lineReq.description()));
            next.add(line);
        }
        month.replaceLines(next);
        return ProductionOverheadMonthResponse.detail(monthRepository.save(month), false);
    }

    @Transactional
    public void delete(String yearMonth) {
        String ym = normalizeYearMonth(yearMonth);
        assertCostPeriodAllowsEdit(ym);
        ProductionOverheadMonth month = monthRepository
                .findByYearMonth(ym)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy chi phí tháng " + ym));
        monthRepository.delete(month);
    }

    private void assertCostPeriodAllowsEdit(String ym) {
        if (isCostPeriodClosed(ym)) {
            throw ApiException.conflict(
                    "Kỳ giá vốn "
                            + ym
                            + " đã khóa sổ — mở lại kỳ trên Giá vốn theo kỳ trước khi sửa/xóa chi phí SX");
        }
    }

    private boolean isCostPeriodClosed(String ym) {
        LocalDate periodStart = YearMonth.parse(ym, YM).atDay(1);
        return periodRepository
                .findByPeriodStart(periodStart)
                .map(p -> p.getStatus() == CostPeriodStatus.CLOSED)
                .orElse(false);
    }

    private Set<String> closedCostPeriodYearMonths() {
        return periodRepository.findAllByOrderByPeriodStartDesc().stream()
                .filter(p -> p.getStatus() == CostPeriodStatus.CLOSED)
                .map(p -> YearMonth.from(p.getPeriodStart()).toString())
                .collect(Collectors.toCollection(HashSet::new));
    }

    /**
     * Nhãn tháng M (yyyy-MM): chu kỳ chốt điện/nước {@code [25 tháng M-1, 25 tháng M)}.
     */
    public static LocalDate cycleStart(YearMonth label) {
        return label.minusMonths(1).atDay(BILLING_DAY);
    }

    /** Ngày kết thúc exclusive của chu kỳ. */
    public static LocalDate cycleEndExclusive(YearMonth label) {
        return label.atDay(BILLING_DAY);
    }

    /** Ngày cuối inclusive trong chu kỳ. */
    public static LocalDate cycleEndInclusive(YearMonth label) {
        return cycleEndExclusive(label).minusDays(1);
    }

    public static long cycleLengthDays(YearMonth label) {
        return ChronoUnit.DAYS.between(cycleStart(label), cycleEndExclusive(label));
    }

    /**
     * Ngày D thuộc nhãn tháng nào: từ ngày 25 trở đi thuộc tháng kế; trước 25 thuộc tháng đang đứng.
     */
    public static YearMonth billingLabelFor(LocalDate day) {
        if (day.getDayOfMonth() >= BILLING_DAY) {
            return YearMonth.from(day).plusMonths(1);
        }
        return YearMonth.from(day);
    }

    /**
     * Tổng chi phí SX trong khoảng ngày: mỗi ngày lấy phần bằng nhau của chu kỳ 25→25 chứa nó.
     */
    @Transactional(readOnly = true)
    public BigDecimal prorateTotal(LocalDate fromDate, LocalDate toDate) {
        if (fromDate == null || toDate == null || fromDate.isAfter(toDate)) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        Map<String, BigDecimal> byMonth = loadMonthTotalsOverlapping(fromDate, toDate);
        BigDecimal total = BigDecimal.ZERO;
        LocalDate day = fromDate;
        while (!day.isAfter(toDate)) {
            total = total.add(dayShare(day, byMonth));
            day = day.plusDays(1);
        }
        return total.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Phân bổ overhead vào bucket series theo từng ngày (chu kỳ 25→25).
     */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> prorateByBucket(
            LocalDate fromDate, LocalDate toDate, java.util.function.Function<LocalDate, String> bucketKey) {
        Map<String, BigDecimal> result = new HashMap<>();
        if (fromDate == null || toDate == null || fromDate.isAfter(toDate)) {
            return result;
        }
        Map<String, BigDecimal> byMonth = loadMonthTotalsOverlapping(fromDate, toDate);
        LocalDate day = fromDate;
        while (!day.isAfter(toDate)) {
            BigDecimal share = dayShare(day, byMonth);
            if (share.signum() != 0) {
                result.merge(bucketKey.apply(day), share, BigDecimal::add);
            }
            day = day.plusDays(1);
        }
        result.replaceAll((k, v) -> v.setScale(2, RoundingMode.HALF_UP));
        return result;
    }

    private static BigDecimal dayShare(LocalDate day, Map<String, BigDecimal> byMonth) {
        YearMonth label = billingLabelFor(day);
        BigDecimal monthTotal = byMonth.getOrDefault(label.toString(), BigDecimal.ZERO);
        if (monthTotal.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        long len = cycleLengthDays(label);
        if (len <= 0) {
            return BigDecimal.ZERO;
        }
        return monthTotal.divide(BigDecimal.valueOf(len), 6, RoundingMode.HALF_UP);
    }

    private Map<String, BigDecimal> loadMonthTotalsOverlapping(LocalDate fromDate, LocalDate toDate) {
        // Chu kỳ có thể lệch ±1 tháng so với lịch.
        String fromYm = YearMonth.from(fromDate).minusMonths(1).toString();
        String toYm = YearMonth.from(toDate).plusMonths(1).toString();
        Map<String, BigDecimal> byMonth = new HashMap<>();
        for (ProductionOverheadMonth month : monthRepository.findWithLinesBetween(fromYm, toYm)) {
            BigDecimal sum = BigDecimal.ZERO;
            for (ProductionOverheadLine line : month.getLines()) {
                if (line.getAmount() != null) {
                    sum = sum.add(line.getAmount());
                }
            }
            byMonth.put(month.getYearMonth(), sum);
        }
        return byMonth;
    }

    private ProductionOverheadMonth requireWithLines(String yearMonth) {
        return monthRepository
                .findWithLinesByYearMonth(yearMonth)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy chi phí tháng " + yearMonth));
    }

    static String normalizeYearMonth(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.badRequest("yearMonth là bắt buộc (yyyy-MM)");
        }
        try {
            return YearMonth.parse(raw.trim(), YM).toString();
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest("yearMonth không hợp lệ (yyyy-MM)");
        }
    }

    /** Cho lưu tới tháng hiện tại; chặn tháng tương lai (TZ VN). */
    static void assertNotFutureMonth(String yearMonth) {
        YearMonth parsed = YearMonth.parse(yearMonth, YM);
        YearMonth current = YearMonth.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
        if (parsed.isAfter(current)) {
            throw ApiException.badRequest("Không chọn tháng trong tương lai");
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
