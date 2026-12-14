package com.hbsisms.feature.inventory;

import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Chuông nguyên liệu tồn thấp (Long chốt 14/12/2026): báo ngay lúc tồn tụt từ đủ xuống dưới Mức đặt lại, gửi kho và Chủ
 * trừ người vừa thao tác. Đang dưới mức mà giảm tiếp thì không báo nữa; lên lại đủ mức rồi tụt xuống mới báo tiếp.
 */
@Component
public class RawLowStockNotifier {

    static final String TYPE = "raw-low-stock";

    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;

    public RawLowStockNotifier(
            UserRepository userRepository,
            NotificationService notificationService,
            GoodsReceiptLineRepository goodsReceiptLineRepository) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
    }

    /** Gọi sau khi tồn đã giảm. {@code before}: tồn trước khi giảm; tồn mới đọc từ {@code material}. */
    void stockDecreased(RawMaterial material, BigDecimal before, AppUser actor) {
        BigDecimal level = material.getReorderLevel();
        if (!material.isActive() || level == null || before.compareTo(level) < 0 || !RawMaterialService.isLowStock(material)) {
            return;
        }
        String unit = " " + RawReceiptNotifier.unitOf(material);
        BigDecimal left = material.getQtyOnHand();
        String pending = goodsReceiptLineRepository.findPendingByRawMaterial(material.getId()).stream()
                .map(l -> "phiếu " + l.getReceipt().getCode() + " đang chờ giao "
                        + RawReceiptNotifier.qty(l.getQtyExpected()) + unit)
                .collect(Collectors.joining(", "));
        String body = material.getName()
                + (left.signum() > 0 ? " còn " + RawReceiptNotifier.qty(left) + unit : " đã hết")
                + ", dưới mức đặt lại " + RawReceiptNotifier.qty(level) + unit + ". "
                + (pending.isEmpty()
                        ? "Hãy tạo phiếu nhập."
                        : "Đã có " + pending + ", hãy kiểm tra trước khi tạo thêm phiếu nhập.");
        String link = "/receipts?tab=raw&q=" + URLEncoder.encode(material.getCode(), StandardCharsets.UTF_8);

        Map<Long, AppUser> recipients = new LinkedHashMap<>();
        for (String role : List.of(DefaultRoles.WAREHOUSE, DefaultRoles.OWNER)) {
            for (AppUser user : userRepository.findByRole_CodeAndActiveTrue(role)) {
                if (user.getId() != null && (actor == null || !user.getId().equals(actor.getId()))) {
                    recipients.putIfAbsent(user.getId(), user);
                }
            }
        }
        recipients.values()
                .forEach(user -> notificationService.notifyUser(user, TYPE, "Nguyên liệu sắp hết", body, link));
    }
}
