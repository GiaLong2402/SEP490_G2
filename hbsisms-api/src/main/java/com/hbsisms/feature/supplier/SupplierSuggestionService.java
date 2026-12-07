package com.hbsisms.feature.supplier;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Item;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Status;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gợi ý nên lấy nguyên liệu từ nhà cung cấp nào, dựa trên lịch sử thật (mọi phiếu đã nhập kho):
 * điểm = trọng số đúng hẹn × tỷ lệ giao không trễ + trọng số giá × (giá rẻ nhất / giá NCC)
 * + trọng số giao đủ × tỷ lệ giao đủ số lượng.
 */
@Service
@Transactional(readOnly = true)
public class SupplierSuggestionService {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final SupplierRepository supplierRepository;
    private final SupplierInsightService insightService;
    private final SupplierSuggestionProperties properties;

    public SupplierSuggestionService(
            SupplierRepository supplierRepository,
            SupplierInsightService insightService,
            SupplierSuggestionProperties properties) {
        this.supplierRepository = supplierRepository;
        this.insightService = insightService;
        this.properties = properties;
    }

    public SupplierSuggestionResponse suggest(Long rawMaterialId) {
        Map<Supplier, List<GoodsReceiptLine>> bySupplier = new LinkedHashMap<>();
        for (GoodsReceiptLine line : supplierRepository.purchasedLinesOfMaterial(rawMaterialId)) {
            Supplier supplier = line.getReceipt().getSupplier();
            if (supplier != null && supplier.isActive()) {
                bySupplier.computeIfAbsent(supplier, k -> new ArrayList<>()).add(line);
            }
        }
        record Candidate(Supplier supplier, long receipts, BigDecimal avgPrice, String unit, LocalDate last) {}
        List<Candidate> candidates = new ArrayList<>();
        for (Map.Entry<Supplier, List<GoodsReceiptLine>> entry : bySupplier.entrySet()) {
            BigDecimal qty = BigDecimal.ZERO;
            BigDecimal amount = BigDecimal.ZERO;
            Set<Long> receipts = new HashSet<>();
            LocalDate last = null;
            for (GoodsReceiptLine line : entry.getValue()) {
                qty = qty.add(line.getQtyReceived());
                amount = amount.add(line.getQtyReceived().multiply(line.getUnitPrice()));
                receipts.add(line.getReceipt().getId());
                LocalDate day = purchasedOn(line.getReceipt());
                last = last == null || (day != null && day.isAfter(last)) ? day : last;
            }
            if (qty.signum() <= 0) {
                continue;
            }
            candidates.add(new Candidate(
                    entry.getKey(),
                    receipts.size(),
                    amount.divide(qty, 0, RoundingMode.HALF_UP),
                    entry.getValue().get(0).getRawMaterial().getUnit(),
                    last));
        }
        BigDecimal cheapest = candidates.stream().map(Candidate::avgPrice).min(Comparator.naturalOrder()).orElse(null);

        List<Item> items = new ArrayList<>();
        for (Candidate c : candidates) {
            Long id = c.supplier().getId();
            Double onTime = insightService.deliveryStats(id).onTimeRate();
            Double fill = insightService.fillRate(id);
            double priceRatio = c.avgPrice().signum() > 0 && cheapest != null
                    ? cheapest.divide(c.avgPrice(), 6, RoundingMode.HALF_UP).doubleValue()
                    : 1;
            double vsCheapest = cheapest != null && cheapest.signum() > 0
                    ? c.avgPrice().subtract(cheapest).divide(cheapest, 6, RoundingMode.HALF_UP).doubleValue()
                    : 0;
            Status status;
            Double score = null;
            if (c.receipts() < properties.minReceipts() || onTime == null) {
                status = Status.INSUFFICIENT;
            } else {
                status = onTime < properties.lateThreshold() ? Status.OFTEN_LATE : Status.RANKED;
                double raw = properties.onTimeWeight() * onTime
                        + properties.priceWeight() * priceRatio
                        + properties.fillWeight() * (fill == null ? 1 : fill);
                score = Math.round(raw * 10) / 10.0;
            }
            items.add(new Item(
                    id,
                    c.supplier().getCode(),
                    c.supplier().getName(),
                    status,
                    score,
                    c.receipts(),
                    c.avgPrice(),
                    c.unit(),
                    vsCheapest,
                    onTime,
                    fill,
                    c.last()));
        }
        items.sort(Comparator.comparing(Item::status)
                .thenComparing(Item::score, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Item::avgPrice));
        return new SupplierSuggestionResponse(
                rawMaterialId,
                properties.onTimeWeight(),
                properties.priceWeight(),
                properties.fillWeight(),
                properties.minReceipts(),
                properties.lateThreshold(),
                items);
    }

    private static LocalDate purchasedOn(GoodsReceipt receipt) {
        if (receipt.getDeliveredOn() != null) {
            return receipt.getDeliveredOn();
        }
        return receipt.getReceivedAt() == null ? null : LocalDate.ofInstant(receipt.getReceivedAt(), VN);
    }
}
