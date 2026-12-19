package com.hbsisms.feature.inventory;

import com.hbsisms.feature.supplier.GoodsGroup;

/**
 * Số ngày hạn sử dụng tối thiểu phải còn lúc hàng về, theo từng {@link GoodsGroup}. Admin chỉnh ở màn Cấu hình; mỗi
 * phiếu giữ mức lúc nó được nhập ({@link GoodsReceiptLine#getMinShelfLifeDays()}).
 */
public record MinShelfLife(int cold, int spice) {

    /** Mức ban đầu của màn Cấu hình; phiếu nhập trước khi có quy định này cũng so theo mức này. */
    public static final MinShelfLife DEFAULT = new MinShelfLife(5, 30);

    /** Mức của một nguyên liệu; null = không xét (khay, túi, món không đoán được nhóm). */
    public Integer daysFor(RawMaterial material) {
        GoodsGroup group = QtyTolerance.groupOf(material);
        if (group == GoodsGroup.COLD) {
            return cold;
        }
        return group == GoodsGroup.SPICE ? spice : null;
    }
}
