package com.hbsisms.feature.inventory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Báo tồn thấp 1 lần/ngày (mặc định 07:00 Asia/Ho_Chi_Minh). */
@Component
@ConditionalOnProperty(name = "app.inventory.low-stock-alert.enabled", havingValue = "true", matchIfMissing = true)
public class LowStockAlertScheduler {

    private final LowStockAlertService lowStockAlertService;

    public LowStockAlertScheduler(LowStockAlertService lowStockAlertService) {
        this.lowStockAlertService = lowStockAlertService;
    }

    @Scheduled(
            cron = "${app.inventory.low-stock-alert.cron:0 0 7 * * *}",
            zone = "${app.inventory.low-stock-alert.zone:Asia/Ho_Chi_Minh}")
    public void daily() {
        lowStockAlertService.runDaily();
    }
}
