package com.hbsisms.feature.inventory;

import com.hbsisms.feature.supplier.GoodsGroup;
import java.math.BigDecimal;

/**
 * Mức lệch số lượng cho phép (%) khi nhập kho nguyên liệu, theo từng {@link GoodsGroup}. Admin chỉnh ở màn
 * Cấu hình; mỗi phiếu giữ mức lúc nó được nhập ({@link GoodsReceiptLine#getQtyTolerancePercent()}).
 */
public record QtyTolerance(int cold, int spice, int tray, int bag) {

    /** Mức ban đầu của màn Cấu hình; phiếu nhập trước khi có màn này cũng tính theo mức này. */
    public static final QtyTolerance DEFAULT = new QtyTolerance(2, 1, 0, 0);

    /**
     * Mức của một nguyên liệu. Món không đoán được nhóm: đồ đếm cái (màng bọc…) tính như khay, đồ cân đong tính như
     * gia vị.
     */
    public BigDecimal percentFor(RawMaterial material) {
        GoodsGroup group = groupOf(material);
        if (group == null) {
            return BigDecimal.valueOf(RawQuantityRules.isContinuousUnit(material.getUnit()) ? spice : tray);
        }
        return BigDecimal.valueOf(switch (group) {
            case COLD -> cold;
            case SPICE -> spice;
            case TRAY -> tray;
            case BAG -> bag;
        });
    }

    static GoodsGroup groupOf(RawMaterial material) {
        return GoodsGroup.ofMaterial(
                material.getName(),
                material.getStorageLocation() == null ? null : material.getStorageLocation().getCode());
    }
}
