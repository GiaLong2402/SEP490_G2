package com.hbsisms.feature.inventory;

import com.hbsisms.feature.inventory.dto.InventoryAlertsResponse;
import com.hbsisms.feature.inventory.dto.LowStockAlertResponse;
import com.hbsisms.feature.system.AppConfig;
import com.hbsisms.feature.system.AppConfigRepository;
import com.hbsisms.feature.system.StaffNotifier;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cảnh báo tồn thấp cho kho/chủ — tối đa 1 lần/ngày (tránh spam khi xem kho).
 */
@Slf4j
@Service
public class LowStockAlertService {

    public static final String LAST_DATE_KEY = "low_stock_alert_last_date";
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final InventoryQueryService inventoryQueryService;
    private final AppConfigRepository appConfigRepository;
    private final StaffNotifier staffNotifier;

    public LowStockAlertService(
            InventoryQueryService inventoryQueryService,
            AppConfigRepository appConfigRepository,
            StaffNotifier staffNotifier) {
        this.inventoryQueryService = inventoryQueryService;
        this.appConfigRepository = appConfigRepository;
        this.staffNotifier = staffNotifier;
    }

    /** @return số người nhận thông báo; 0 nếu không có SKU thấp hoặc đã báo hôm nay */
    @Transactional
    public int runDaily() {
        InventoryAlertsResponse alerts = inventoryQueryService.alerts();
        List<LowStockAlertResponse> low = alerts.lowStock();
        if (low == null || low.isEmpty()) {
            return 0;
        }

        String today = LocalDate.now(VN).toString();
        AppConfig row = appConfigRepository.findById(LAST_DATE_KEY).orElse(null);
        if (row != null && today.equals(row.getValue())) {
            log.debug("Skip low-stock alert — already sent {}", today);
            return 0;
        }

        int threshold = alerts.lowStockThreshold();
        String preview = low.stream()
                .limit(3)
                .map(s -> s.productName() + " (" + s.available() + " khay)")
                .reduce((a, b) -> a + "; " + b)
                .orElse("");
        String more = low.size() > 3 ? "…" : "";
        String body = low.size()
                + " quy cách dưới "
                + threshold
                + " khay bán được"
                + (preview.isBlank() ? "" : ": " + preview + more)
                + ". Mở Tồn kho để tạo lệnh sản xuất.";

        int count = staffNotifier.notifyWarehouseOps(
                "low-stock",
                "Cảnh báo tồn thấp",
                body,
                "/inventory?tab=variants&lowOnly=1");

        if (row == null) {
            row = new AppConfig();
            row.setKey(LAST_DATE_KEY);
            row.setValueType("string");
            row.setDescription("Ngày gửi cảnh báo tồn thấp gần nhất (YYYY-MM-DD)");
        }
        row.setValue(today);
        appConfigRepository.save(row);
        log.info("Low-stock alert sent to {} user(s), {} SKU(s)", count, low.size());
        return count;
    }
}
