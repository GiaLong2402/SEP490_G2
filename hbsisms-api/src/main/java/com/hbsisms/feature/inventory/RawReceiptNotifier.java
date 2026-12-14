package com.hbsisms.feature.inventory;

import com.hbsisms.feature.catalog.UnitOfMeasure;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.NotificationRepository;
import com.hbsisms.feature.system.NotificationService;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chuông cho phiếu nhập nguyên liệu (Long chốt 14/12/2026): tạo, nhập kho, hủy, và nhắc theo ngày hẹn giao. Không
 * báo cho chính người vừa thao tác; nhân viên bán hàng không nhận vì nguyên liệu chưa phải hàng bán được.
 */
@Service
public class RawReceiptNotifier {

    static final String TYPE_CREATED = "raw-receipt-created";
    static final String TYPE_COMPLETED = "raw-receipt-completed";
    static final String TYPE_EXCESS = "raw-receipt-excess";
    static final String TYPE_EXCESS_REJECTED = "raw-receipt-excess-rejected";
    static final String TYPE_SHORT_ACCEPTED = "raw-receipt-short-accepted";
    static final String TYPE_CANCELLED = "raw-receipt-cancelled";
    static final String TYPE_DUE_TODAY = "raw-receipt-due-today";
    static final String TYPE_LATE = "raw-receipt-late";
    static final String TYPE_LAST_DAY = "raw-receipt-last-day";
    static final String TYPE_PAST_LIMIT = "raw-receipt-past-limit";

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final UserRepository userRepository;
    private final NotificationService notificationService;
    private final NotificationRepository notificationRepository;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final RawReceiptProperties rawReceiptProperties;
    private final AppConfigService appConfigService;
    private final Clock clock;

    public RawReceiptNotifier(
            UserRepository userRepository,
            NotificationService notificationService,
            NotificationRepository notificationRepository,
            GoodsReceiptRepository goodsReceiptRepository,
            RawReceiptProperties rawReceiptProperties,
            AppConfigService appConfigService,
            Clock clock) {
        this.userRepository = userRepository;
        this.notificationService = notificationService;
        this.notificationRepository = notificationRepository;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.rawReceiptProperties = rawReceiptProperties;
        this.appConfigService = appConfigService;
        this.clock = clock;
    }

    /** Chủ và Admin chung quyền cao. */
    static boolean isOwnerSide(AppUser user) {
        String role = user == null || user.getRole() == null ? null : user.getRole().getCode();
        return DefaultRoles.OWNER.equals(role) || DefaultRoles.ADMIN.equals(role);
    }

    /**
     * Chủ tạo → báo kho chuẩn bị nhận hàng; kho tạo → báo Chủ.
     *
     * @param original phiếu giao thiếu mà phiếu này lập bù; null nếu là phiếu thường
     */
    void created(GoodsReceipt receipt, int materialCount, GoodsReceipt original, AppUser actor) {
        String body = nameOf(actor) + " đã tạo phiếu " + receipt.getCode() + " để nhập " + materialCount
                + " nguyên liệu từ nhà cung cấp " + supplierOf(receipt) + "."
                + (receipt.getExpectedDate() == null
                        ? ""
                        : " Ngày hẹn giao: " + receipt.getExpectedDate().format(DAY) + ".")
                + (original == null ? "" : " Phiếu này bù phần giao thiếu của phiếu " + original.getCode() + ".");
        send(otherSide(actor), actor, TYPE_CREATED,
                original == null ? "Phiếu nhập nguyên liệu mới" : "Phiếu nhập bù phần giao thiếu", body, receipt);
    }

