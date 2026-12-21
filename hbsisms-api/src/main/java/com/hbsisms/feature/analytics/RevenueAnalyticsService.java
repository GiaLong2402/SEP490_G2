package com.hbsisms.feature.analytics;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.analytics.dto.RevenueAnalyticsResponse;
import com.hbsisms.feature.analytics.dto.RevenueSeriesPointResponse;
import com.hbsisms.feature.analytics.dto.VoidedOrderBreakdown;
import com.hbsisms.feature.analytics.dto.YearlyRevenueResponse;
import com.hbsisms.feature.costing.CostPeriod;
import com.hbsisms.feature.costing.CostPeriodRepository;
import com.hbsisms.feature.costing.CostPeriodStatus;
import com.hbsisms.feature.costing.ProductionOverheadService;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.SalesOrderRepository;

import com.hbsisms.feature.sales.SalesOrderRepository.RevenueBucketRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** COMPLETED-order revenue / COGS / gross & net profit series + period-over-period growth. */
@Service
public class RevenueAnalyticsService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter YEAR = DateTimeFormatter.ofPattern("yyyy");

    private final SalesOrderRepository salesOrderRepository;
    private final ProductionOverheadService productionOverheadService;
    private final CostPeriodRepository costPeriodRepository;
    private final DeliveryRepository deliveryRepository;

    public RevenueAnalyticsService(
            SalesOrderRepository salesOrderRepository,
            ProductionOverheadService productionOverheadService,
            CostPeriodRepository costPeriodRepository,
            DeliveryRepository deliveryRepository) {
        this.salesOrderRepository = salesOrderRepository;
        this.productionOverheadService = productionOverheadService;
        this.costPeriodRepository = costPeriodRepository;
        this.deliveryRepository = deliveryRepository;
    }

    @Transactional(readOnly = true)
    public RevenueAnalyticsResponse revenue(LocalDate fromDate, LocalDate toDate, AnalyticsGroupBy groupBy) {
        if (fromDate == null || toDate == null) {
            throw ApiException.badRequest("fromDate và toDate là bắt buộc");
        }
        if (fromDate.isAfter(toDate)) {
            throw ApiException.badRequest("fromDate không được sau toDate");
        }
        AnalyticsGroupBy bucket = groupBy == null ? AnalyticsGroupBy.DAY : groupBy;

        PeriodTotals current = loadTotals(fromDate, toDate, bucket);

        LocalDate[] previousRange = previousComparableRange(fromDate, toDate);
        LocalDate previousFrom = previousRange[0];
        LocalDate previousTo = previousRange[1];
        PeriodTotals previous = loadTotals(previousFrom, previousTo, bucket);

        return new RevenueAnalyticsResponse(
                fromDate,
                toDate,
                bucket,
                current.revenue(),
                current.cogs(),
                current.profit(),
                marginPct(current.revenue(), current.profit()),
                current.orderCount(),
                current.series(),
                previousFrom,
                previousTo,
                previous.revenue(),
                previous.profit(),
                previous.orderCount(),
                growthPct(current.revenue(), previous.revenue()),
                growthPct(current.profit(), previous.profit()),
                growthPct(current.orderCount(), previous.orderCount()),
                current.overhead(),
                current.netProfit(),
                marginPct(current.revenue(), current.netProfit()),
                previous.overhead(),
                previous.netProfit(),
                growthPct(current.netProfit(), previous.netProfit()),
                current.overheadEmbeddedInCogs(),
                current.retainedFromVoided(),
                current.voidedBreakdown());
    }

    /**
     * Báo cáo năm: 12 tháng theo chu kỳ 25→24 + cùng kỳ năm trước. Mỗi năm chỉ 1 truy vấn doanh thu
     * (gom theo ngày rồi chia vào chu kỳ), chi phí giao hàng thực tế tính riêng từng chu kỳ.
     */
    @Transactional(readOnly = true)
    public YearlyRevenueResponse yearly(int year) {
        if (year < 2000 || year > 2100) {
            throw ApiException.badRequest("Năm không hợp lệ");
        }
        LocalDate today = LocalDate.now(AnalyticsDateSupport.VN);
        List<YearlyRevenueResponse.MonthPoint> months = loadYearMonths(year, today);
        List<YearlyRevenueResponse.MonthPoint> previousMonths = loadYearMonths(year - 1, LocalDate.of(year - 1, 12, 31));

        int elapsed = (int) months.stream().filter(m -> !m.future()).count();
        YearlyRevenueResponse.MonthPoint total = sumMonths(months, elapsed);
        YearlyRevenueResponse.MonthPoint previousTotal = sumMonths(previousMonths, elapsed);

        return new YearlyRevenueResponse(
                year,
                ProductionOverheadService.cycleStart(YearMonth.of(year, 1)),
                ProductionOverheadService.cycleEndInclusive(YearMonth.of(year, 12)),
                months,
                previousMonths,
                total,
                previousTotal,
                elapsed,
                growthPct(total.revenue(), previousTotal.revenue()),
                growthPct(total.profit(), previousTotal.profit()),
                growthPct(total.netProfit(), previousTotal.netProfit()),
                growthPct(total.orderCount(), previousTotal.orderCount()));
    }

    private List<YearlyRevenueResponse.MonthPoint> loadYearMonths(int year, LocalDate today) {
        LocalDate rangeFrom = ProductionOverheadService.cycleStart(YearMonth.of(year, 1));
        LocalDate rangeTo = ProductionOverheadService.cycleEndInclusive(YearMonth.of(year, 12));
        Instant from = AnalyticsDateSupport.startInclusive(rangeFrom);
        Instant toExclusive = AnalyticsDateSupport.endExclusive(rangeTo);

        Map<Integer, BigDecimal[]> sums = new HashMap<>();
        Map<Integer, Long> orders = new HashMap<>();
        for (RevenueBucketRow row : salesOrderRepository.aggregateCompletedRevenue(from, toExclusive, "day")) {
            if (row.getBucketStart() == null) {
                continue;
            }
            LocalDate day = row.getBucketStart().atZone(AnalyticsDateSupport.VN).toLocalDate();
            YearMonth label = ProductionOverheadService.billingLabelFor(day);
            if (label.getYear() != year) {
                continue;
            }
            BigDecimal[] acc = sums.computeIfAbsent(
                    label.getMonthValue(),
                    k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            acc[0] = acc[0].add(nz(row.getRevenue()));
            acc[1] = acc[1].add(nz(row.getCogs()));
            acc[2] = acc[2].add(nz(row.getVoidRetained()));
            orders.merge(label.getMonthValue(), row.getOrderCount(), Long::sum);
        }
        Map<String, BigDecimal> overhead = productionOverheadService.prorateByBucket(
                rangeFrom, rangeTo, day -> ProductionOverheadService.billingLabelFor(day).toString());

        List<YearlyRevenueResponse.MonthPoint> points = new ArrayList<>();
        for (int m = 1; m <= 12; m++) {
            YearMonth label = YearMonth.of(year, m);
            LocalDate mFrom = ProductionOverheadService.cycleStart(label);
            LocalDate mTo = ProductionOverheadService.cycleEndInclusive(label);
            boolean future = mFrom.isAfter(today);
            BigDecimal[] acc = sums.getOrDefault(
                    m, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal oh = future ? BigDecimal.ZERO : nz(overhead.get(label.toString()));
            BigDecimal delivery = future
                    ? BigDecimal.ZERO
                    : nz(deliveryRepository.sumActualCostDeliveredBetween(
                            AnalyticsDateSupport.startInclusive(mFrom), AnalyticsDateSupport.endExclusive(mTo)));
            BigDecimal profit = acc[0].subtract(acc[1]);
            points.add(new YearlyRevenueResponse.MonthPoint(
                    m,
                    mFrom,
                    mTo,
                    future,
                    acc[0],
                    acc[1],
                    profit,
                    oh,
                    profit.subtract(oh).subtract(delivery),
                    orders.getOrDefault(m, 0L),
                    acc[2]));
        }
        return List.copyOf(points);
    }

    /** Tổng {@code count} tháng đầu (tháng 0 = tổng). */
    private static YearlyRevenueResponse.MonthPoint sumMonths(
            List<YearlyRevenueResponse.MonthPoint> months, int count) {
        BigDecimal revenue = BigDecimal.ZERO;
        BigDecimal cogs = BigDecimal.ZERO;
        BigDecimal profit = BigDecimal.ZERO;
        BigDecimal overhead = BigDecimal.ZERO;
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal retained = BigDecimal.ZERO;
        long orders = 0L;
        for (int i = 0; i < Math.min(count, months.size()); i++) {
            YearlyRevenueResponse.MonthPoint p = months.get(i);
            revenue = revenue.add(p.revenue());
            cogs = cogs.add(p.cogs());
            profit = profit.add(p.profit());
            overhead = overhead.add(p.overhead());
            net = net.add(p.netProfit());
            retained = retained.add(p.retainedFromVoided());
            orders += p.orderCount();
        }
        LocalDate from = months.isEmpty() ? null : months.get(0).fromDate();
        LocalDate to = months.isEmpty() ? null : months.get(Math.max(0, Math.min(count, months.size()) - 1)).toDate();
        return new YearlyRevenueResponse.MonthPoint(0, from, to, false, revenue, cogs, profit, overhead, net, orders, retained);
    }

    private PeriodTotals loadTotals(LocalDate fromDate, LocalDate toDate, AnalyticsGroupBy bucket) {
        Instant from = AnalyticsDateSupport.startInclusive(fromDate);
        Instant toExclusive = AnalyticsDateSupport.endExclusive(toDate);
        List<RevenueBucketRow> rows = salesOrderRepository.aggregateCompletedRevenue(
                from, toExclusive, bucket.truncUnit());

        Map<String, BigDecimal> overheadByBucket = new HashMap<>(
                productionOverheadService.prorateByBucket(
                        fromDate, toDate, day -> formatLocal(day, bucket)));
        BigDecimal totalOverhead = productionOverheadService.prorateTotal(fromDate, toDate);
        BigDecimal deliveryCost = nz(deliveryRepository.sumActualCostDeliveredBetween(from, toExclusive));

        Map<String, OrderBucket> byPeriod = new HashMap<>();
        BigDecimal totalRevenue = BigDecimal.ZERO;
        BigDecimal totalCogs = BigDecimal.ZERO;
        long totalOrders = 0L;
        BigDecimal totalVoidRetained = BigDecimal.ZERO;
        VoidedOrderBreakdown voided = VoidedOrderBreakdown.EMPTY;

        for (RevenueBucketRow row : rows) {
            String period = formatPeriod(row.getBucketStart(), bucket);
            BigDecimal revenue = nz(row.getRevenue());
            BigDecimal cogs = nz(row.getCogs());
            long orderCount = row.getOrderCount();
            byPeriod.put(period, new OrderBucket(
                    revenue,
                    cogs,
                    orderCount,
                    nz(row.getVoidRetained()),
                    row.getVoidForfeitCount() + row.getVoidPartialCount()));
            totalRevenue = totalRevenue.add(revenue);
            totalCogs = totalCogs.add(cogs);
            totalOrders += orderCount;
            totalVoidRetained = totalVoidRetained.add(nz(row.getVoidRetained()));
            voided = voided.plus(new VoidedOrderBreakdown(
                    row.getVoidForfeitCount(),
                    nz(row.getVoidForfeitAmount()),
                    row.getVoidPartialCount(),
                    nz(row.getVoidPartialAmount()),
                    row.getVoidFullRefundCount(),
                    nz(row.getVoidCollected())));
        }

        // Đủ mọi bucket trong kỳ, tăng dần theo lịch — ngày/tháng trống vẫn hiện (doanh thu 0).
        List<RevenueSeriesPointResponse> series = new ArrayList<>();
        for (String period : enumeratePeriods(fromDate, toDate, bucket)) {
            OrderBucket order = byPeriod.getOrDefault(period, OrderBucket.EMPTY);
            BigDecimal overhead = nz(overheadByBucket.remove(period));
            BigDecimal profit = order.revenue().subtract(order.cogs());
            BigDecimal netProfit = profit.subtract(overhead);
            series.add(new RevenueSeriesPointResponse(
                    period,
                    order.revenue(),
                    order.cogs(),
                    profit,
                    marginPct(order.revenue(), profit),
                    order.orderCount(),
                    overhead,
                    netProfit,
                    marginPct(order.revenue(), netProfit),
                    order.voidRetained(),
                    order.voidOrderCount()));
        }

        BigDecimal totalProfit = totalRevenue.subtract(totalCogs);
        // Luôn: lãi ròng = gộp − OH kỳ − chi phí giao thực tế (OH không embed vào COGS).
        BigDecimal totalNet = totalProfit.subtract(totalOverhead).subtract(deliveryCost);
        return new PeriodTotals(
                totalRevenue,
                totalCogs,
                totalProfit,
                totalOrders,
                totalOverhead,
                totalNet,
                false,
                totalVoidRetained,
                voided,
                List.copyOf(series));
    }

    /**
     * Chu kỳ báo cáo 25→25 (vd. 25/10→24/11 = Tháng 11): chỉ cần kỳ giá vốn tháng nhãn
     * (tháng của {@code toDate}) CLOSED — không đòi tháng lịch trước đó chỉ vì vài ngày đuôi chu kỳ.
     * Quý / X ngày / tháng lịch: mọi tháng lịch trong khoảng phải CLOSED.
     */
    boolean overheadEmbeddedInCogsForRange(LocalDate fromDate, LocalDate toDate) {
        List<YearMonth> required = costMonthsRequiredClosed(fromDate, toDate);
        if (required.isEmpty()) {
            return false;
        }
        LocalDate fromStart = required.get(0).atDay(1);
        LocalDate toStart = required.get(required.size() - 1).atDay(1);
        List<CostPeriod> periods = costPeriodRepository.findByPeriodStartBetween(fromStart, toStart);
        Set<LocalDate> closedStarts = new HashSet<>();
        for (CostPeriod p : periods) {
            if (p.getStatus() == CostPeriodStatus.CLOSED && p.getPeriodStart() != null) {
                closedStarts.add(p.getPeriodStart());
            }
        }
        for (YearMonth ym : required) {
            if (!closedStarts.contains(ym.atDay(1))) {
                return false;
            }
        }
        return true;
    }

    /** Tháng giá vốn phải CLOSED để coi OH đã nằm trong COGS chốt. */
    static List<YearMonth> costMonthsRequiredClosed(LocalDate fromDate, LocalDate toDate) {
        if (isFullBillingCycle(fromDate, toDate)) {
            // Tháng nhãn = tháng chứa ngày kết thúc chu kỳ (24/11 → Tháng 11).
            return List.of(YearMonth.from(toDate));
        }
        List<YearMonth> months = new ArrayList<>();
        YearMonth start = YearMonth.from(fromDate);
        YearMonth end = YearMonth.from(toDate);
        for (YearMonth ym = start; !ym.isAfter(end); ym = ym.plusMonths(1)) {
            months.add(ym);
        }
        return List.copyOf(months);
    }

    /** Danh sách period liên tục từ {@code from} → {@code to} (đã sort). */
    static List<String> enumeratePeriods(LocalDate from, LocalDate to, AnalyticsGroupBy groupBy) {
        LinkedHashMap<String, Boolean> periods = new LinkedHashMap<>();
        switch (groupBy) {
            case DAY -> {
                for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                    periods.put(formatLocal(day, AnalyticsGroupBy.DAY), Boolean.TRUE);
                }
            }
            case MONTH -> {
                YearMonth start = YearMonth.from(from);
                YearMonth end = YearMonth.from(to);
                for (YearMonth month = start; !month.isAfter(end); month = month.plusMonths(1)) {
                    periods.put(MONTH.format(month.atDay(1)), Boolean.TRUE);
                }
            }
            case YEAR -> {
                for (int year = from.getYear(); year <= to.getYear(); year++) {
                    periods.put(YEAR.format(LocalDate.of(year, 1, 1)), Boolean.TRUE);
                }
            }
        }
        return List.copyOf(periods.keySet());
    }

    private record OrderBucket(
            BigDecimal revenue, BigDecimal cogs, long orderCount, BigDecimal voidRetained, long voidOrderCount) {
        static final OrderBucket EMPTY =
                new OrderBucket(BigDecimal.ZERO, BigDecimal.ZERO, 0L, BigDecimal.ZERO, 0L);
    }

    /**
     * Kỳ so sánh: chu kỳ 25→25 → chu kỳ trước; tháng lịch → tháng trước; quý → quý trước;
     * còn lại → cùng số ngày liền trước.
     */
    static LocalDate[] previousComparableRange(LocalDate fromDate, LocalDate toDate) {
        if (isFullBillingCycle(fromDate, toDate)) {
            LocalDate prevFrom = fromDate.minusMonths(1);
            LocalDate prevTo = toDate.minusMonths(1);
            // Cùng ngày trong tháng (25 → 24); minusMonths giữ day-of-month an toàn cho 25/24.
            return new LocalDate[] {prevFrom, prevTo};
        }
        if (isFullCalendarMonth(fromDate, toDate)) {
            LocalDate prevMonth = fromDate.minusMonths(1);
            return new LocalDate[] {prevMonth.withDayOfMonth(1), prevMonth.withDayOfMonth(prevMonth.lengthOfMonth())};
        }
        if (isFullCalendarQuarter(fromDate, toDate)) {
            LocalDate prevQuarterStart = fromDate.minusMonths(3);
            LocalDate prevQuarterEnd =
                    prevQuarterStart.plusMonths(2).withDayOfMonth(prevQuarterStart.plusMonths(2).lengthOfMonth());
            return new LocalDate[] {prevQuarterStart, prevQuarterEnd};
        }
        long spanDays = ChronoUnit.DAYS.between(fromDate, toDate);
        LocalDate previousTo = fromDate.minusDays(1);
        LocalDate previousFrom = previousTo.minusDays(spanDays);
        return new LocalDate[] {previousFrom, previousTo};
    }

    /** Chu kỳ chốt điện/nước: từ 25 tháng trước đến hết ngày 24 tháng nhãn (inclusive). */
    static boolean isFullBillingCycle(LocalDate from, LocalDate to) {
        if (from.getDayOfMonth() != ProductionOverheadService.BILLING_DAY) {
            return false;
        }
        LocalDate expectedEnd = from.plusMonths(1).withDayOfMonth(ProductionOverheadService.BILLING_DAY - 1);
        return to.equals(expectedEnd);
    }

    static boolean isFullCalendarMonth(LocalDate from, LocalDate to) {
        return from.getDayOfMonth() == 1
                && to.equals(from.withDayOfMonth(from.lengthOfMonth()));
    }

    /** Q1=1–3, Q2=4–6, Q3=7–9, Q4=10–12 — from ngày 1 tháng đầu, to ngày cuối tháng cuối. */
    static boolean isFullCalendarQuarter(LocalDate from, LocalDate to) {
        int startMonth = from.getMonthValue();
        if (startMonth != 1 && startMonth != 4 && startMonth != 7 && startMonth != 10) {
            return false;
        }
        if (from.getDayOfMonth() != 1 || from.getYear() != to.getYear()) {
            return false;
        }
        LocalDate expectedEnd = from.plusMonths(2).withDayOfMonth(from.plusMonths(2).lengthOfMonth());
        return to.equals(expectedEnd);
    }

    static BigDecimal marginPct(BigDecimal revenue, BigDecimal profit) {
        if (revenue == null || revenue.signum() == 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return profit
                .multiply(BigDecimal.valueOf(100))
                .divide(revenue, 2, RoundingMode.HALF_UP);
    }

    /** {@code null} when previous is zero (avoid divide-by-zero). */
    static BigDecimal growthPct(BigDecimal current, BigDecimal previous) {
        if (previous == null || previous.signum() == 0) {
            return null;
        }
        return current
                .subtract(previous)
                .multiply(BigDecimal.valueOf(100))
                .divide(previous, 2, RoundingMode.HALF_UP);
    }

    static BigDecimal growthPct(long current, long previous) {
        if (previous == 0L) {
            return null;
        }
        return growthPct(BigDecimal.valueOf(current), BigDecimal.valueOf(previous));
    }

    static String formatPeriod(Instant bucketStart, AnalyticsGroupBy groupBy) {
        if (bucketStart == null) {
            return "";
        }
        LocalDate local = bucketStart.atZone(AnalyticsDateSupport.VN).toLocalDate();
        return formatLocal(local, groupBy);
    }

    static String formatLocal(LocalDate local, AnalyticsGroupBy groupBy) {
        return switch (groupBy) {
            case DAY -> DAY.format(local);
            case MONTH -> MONTH.format(local);
            case YEAR -> YEAR.format(local);
        };
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private record PeriodTotals(
            BigDecimal revenue,
            BigDecimal cogs,
            BigDecimal profit,
            long orderCount,
            BigDecimal overhead,
            BigDecimal netProfit,
            boolean overheadEmbeddedInCogs,
            BigDecimal retainedFromVoided,
            VoidedOrderBreakdown voidedBreakdown,
            List<RevenueSeriesPointResponse> series) {}
}
