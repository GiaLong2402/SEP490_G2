package com.hbsisms.feature.supplier;

import com.hbsisms.feature.inventory.DeliveryStatus;
import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.ReceiptStatus;
import com.hbsisms.feature.inventory.RawMaterial;
import com.hbsisms.feature.inventory.RawReceiptProperties;
import com.hbsisms.feature.supplier.dto.SupplierPriceResponse;
import com.hbsisms.feature.supplier.dto.SupplierResponse;
import com.hbsisms.feature.supplier.dto.SupplierSummaryResponse;
import com.hbsisms.feature.supplier.dto.SupplierSummaryResponse.DeliveryStats;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Trang chi tiết nhà cung cấp: lịch sử mua bán với cửa hàng, độ tin cậy giao hàng (sớm / đúng hẹn / trễ /
 * trễ) và giá mua từng nguyên liệu.
 */
@Service
@Transactional(readOnly = true)
public class SupplierInsightService {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final SupplierRepository supplierRepository;
    private final SupplierService supplierService;
    private final RawReceiptProperties rawReceiptProperties;
    private final AppConfigService appConfigService;
    private final Clock clock;

    public SupplierInsightService(
            SupplierRepository supplierRepository,
            SupplierService supplierService,
            RawReceiptProperties rawReceiptProperties,
            AppConfigService appConfigService,
            Clock clock) {
        this.supplierRepository = supplierRepository;
        this.supplierService = supplierService;
        this.rawReceiptProperties = rawReceiptProperties;
        this.appConfigService = appConfigService;
        this.clock = clock;
    }

    public SupplierSummaryResponse summary(Long id) {
        SupplierResponse supplier = supplierService.get(id);
        long completed = 0;
        long pending = 0;
        long cancelled = 0;
        Instant first = null;
        Instant last = null;
        for (Object[] row : supplierRepository.receiptStatusStats(id)) {
            ReceiptStatus status = row[0] == null ? ReceiptStatus.COMPLETED : (ReceiptStatus) row[0];
            long count = ((Number) row[1]).longValue();
            switch (status) {
                case COMPLETED -> completed += count;
                case PENDING -> pending += count;
                case CANCELLED -> cancelled += count;
            }
            if (status == ReceiptStatus.CANCELLED) {
                continue;
            }
            Instant min = (Instant) row[2];
            Instant max = (Instant) row[3];
            first = min != null && (first == null || min.isBefore(first)) ? min : first;
            last = max != null && (last == null || max.isAfter(last)) ? max : last;
        }
        long overdue = supplierRepository.countOverdue(
                id, LocalDate.now(clock.withZone(VN)).minusDays(appConfigService.rawReceiptMaxLateDays()));
        return new SupplierSummaryResponse(
                supplier,
                completed + pending,
                completed,
                pending,
                overdue,
                cancelled,
                supplierRepository.totalPurchased(id),
                first,
                last,
                deliveryStats(id));
    }