    /**
     * Nhập kho xong → báo Chủ và người tạo phiếu (nếu là người khác), kèm nhập muộn, giao thiếu / giao dư và ghi chú.
     *
     * @param original phiếu giao thiếu mà phiếu này bù; null nếu là phiếu thường
     */
    void completed(GoodsReceipt receipt, List<GoodsReceiptLine> lines, GoodsReceipt original, String note, AppUser actor) {
        BigDecimal total = BigDecimal.ZERO;
        List<String> offItems = new ArrayList<>();
        boolean shortDelivered = false;
        boolean overDelivered = false;
        List<String> waiting = new ArrayList<>();
        for (GoodsReceiptLine line : lines) {
            BigDecimal received = line.getQtyReceived() == null ? BigDecimal.ZERO : line.getQtyReceived();
            if (line.getUnitPrice() != null) {
                total = total.add(received.multiply(line.getUnitPrice()));
            }
            BigDecimal delivered = line.getQtyDelivered() == null ? received : line.getQtyDelivered();
            int off = rawReceiptProperties.exceeded(line, delivered);
            shortDelivered |= off < 0;
            overDelivered |= off > 0;
            if (line.hasPendingExcess()) {
                waiting.add(line.getRawMaterial().getName() + " " + qty(line.getQtyExcessPending()) + " "
                        + unitOf(line.getRawMaterial()));
            }
            if (off != 0) {
                String unit = " " + unitOf(line.getRawMaterial());
                offItems.add(line.getRawMaterial().getName() + (off < 0 ? " thiếu " : " dư ")
                        + qty(delivered.subtract(line.getQtyExpected()).abs()) + unit
                        + " (đặt " + qty(line.getQtyExpected()) + unit + ", giao " + qty(delivered) + unit + ")");
            }
        }
        StringBuilder body = new StringBuilder(nameOf(actor))
                .append(original == null ? " đã nhập kho phiếu " : " đã nhập kho phiếu bù ").append(receipt.getCode())
                .append(" từ nhà cung cấp ").append(supplierOf(receipt))
                .append(". Tổng tiền: ")
                .append(NumberFormat.getInstance(Locale.forLanguageTag("vi-VN"))
                        .format(total.setScale(0, RoundingMode.HALF_UP)))
                .append(" đồng.");
        if (original != null) {
            body.append(" Phiếu này bù phần giao thiếu của phiếu ").append(original.getCode())
                    .append(shortDelivered ? ", nhưng vẫn giao thiếu." : ", đã giao đủ.");
        }
        if (receipt.getDeliveredOn() != null
                && receipt.getDeliveredOn().isBefore(LocalDate.now(clock.withZone(VN)))) {
            body.append(" Nhập muộn, hàng về từ ngày ").append(receipt.getDeliveredOn().format(DAY)).append('.');
        }
        if (!offItems.isEmpty()) {
            body.append(" Lệch số lượng so với số đặt: ").append(String.join("; ", offItems)).append('.');
        }
        if (receipt.getDeliveryStatus() == DeliveryStatus.LATE) {
            body.append(" Nhà cung cấp giao trễ ").append(receipt.getDeliveryDays()).append(" ngày.");
        }
        if (note != null) {
            body.append(" Ghi chú: ").append(note).append('.');
        }
        if (!waiting.isEmpty()) {
            body.append(" Phần dư chưa vào tồn kho: ").append(String.join(", ", waiting))
                    .append(". Chủ cửa hàng mở phiếu để chọn nhập thêm hoặc không lấy.");
        }
        if (shortDelivered) {
            body.append(" Chủ cửa hàng mở phiếu để chọn lập phiếu bù hoặc chấp nhận thiếu.");
        }
        List<AppUser> recipients = new ArrayList<>(usersOf(DefaultRoles.OWNER));
        AppUser creator = receipt.getReceivedBy();
        if (creator != null && creator.isActive()) {
            recipients.add(creator);
        }
        send(recipients, actor, TYPE_COMPLETED,
                shortDelivered && overDelivered
                        ? "Nhà cung cấp giao thiếu và giao dư hàng"
                        : shortDelivered
                                ? "Nhà cung cấp giao thiếu hàng"
                                : overDelivered
                                        ? "Nhà cung cấp giao dư hàng"
                                        : original == null ? "Đã nhập kho nguyên liệu" : "Phiếu bù đã nhập kho đủ hàng",
                body.toString(), receipt);
    }

    /** Chủ nhận thêm phần giao dư → báo kho để cất hàng. */
    void excessReceived(GoodsReceipt receipt, List<String> items, List<String> rejected, AppUser actor) {
        send(otherSide(actor), actor, TYPE_EXCESS, "Đã nhập thêm phần giao dư",
                nameOf(actor) + " đã nhập thêm phần giao dư của phiếu " + receipt.getCode() + ": "
                        + String.join(", ", items) + "."
                        + (rejected.isEmpty()
                                ? ""
                                : " Không lấy " + String.join(", ", rejected) + ". Kho trả lại phần này cho nhà cung cấp "
                                        + supplierOf(receipt) + "."),
                receipt);
    }

    /** Chủ chấp nhận phần giao thiếu → báo kho là không có phiếu bù. */
    void shortAccepted(GoodsReceipt receipt, List<String> items, String note, AppUser actor) {
        send(otherSide(actor), actor, TYPE_SHORT_ACCEPTED, "Chấp nhận phần giao thiếu",
                nameOf(actor) + " chấp nhận phần giao thiếu của phiếu " + receipt.getCode() + ": "
                        + String.join(", ", items) + ". Cửa hàng không nhập bù phần này."
                        + (note == null ? "" : " Lý do: " + note + "."),
                receipt);
    }

    /** Chủ không lấy phần giao dư → báo kho trả lại hàng. */
    void excessRejected(GoodsReceipt receipt, List<String> items, String note, AppUser actor) {
        send(otherSide(actor), actor, TYPE_EXCESS_REJECTED, "Không lấy phần giao dư",
                nameOf(actor) + " không lấy phần giao dư của phiếu " + receipt.getCode() + ": "
                        + String.join(", ", items) + ". Kho trả lại phần này cho nhà cung cấp " + supplierOf(receipt) + "."
                        + (note == null ? "" : " Lý do: " + note + "."),
                receipt);
    }

