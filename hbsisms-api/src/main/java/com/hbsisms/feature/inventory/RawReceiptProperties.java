package com.hbsisms.feature.inventory;

import com.hbsisms.feature.supplier.GoodsGroup;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Quy định nhận hàng trên phiếu nhập nguyên liệu. Bound from {@code app.inventory.raw-receipt.*}.
 *
 * @param allowPastDueDate chỉ để test luồng trễ hẹn: cho lập phiếu với ngày hẹn giao đã qua; trống = không cho
 * @param allowDeliveredBeforeCreated chỉ để test luồng nhập muộn: cho ngày hàng về trước ngày lập phiếu; trống = không cho
 */
@ConfigurationProperties(prefix = "app.inventory.raw-receipt")
public record RawReceiptProperties(boolean allowPastDueDate, boolean allowDeliveredBeforeCreated) {

    /** Chỉ hải sản và gia vị mới nhắc hạn sử dụng còn ngắn; khay, túi thì không. */
    public boolean checksShelfLife(RawMaterial material) {
        GoodsGroup group = QtyTolerance.groupOf(material);
        return group == GoodsGroup.COLD || group == GoodsGroup.SPICE;
    }

    /** Nhận thiếu quá mức cho phép (không về = thiếu 100%). */
    public boolean isShort(GoodsReceiptLine line) {
        return exceeded(line, line.getQtyReceived()) < 0;
    }

    /** Giao dư quá mức cho phép, kể cả phần dư Chủ không lấy. */
    public boolean isOver(GoodsReceiptLine line) {
        return exceeded(line, line.getDeliveredOrReceived()) > 0;
    }

    /** Mức lệch (%) đã chốt lúc nhập kho; phiếu nhập trước khi có màn Cấu hình thì theo mức ban đầu. */
    private static BigDecimal toleranceOf(GoodsReceiptLine line) {
        return line.getQtyTolerancePercent() == null
                ? QtyTolerance.DEFAULT.percentFor(line.getRawMaterial())
                : line.getQtyTolerancePercent();
    }

    /** Âm = thiếu quá mức, dương = dư quá mức, 0 = trong mức cho phép hoặc chưa đủ số liệu để so. */
    int exceeded(GoodsReceiptLine line, BigDecimal received) {
        BigDecimal expected = line.getQtyExpected();
        if (line.getRawMaterial() == null || expected == null || received == null || expected.signum() <= 0) {
            return 0;
        }
        BigDecimal diff = received.subtract(expected);
        // |lệch| / số đặt > mức % (nhân chéo để không phải chia làm tròn).
        boolean over = diff.abs().movePointRight(2)
                        .compareTo(expected.multiply(toleranceOf(line)))
                > 0;
        return over ? diff.signum() : 0;
    }
}
