package com.hbsisms.feature.sales;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.sales.dto.DeliveryFeeRuleInputRequest;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** CRUD bậc phí + đồng bộ bậc nhà xe với max_delivery_km. */
@Service
public class DeliveryFeeRuleAdminService {

    private final DeliveryFeeRuleRepository feeRuleRepository;
    private final AppConfigService appConfigService;

    public DeliveryFeeRuleAdminService(
            DeliveryFeeRuleRepository feeRuleRepository, AppConfigService appConfigService) {
        this.feeRuleRepository = feeRuleRepository;
        this.appConfigService = appConfigService;
    }

    @Transactional
    public DeliveryFeeRule create(DeliveryFeeRuleInputRequest request) {
        DeliveryFeeRule rule = new DeliveryFeeRule();
        apply(rule, request);
        return feeRuleRepository.save(rule);
    }

    @Transactional
    public DeliveryFeeRule update(Long id, DeliveryFeeRuleInputRequest request) {
        DeliveryFeeRule rule = feeRuleRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy bậc phí"));
        apply(rule, request);
        return feeRuleRepository.save(rule);
    }

    @Transactional
    public void delete(Long id) {
        DeliveryFeeRule rule = feeRuleRepository
                .findById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy bậc phí"));
        feeRuleRepository.delete(rule);
    }

    /**
     * Sửa bậc xa (từ ngưỡng nhà xe): handler BUS, fee 0, {@code toKm} = «Giao xa nhất».
     * Gọi khi đổi config hoặc mở màn admin bảng phí.
     */
    @Transactional
    public int syncBusTiersToMaxDeliveryKm() {
        Integer maxKm = appConfigService.maxDeliveryKmOrNull();
        if (maxKm == null || maxKm <= 0) {
            return 0;
        }
        BigDecimal to = BigDecimal.valueOf(maxKm).setScale(2, RoundingMode.HALF_UP);
        int handoff = Math.max(0, appConfigService.busHandoffKm());
        BigDecimal handoffKm = BigDecimal.valueOf(handoff > 0 ? handoff : 30);
        int updated = 0;

        for (DeliveryFeeRule rule : feeRuleRepository.findAll()) {
            boolean fromHandoff =
                    rule.getFromKm() != null && rule.getFromKm().compareTo(handoffKm) == 0;
            boolean openOrFar = rule.getToKm() == null
                    || rule.getToKm().compareTo(to) > 0
                    || (rule.getPerKmOver() != null && rule.getPerKmOver().signum() > 0);
            boolean alreadyBus = isBusTier(rule);

            // Bậc bắt đầu đúng ngưỡng gửi nhà xe (vd 30) + mở/∞ hoặc chưa gắn BUS → chuẩn hóa.
            if (fromHandoff && (openOrFar || !alreadyBus)) {
                if (applyBusShape(rule, handoffKm, to)) {
                    feeRuleRepository.save(rule);
                    updated++;
                }
                continue;
            }

            if (alreadyBus) {
                if (applyBusShape(rule, rule.getFromKm(), to)) {
                    feeRuleRepository.save(rule);
                    updated++;
                }
            }
        }
        return updated;
    }

    private static boolean applyBusShape(DeliveryFeeRule rule, BigDecimal from, BigDecimal to) {
        boolean dirty = false;
        if (from != null
                && (rule.getFromKm() == null || rule.getFromKm().compareTo(from) != 0)) {
            rule.setFromKm(from);
            dirty = true;
        }
        if (rule.getToKm() == null || rule.getToKm().compareTo(to) != 0) {
            rule.setToKm(to);
            dirty = true;
        }
        if (rule.getHandler() != DeliveryFeeHandler.BUS) {
            rule.setHandler(DeliveryFeeHandler.BUS);
            dirty = true;
        }
        if (!rule.isCustomerPaysCarrier()) {
            rule.setCustomerPaysCarrier(true);
            dirty = true;
        }
        if (rule.getFee() == null || rule.getFee().signum() != 0) {
            rule.setFee(BigDecimal.ZERO);
            dirty = true;
        }
        if (rule.getPerKmOver() == null || rule.getPerKmOver().signum() != 0) {
            rule.setPerKmOver(BigDecimal.ZERO);
            dirty = true;
        }
        String note = rule.getNote();
        if (note == null || note.isBlank() || isLegacyPayCarrierNote(note)) {
            rule.setNote(AppConfigService.DEFAULT_BUS_FEE_NOTICE);
            dirty = true;
        }
        return dirty;
    }

