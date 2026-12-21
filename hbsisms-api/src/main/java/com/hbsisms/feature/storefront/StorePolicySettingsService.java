package com.hbsisms.feature.storefront;

import com.hbsisms.feature.sales.DeliveryFeeRuleRepository;
import com.hbsisms.feature.storefront.dto.StorePolicyFeeBandResponse;
import com.hbsisms.feature.storefront.dto.StorePolicySettingsResponse;
import com.hbsisms.feature.system.AppConfigService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Đọc app_config + bậc phí active → snapshot chính sách công khai. */
@Service
@Transactional(readOnly = true)
public class StorePolicySettingsService {

    private final AppConfigService appConfigService;
    private final DeliveryFeeRuleRepository feeRuleRepository;

    public StorePolicySettingsService(
            AppConfigService appConfigService, DeliveryFeeRuleRepository feeRuleRepository) {
        this.appConfigService = appConfigService;
        this.feeRuleRepository = feeRuleRepository;
    }

    public StorePolicySettingsResponse get() {
        List<StorePolicyFeeBandResponse> bands = feeRuleRepository.findByActiveTrueOrderBySortOrderAscIdAsc().stream()
                .map(StorePolicyFeeBandResponse::from)
                .toList();
        Integer maxKm = appConfigService.maxDeliveryKmOrNull();
        if (maxKm == null) {
            try {
                maxKm = Integer.parseInt(AppConfigService.DEFAULT_MAX_DELIVERY_KM);
            } catch (NumberFormatException ignored) {
                maxKm = 150;
            }
        }
        return new StorePolicySettingsResponse(
                appConfigService.alwaysFreeShipMaxKm(),
                appConfigService.freeShipMaxKm(),
                appConfigService.freeShipThreshold(),
                appConfigService.busHandoffKm(),
                maxKm,
                appConfigService.busFeeNotice(),
                appConfigService.depositPercent(),
                appConfigService.depositPaymentHours(),
                appConfigService.largeOrderQtyThreshold(),
                appConfigService.largeOrderValueThreshold(),
                appConfigService.deliveryFailRefundPercent(),
                bands,
                appConfigService.storeName(),
                appConfigService.storeAddress(),
                appConfigService.storePhone(),
                appConfigService.storeOpeningHours());
    }
}