    /** Kho hủy → báo Chủ; Chủ hủy → báo kho để khỏi chờ hàng. */
    void cancelled(GoodsReceipt receipt, String reason, AppUser actor) {
        String body = nameOf(actor) + " đã hủy phiếu " + receipt.getCode() + " của nhà cung cấp " + supplierOf(receipt)
                + ". Lý do: " + reason + "."
                + (receipt.getDeliveryStatus() == DeliveryStatus.LATE
                        ? " Nhà cung cấp trễ hẹn " + receipt.getDeliveryDays() + " ngày."
                        : "");
        send(otherSide(actor), actor, TYPE_CANCELLED, "Phiếu nhập nguyên liệu đã hủy", body, receipt);
    }

    /**
     * Nhắc theo ngày hẹn giao của phiếu còn chờ, gửi cả kho và Chủ: đúng ngày hẹn, trễ 1 ngày, ngày cuối được giao
     * trễ, đã quá hạn. Mỗi loại một lần cho một phiếu; hàng về (hoặc hủy phiếu) là thôi nhắc. Không tự hủy phiếu.
     *
     * @return số thông báo vừa tạo, tính theo phiếu
     */
    @Transactional
    public int notifyDueDates() {
        LocalDate today = LocalDate.now(clock.withZone(VN));
        int maxLateDays = appConfigService.rawReceiptMaxLateDays();
        int sent = 0;
        for (GoodsReceipt receipt :
                goodsReceiptRepository.findPendingRawExpectedBefore(today.plusDays(1))) {
            Reminder reminder = reminderOf(receipt, ChronoUnit.DAYS.between(receipt.getExpectedDate(), today), maxLateDays);
            if (notificationRepository.existsByTypeAndLink(reminder.type(), linkOf(receipt))) {
                continue;
            }
            List<AppUser> recipients = new ArrayList<>(usersOf(DefaultRoles.WAREHOUSE));
            recipients.addAll(usersOf(DefaultRoles.OWNER));
            send(recipients, null, reminder.type(), reminder.title(), reminder.body(), receipt);
            sent++;
        }
        return sent;
    }

    private record Reminder(String type, String title, String body) {}

    private static Reminder reminderOf(GoodsReceipt receipt, long lateDays, int maxLateDays) {
        String supplier = supplierOf(receipt);
        String due = receipt.getExpectedDate().format(DAY);
        if (lateDays <= 0) {
            return new Reminder(TYPE_DUE_TODAY, "Hôm nay nhà cung cấp hẹn giao hàng",
                    "Hôm nay nhà cung cấp " + supplier + " hẹn giao phiếu " + receipt.getCode() + ".");
        }
        if (lateDays < maxLateDays) {
            return new Reminder(TYPE_LATE, "Nhà cung cấp đã trễ hẹn " + lateDays + " ngày",
                    "Nhà cung cấp " + supplier + " hẹn giao phiếu " + receipt.getCode() + " ngày " + due + ", đã trễ "
                            + lateDays + " ngày mà hàng chưa về. Hãy gọi nhắc nhà cung cấp.");
        }
        if (lateDays == maxLateDays) {
            return new Reminder(TYPE_LAST_DAY, "Hôm nay là ngày cuối cùng được giao trễ",
                    "Nhà cung cấp " + supplier + " hẹn giao phiếu " + receipt.getCode() + " ngày " + due
                            + ". Hôm nay là ngày cuối cùng được giao trễ.");
        }
        return new Reminder(TYPE_PAST_LIMIT, "Nhà cung cấp đã quá hạn giao hàng",
                "Nhà cung cấp " + supplier + " hẹn giao phiếu " + receipt.getCode() + " ngày " + due + ", đã trễ "
                        + lateDays + " ngày và quá hạn giao. Cần hủy phiếu này và đặt nhà cung cấp khác.");
    }

    private List<AppUser> otherSide(AppUser actor) {
        return usersOf(isOwnerSide(actor) ? DefaultRoles.WAREHOUSE : DefaultRoles.OWNER);
    }

    private List<AppUser> usersOf(String role) {
        return userRepository.findByRole_CodeAndActiveTrue(role);
    }

    private void send(
            Collection<AppUser> users, AppUser actor, String type, String title, String body, GoodsReceipt receipt) {
        Map<Long, AppUser> recipients = new LinkedHashMap<>();
        for (AppUser user : users) {
            if (user.getId() != null && (actor == null || !user.getId().equals(actor.getId()))) {
                recipients.putIfAbsent(user.getId(), user);
            }
        }
        recipients.values().forEach(user -> notificationService.notifyUser(user, type, title, body, linkOf(receipt)));
    }

    private static String linkOf(GoodsReceipt receipt) {
        return "/receipts/" + receipt.getId();
    }

    private static String nameOf(AppUser user) {
        return user == null || user.getFullName() == null ? "Hệ thống" : user.getFullName();
    }

    private static String supplierOf(GoodsReceipt receipt) {
        if (receipt.getSupplier() != null) {
            return receipt.getSupplier().getName();
        }
        return receipt.getSource() == null || receipt.getSource().isBlank() ? "chưa rõ" : receipt.getSource();
    }

    static String unitOf(RawMaterial material) {
        UnitOfMeasure unit = material.getUnitRef();
        return unit == null || unit.getName() == null ? material.getUnit() : unit.getName();
    }

    static String qty(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString().replace('.', ',');
    }
}
