package com.hbsisms.feature.system;

import com.hbsisms.feature.inventory.MinShelfLife;
import com.hbsisms.feature.inventory.QtyTolerance;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Ensures inventory alert thresholds exist in app_config. */
@Slf4j
@Component
@Order(40)
public class AppConfigInventorySeeder implements ApplicationRunner {

    private final AppConfigRepository appConfigRepository;

    public AppConfigInventorySeeder(AppConfigRepository appConfigRepository) {
        this.appConfigRepository = appConfigRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        ensureAll();
    }

    /** Idempotent — gọi lại khi mở màn Cấu hình để key mới luôn có trong DB. */
    @Transactional
    public void ensureAll() {
        ensure(
                AppConfigService.LOW_STOCK_THRESHOLD,
                String.valueOf(AppConfigService.DEFAULT_LOW_STOCK_THRESHOLD),
                "Cảnh báo tồn thấp");
        ensure(
                AppConfigService.EXPIRY_WARNING_DAYS,
                String.valueOf(AppConfigService.DEFAULT_EXPIRY_WARNING_DAYS),
                "Cảnh báo sắp hết hạn");
        ensure(
                AppConfigService.ONLINE_MIN_SHELF_LIFE_DAYS,
                String.valueOf(AppConfigService.DEFAULT_ONLINE_MIN_SHELF_LIFE_DAYS),
                "Số ngày HSD tối thiểu khi bán (mọi kênh)");
        ensure(
                AppConfigService.PAYMENT_HOLD_MINUTES,
                String.valueOf(AppConfigService.DEFAULT_PAYMENT_HOLD_MINUTES),
                "Thời gian giữ hàng (online)");
        ensure(
                AppConfigService.SHIPPING_FEE_DELIVERY,
                String.valueOf(AppConfigService.DEFAULT_SHIPPING_FEE_DELIVERY),
                "Phí giao flat (fallback khi chưa có bảng bậc km)");
        ensure(
                AppConfigService.FREE_SHIP_MAX_KM,
                String.valueOf(AppConfigService.DEFAULT_FREE_SHIP_MAX_KM),
                "Miễn phí ship trong bán kính (km)");
        ensure(
                AppConfigService.FREE_SHIP_THRESHOLD,
                String.valueOf(AppConfigService.DEFAULT_FREE_SHIP_THRESHOLD),
                "Ngưỡng tạm tính miễn phí ship (VND)");
        ensure(
                AppConfigService.ALWAYS_FREE_SHIP_MAX_KM,
                String.valueOf(AppConfigService.DEFAULT_ALWAYS_FREE_SHIP_MAX_KM),
                "Miễn phí ship luôn trong bán kính (km), không cần ngưỡng tạm tính (0 = tắt)");
        ensure(
                AppConfigService.BUS_HANDOFF_KM,
                String.valueOf(AppConfigService.DEFAULT_BUS_HANDOFF_KM),
                "Ngưỡng km gửi nhà xe");
        ensureString(
                AppConfigService.BUS_FEE_NOTICE,
                AppConfigService.DEFAULT_BUS_FEE_NOTICE,
                "Câu báo cước nhà xe cho khách");
        ensureString(
                AppConfigService.MAX_DELIVERY_KM,
                AppConfigService.DEFAULT_MAX_DELIVERY_KM,
                "Km tối đa giao tận nơi (trống = không giới hạn)");
        ensure(
                AppConfigService.PAYMENT_GRACE_MINUTES,
                String.valueOf(AppConfigService.DEFAULT_PAYMENT_GRACE_MINUTES),
                "Ân hạn nhận thanh toán");
        ensure(
                AppConfigService.ORDER_DISCOUNT_APPROVE_PCT,
                String.valueOf(AppConfigService.DEFAULT_ORDER_DISCOUNT_APPROVE_PCT),
                "Giảm giá cần Chủ duyệt");
        ensure(
                AppConfigService.SALES_UNPAID_HOLD_HOURS,
                String.valueOf(AppConfigService.DEFAULT_SALES_UNPAID_HOLD_HOURS),
                "Thời gian giữ hàng (Sales)");
        ensure(
                AppConfigService.SALES_HOLD_WARN_MINUTES,
                String.valueOf(AppConfigService.DEFAULT_SALES_HOLD_WARN_MINUTES),
                "Nhắc trước khi hết giữ hàng");
        ensureString(AppConfigService.STORE_NAME, AppConfigService.DEFAULT_STORE_NAME, "Tên cửa hàng");
        ensureString(AppConfigService.STORE_ADDRESS, AppConfigService.DEFAULT_STORE_ADDRESS, "Địa chỉ cửa hàng");
        ensureString(AppConfigService.STORE_PHONE, AppConfigService.DEFAULT_STORE_PHONE, "Số điện thoại cửa hàng");
        ensureString(
                AppConfigService.STORE_OPENING_HOURS,
                AppConfigService.DEFAULT_STORE_OPENING_HOURS,
                "Giờ mở cửa (khách đến lấy hàng)");
        ensure(
                AppConfigService.QUICK_RETURN_WINDOW_HOURS,
                String.valueOf(AppConfigService.DEFAULT_QUICK_RETURN_WINDOW_HOURS),
                "Nút Hoàn hàng trên đơn hiện trong N giờ sau khi giao (0 = luôn hiện)");
        ensure(
                AppConfigService.SELL_PRICE_MARKUP_PERCENT,
                String.valueOf(AppConfigService.DEFAULT_SELL_PRICE_MARKUP_PERCENT),
                "% lời gợi ý giá bán");
        ensure(
                AppConfigService.LARGE_ORDER_QTY_THRESHOLD,
                String.valueOf(AppConfigService.DEFAULT_LARGE_ORDER_QTY_THRESHOLD),
                "Ngưỡng SL lớn (khay/dòng)");
        ensure(
                AppConfigService.LARGE_ORDER_VALUE_THRESHOLD,
                String.valueOf(AppConfigService.DEFAULT_LARGE_ORDER_VALUE_THRESHOLD),
                "Ngưỡng SL lớn (tổng VND)");
        ensure(
                AppConfigService.DEPOSIT_PERCENT,
                String.valueOf(AppConfigService.DEFAULT_DEPOSIT_PERCENT),
                "% cọc mặc định");
        ensure(
                AppConfigService.DEPOSIT_PERCENT_MIN,
                String.valueOf(AppConfigService.DEFAULT_DEPOSIT_PERCENT_MIN),
                "% cọc tối thiểu (Sales)");
        ensure(
                AppConfigService.DEPOSIT_PERCENT_MAX,
                String.valueOf(AppConfigService.DEFAULT_DEPOSIT_PERCENT_MAX),
                "% cọc tối đa (Sales)");
        ensure(
                AppConfigService.DEPOSIT_PAYMENT_HOURS,
                String.valueOf(AppConfigService.DEFAULT_DEPOSIT_PAYMENT_HOURS),
                "Hạn trả cọc (giờ)");
        ensure(
                AppConfigService.SETTLEMENT_PAYMENT_DAYS,
                String.valueOf(AppConfigService.DEFAULT_SETTLEMENT_PAYMENT_DAYS),
                "Hạn tất toán đơn đặt trước (ngày, 0 = tắt)");
        ensure(
                AppConfigService.DELIVERY_FAIL_REFUND_PERCENT,
                String.valueOf(AppConfigService.DEFAULT_DELIVERY_FAIL_REFUND_PERCENT),
                "% hoàn mặc định khi nhận về sau giao thất bại (NV)");
        ensureString(
                AppConfigService.DELIVERY_FAIL_REFUND_PERCENT_OPTIONS,
                AppConfigService.DEFAULT_DELIVERY_FAIL_REFUND_PERCENT_OPTIONS,
                "Các mức % hoàn (phẩy) khi nhận về sau giao thất bại");
        ensure(
                AppConfigService.RAW_RECEIPT_TOLERANCE_COLD,
                String.valueOf(QtyTolerance.DEFAULT.cold()),
                "Lệch số lượng cho phép khi nhập kho: hải sản (%)");
        ensure(
                AppConfigService.RAW_RECEIPT_TOLERANCE_SPICE,
                String.valueOf(QtyTolerance.DEFAULT.spice()),
                "Lệch số lượng cho phép khi nhập kho: gia vị (%)");
        ensure(
                AppConfigService.RAW_RECEIPT_TOLERANCE_TRAY,
                String.valueOf(QtyTolerance.DEFAULT.tray()),
                "Lệch số lượng cho phép khi nhập kho: khay (%)");
        ensure(
                AppConfigService.RAW_RECEIPT_TOLERANCE_BAG,
                String.valueOf(QtyTolerance.DEFAULT.bag()),
                "Lệch số lượng cho phép khi nhập kho: túi (%)");
        ensure(
                AppConfigService.RAW_RECEIPT_MAX_LATE_DAYS,
                String.valueOf(AppConfigService.DEFAULT_RAW_RECEIPT_MAX_LATE_DAYS),
                "Số ngày nhà cung cấp được giao trễ");
        ensure(
                AppConfigService.RAW_RECEIPT_MIN_SHELF_LIFE_COLD,
                String.valueOf(MinShelfLife.DEFAULT.cold()),
                "Hạn dùng tối thiểu khi hàng về: hải sản (ngày)");
        ensure(
                AppConfigService.RAW_RECEIPT_MIN_SHELF_LIFE_SPICE,
                String.valueOf(MinShelfLife.DEFAULT.spice()),
                "Hạn dùng tối thiểu khi hàng về: gia vị (ngày)");
    }

