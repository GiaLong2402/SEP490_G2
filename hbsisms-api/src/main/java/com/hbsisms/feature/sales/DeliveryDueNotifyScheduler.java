package com.hbsisms.feature.sales;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Chạy {@link DeliveryDueNotifyService} mỗi giờ (mặc định). */
@Component
@ConditionalOnProperty(
        name = "app.sales.delivery-due-notify-job.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class DeliveryDueNotifyScheduler {

    private final DeliveryDueNotifyService deliveryDueNotifyService;

    public DeliveryDueNotifyScheduler(DeliveryDueNotifyService deliveryDueNotifyService) {
        this.deliveryDueNotifyService = deliveryDueNotifyService;
    }

    @Scheduled(cron = "${app.sales.delivery-due-notify-job.cron:0 0 * * * *}")
    public void tick() {
        deliveryDueNotifyService.run();
    }
}