    private static boolean isLegacyPayCarrierNote(String note) {
        String n = note.toLowerCase();
        return n.contains("trả cước thẳng") || n.contains("trả trực tiếp cho nhà xe");
    }

    void apply(DeliveryFeeRule rule, DeliveryFeeRuleInputRequest request) {
        DeliveryFeeHandler handler =
                request.handler() != null ? request.handler() : DeliveryFeeHandler.SHOP;
        int handoff = Math.max(0, appConfigService.busHandoffKm());
        BigDecimal handoffKm = BigDecimal.valueOf(handoff > 0 ? handoff : 30);
        BigDecimal fromReq = request.fromKm() != null ? request.fromKm() : BigDecimal.ZERO;

        // Từ ngưỡng nhà xe trở đi → luôn bậc BUS, đến km = Giao xa nhất.
        boolean fromAtOrBeyondHandoff = fromReq.compareTo(handoffKm) >= 0;
        boolean paysCarrier = request.customerPaysCarrier() != null
                ? request.customerPaysCarrier()
                : handler == DeliveryFeeHandler.BUS || fromAtOrBeyondHandoff;

        if (paysCarrier || fromAtOrBeyondHandoff) {
            Integer maxKm = appConfigService.maxDeliveryKmOrNull();
            if (maxKm == null) {
                throw ApiException.badRequest(
                        "Cần cấu hình «Giao xa nhất» trước khi lưu bậc nhà xe");
            }
            BigDecimal from = fromReq.signum() == 0 ? handoffKm : fromReq;
            if (from.compareTo(handoffKm) < 0) {
                from = handoffKm;
            }
            rule.setFromKm(from);
            rule.setToKm(BigDecimal.valueOf(maxKm).setScale(2, RoundingMode.HALF_UP));
            rule.setFee(BigDecimal.ZERO);
            rule.setPerKmOver(BigDecimal.ZERO);
            rule.setHandler(DeliveryFeeHandler.BUS);
            rule.setCustomerPaysCarrier(true);
            if (request.note() != null && !request.note().isBlank()) {
                rule.setNote(request.note());
            } else if (rule.getNote() == null
                    || rule.getNote().isBlank()
                    || isLegacyPayCarrierNote(rule.getNote())) {
                rule.setNote(AppConfigService.DEFAULT_BUS_FEE_NOTICE);
            }
        } else {
            rule.setFromKm(request.fromKm());
            rule.setToKm(request.toKm());
            rule.setFee(request.fee());
            rule.setPerKmOver(request.perKmOver() != null ? request.perKmOver() : BigDecimal.ZERO);
            rule.setHandler(DeliveryFeeHandler.SHOP);
            rule.setCustomerPaysCarrier(false);
            rule.setNote(request.note());
        }
        rule.setActive(request.active() == null || request.active());
        // Thứ tự: ưu tiên request; không có thì suy từ fromKm để bảng sắp đúng.
        if (request.sortOrder() != null) {
            rule.setSortOrder(request.sortOrder());
        } else if (rule.getFromKm() != null) {
            rule.setSortOrder(rule.getFromKm().intValue() * 10);
        } else {
            rule.setSortOrder(0);
        }
    }

    private static boolean isBusTier(DeliveryFeeRule rule) {
        return rule.getHandler() == DeliveryFeeHandler.BUS || rule.isCustomerPaysCarrier();
    }
}