    private void ensure(String key, String value, String description) {
        ensureTyped(key, value, "int", description);
    }

    private void ensureString(String key, String value, String description) {
        ensureTyped(key, value, "string", description);
    }

    private void ensureTyped(String key, String value, String valueType, String description) {
        AppConfig row = appConfigRepository.findById(key).orElse(null);
        if (row == null) {
            row = new AppConfig();
            row.setKey(key);
            row.setValue(value);
            row.setValueType(valueType);
            row.setDescription(description);
            appConfigRepository.save(row);
            log.info("Seeded app_config {}={}", key, value);
            return;
        }
        boolean dirty = false;
        // Ngưỡng cũ (14/15) → 50 (tồn thấp dưới 50 khay). Không đè nếu admin đã đặt mức khác.
        if (AppConfigService.LOW_STOCK_THRESHOLD.equals(key)
                && ("14".equals(row.getValue()) || "15".equals(row.getValue()))) {
            String previous = row.getValue();
            row.setValue(value);
            dirty = true;
            log.info("Updated app_config {} {}→{}", key, previous, value);
        }
        // max_delivery_km trống (không giới hạn) → 150 theo chính sách giao.
        if (AppConfigService.MAX_DELIVERY_KM.equals(key)
                && (row.getValue() == null || row.getValue().isBlank())
                && value != null
                && !value.isBlank()) {
            row.setValue(value);
            dirty = true;
            log.info("Updated app_config {} blank→{}", key, value);
        }
        if (description != null && !description.equals(row.getDescription())) {
            row.setDescription(description);
            dirty = true;
        }
        if (dirty) {
            appConfigRepository.save(row);
        }
    }
}