    /** Giá mua từng nguyên liệu, xếp theo lần mua gần nhất trước. */
    public List<SupplierPriceResponse> prices(Long id) {
        supplierService.get(id);
        Map<Long, List<GoodsReceiptLine>> byMaterial = new LinkedHashMap<>();
        for (GoodsReceiptLine line : supplierRepository.purchasedLines(id)) {
            byMaterial.computeIfAbsent(line.getRawMaterial().getId(), k -> new ArrayList<>()).add(line);
        }
        List<SupplierPriceResponse> result = new ArrayList<>();
        Comparator<GoodsReceiptLine> newestFirst = Comparator
                .comparing((GoodsReceiptLine line) -> purchasedOn(line.getReceipt()), Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(line -> line.getReceipt().getId(), Comparator.reverseOrder());
        for (List<GoodsReceiptLine> lines : byMaterial.values()) {
            // Lần mua gần nhất theo ngày hàng về (không theo ngày lập phiếu).
            lines.sort(newestFirst);
            GoodsReceiptLine latest = lines.get(0);
            RawMaterial material = latest.getRawMaterial();
            BigDecimal totalQty = BigDecimal.ZERO;
            BigDecimal totalAmount = BigDecimal.ZERO;
            BigDecimal min = null;
            BigDecimal max = null;
            for (GoodsReceiptLine line : lines) {
                totalQty = totalQty.add(line.getQtyReceived());
                totalAmount = totalAmount.add(line.getAmount());
                min = min == null || line.getUnitPrice().compareTo(min) < 0 ? line.getUnitPrice() : min;
                max = max == null || line.getUnitPrice().compareTo(max) > 0 ? line.getUnitPrice() : max;
            }
            BigDecimal avg = SupplierPricing.avgPrice(totalAmount, totalQty);
            result.add(new SupplierPriceResponse(
                    material.getId(),
                    material.getCode(),
                    material.getName(),
                    material.getUnit(),
                    lines.size(),
                    totalQty,
                    totalAmount,
                    latest.getUnitPrice(),
                    purchasedOn(latest.getReceipt()),
                    latest.getReceipt().getCode(),
                    min,
                    max,
                    avg,
                    lines.size() > 1 ? lines.get(1).getUnitPrice() : null,
                    lines.stream()
                            .map(line -> new SupplierPriceResponse.Purchase(
                                    line.getReceipt().getId(),
                                    line.getReceipt().getCode(),
                                    purchasedOn(line.getReceipt()),
                                    line.getQtyReceived(),
                                    line.getUnitPrice(),
                                    line.getAmount()))
                            .toList()));
        }
        result.sort(Comparator.comparing(SupplierPriceResponse::lastPurchasedOn, Comparator.nullsLast(Comparator.reverseOrder())));
        return result;
    }

    /** Thống kê giao hàng của một nhà cung cấp (cũng dùng cho gợi ý nhà cung cấp). */
    DeliveryStats deliveryStats(Long id) {
        Map<DeliveryStatus, long[]> counts = new EnumMap<>(DeliveryStatus.class);
        for (Object[] row : supplierRepository.deliveryStats(id)) {
            counts.put((DeliveryStatus) row[0], new long[] {((Number) row[1]).longValue(), ((Number) row[2]).longValue()});
        }
        long early = count(counts, DeliveryStatus.EARLY);
        long onTime = count(counts, DeliveryStatus.ON_TIME);
        long late = count(counts, DeliveryStatus.LATE);
        // Phiếu hủy vì lý do của cửa hàng không có kết quả giao hàng; hủy vì nhà cung cấp trễ đã ghi là LATE.
        long judged = early + onTime + late;
        long lateDays = counts.containsKey(DeliveryStatus.LATE) ? counts.get(DeliveryStatus.LATE)[1] : 0;
        List<GoodsReceiptLine> lines = supplierRepository.completedRawLines(id);
        long rejected = supplierRepository.countShelfLifeRejected(id);
        return new DeliveryStats(
                judged,
                early,
                onTime,
                late,
                countReceipts(lines, rawReceiptProperties::isShort) + rejected,
                countReceipts(lines, rawReceiptProperties::isOver),
                judged == 0 ? null : (double) (early + onTime) / judged,
                late == 0 ? null : (double) lateDays / late,
                fillRate(lines, rejected),
                supplierRepository.countCompletedWithoutDueDate(id));
    }

    /**
     * Tỷ lệ giao đủ số lượng: mỗi phiếu đã nhập = trung bình (thực nhận / số đặt, tối đa 100%) các món trên phiếu
     * (tính theo từng món để không cộng lẫn kg với con), rồi lấy trung bình các phiếu. Phiếu
     * hủy vì hàng không đạt hạn dùng tính là 0%. Trống khi chưa có phiếu nào.
     */
    private static Double fillRate(List<GoodsReceiptLine> completedLines, long rejected) {
        Map<Long, List<GoodsReceiptLine>> byReceipt = new LinkedHashMap<>();
        for (GoodsReceiptLine line : completedLines) {
            byReceipt.computeIfAbsent(line.getReceipt().getId(), k -> new ArrayList<>()).add(line);
        }
        if (byReceipt.isEmpty() && rejected == 0) {
            return null;
        }
        double sum = 0;
        for (List<GoodsReceiptLine> lines : byReceipt.values()) {
            double receipt = 0;
            for (GoodsReceiptLine line : lines) {
                double ratio = line.getQtyReceived().doubleValue() / line.getQtyExpected().doubleValue();
                receipt += Math.min(1, Math.max(0, ratio));
            }
            sum += receipt / lines.size();
        }
        return sum / (byReceipt.size() + rejected);
    }

    /** Số phiếu có ít nhất một món thỏa điều kiện. */
    private static long countReceipts(List<GoodsReceiptLine> lines, Predicate<GoodsReceiptLine> condition) {
        return lines.stream().filter(condition).map(line -> line.getReceipt().getId()).distinct().count();
    }

    private static long count(Map<DeliveryStatus, long[]> counts, DeliveryStatus status) {
        long[] value = counts.get(status);
        return value == null ? 0 : value[0];
    }

    /** Ngày mua: ngày hàng về nếu có, ngược lại ngày nhập kho (giờ VN). */
    private static LocalDate purchasedOn(GoodsReceipt receipt) {
        if (receipt.getDeliveredOn() != null) {
            return receipt.getDeliveredOn();
        }
        return receipt.getReceivedAt() == null ? null : LocalDate.ofInstant(receipt.getReceivedAt(), VN);
    }
}
