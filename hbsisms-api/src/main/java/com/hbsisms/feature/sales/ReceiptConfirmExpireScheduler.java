package com.hbsisms.feature.sales;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Tự hoàn tất đơn DELIVERED quá 24h chưa xác nhận nhận hàng (mỗi giờ). */
@Component
@ConditionalOnProperty(
        name = "app.sales.receipt-confirm-expire-job.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class ReceiptConfirmExpireScheduler {

    private final ReceiptConfirmExpireService receiptConfirmExpireService;

    public ReceiptConfirmExpireScheduler(ReceiptConfirmExpireService receiptConfirmExpireService) {
        this.receiptConfirmExpireService = receiptConfirmExpireService;
    }

    @Scheduled(cron = "${app.sales.receipt-confirm-expire-job.cron:0 0 * * * *}")
    public void tick() {
        receiptConfirmExpireService.run();
    }
}
