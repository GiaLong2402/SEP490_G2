package com.hbsisms.feature.inventory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Nhắc phiếu nhập nguyên liệu theo ngày hẹn giao, mặc định 07:00 mỗi ngày (giờ Việt Nam), đổi giờ trong application.yml. */
@Component
@ConditionalOnProperty(name = "app.inventory.receipt-due-alert.enabled", havingValue = "true", matchIfMissing = true)
public class RawReceiptDueDateScheduler {

    private final RawReceiptNotifier rawReceiptNotifier;

    public RawReceiptDueDateScheduler(RawReceiptNotifier rawReceiptNotifier) {
        this.rawReceiptNotifier = rawReceiptNotifier;
    }

    @Scheduled(
            cron = "${app.inventory.receipt-due-alert.cron:0 0 7 * * *}",
            zone = "${app.inventory.receipt-due-alert.zone:Asia/Ho_Chi_Minh}")
    public void daily() {
        rawReceiptNotifier.notifyDueDates();
    }
}
