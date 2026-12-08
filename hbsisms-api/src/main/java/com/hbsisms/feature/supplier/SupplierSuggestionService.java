package com.hbsisms.feature.supplier;

import com.hbsisms.feature.inventory.GoodsReceipt;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Item;
import com.hbsisms.feature.supplier.dto.SupplierSuggestionResponse.Status;
import java.math.BigDecimal;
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
 * Gợi ý nên lấy nguyên liệu từ nhà cung cấp nào, dựa trên lịch sử thật (mọi phiếu đã nhập kho): xếp theo tỷ lệ
 * giao không trễ từ cao xuống thấp, bằng nhau thì giá bình quân rẻ hơn lên trước. Nhà cung cấp mới bán món này
 * ít lần (dưới {@code minReceipts}) xếp cuối, ghi "Chưa đủ dữ liệu".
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
            // Chỉ gợi ý nhà cung cấp đang được đánh dấu bán đúng nhóm hàng của món này (phiếu nhập cũng chặn sai nhóm).
            var material = line.getRawMaterial();
            GoodsGroup group = material == null
                    ? null
                    : GoodsGroup.ofMaterial(
                            material.getName(),
                            material.getStorageLocation() == null ? null : material.getStorageLocation().getCode());
            boolean sellsGroup = group == null
                    || (supplier != null && supplier.getGoodsGroups() != null && supplier.getGoodsGroups().contains(group));
            if (supplier != null && supplier.isActive() && sellsGroup) {
                bySupplier.computeIfAbsent(supplier, k -> new ArrayList<>()).add(line);
            }
        }
        List<Item> items = new ArrayList<>();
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
            BigDecimal avgPrice = SupplierPricing.avgPrice(amount, qty);
            if (avgPrice == null) {
                continue;
            }
            Supplier supplier = entry.getKey();
            Double onTime = insightService.deliveryStats(supplier.getId()).onTimeRate();
            Status status = receipts.size() < properties.minReceipts() || onTime == null ? Status.INSUFFICIENT : Status.RANKED;
            items.add(new Item(
                    supplier.getId(),
                    supplier.getCode(),
                    supplier.getName(),
                    status,
                    receipts.size(),
                    avgPrice,
                    entry.getValue().get(0).getRawMaterial().getUnit(),
                    onTime,
                    last));
        }
        items.sort(Comparator.comparing(Item::status)
                .thenComparing(Item::onTimeRate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Item::avgPrice));
        return new SupplierSuggestionResponse(rawMaterialId, properties.minReceipts(), items);
    }

    private static LocalDate purchasedOn(GoodsReceipt receipt) {
        if (receipt.getDeliveredOn() != null) {
            return receipt.getDeliveredOn();
        }
        return receipt.getReceivedAt() == null ? null : LocalDate.ofInstant(receipt.getReceivedAt(), VN);
    }
}
