package com.hbsisms.feature.catalog;

import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.sales.dto.OwnerInboxItemResponse;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.OwnerNotifier;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 59 — nhắc Chủ khi giá niêm yết thấp hơn vốn / gợi ý sau nhập TP (không tự đổi listPrice).
 */
@Service
@Transactional(readOnly = true)
public class SellPriceReviewService {

    public static final String INBOX_TYPE = "sell_price_review";

    private static final int INBOX_SCAN = 40;
    private static final int INBOX_MAX = 12;
    private static final NumberFormat VND = NumberFormat.getInstance(Locale.forLanguageTag("vi-VN"));

    private final ProductVariantRepository productVariantRepository;
    private final ProductionOrderRepository productionOrderRepository;
    private final SellPriceSuggestionService sellPriceSuggestionService;
    private final AppConfigService appConfigService;
    private final OwnerNotifier ownerNotifier;

    public SellPriceReviewService(
            ProductVariantRepository productVariantRepository,
            ProductionOrderRepository productionOrderRepository,
            SellPriceSuggestionService sellPriceSuggestionService,
            AppConfigService appConfigService,
            OwnerNotifier ownerNotifier) {
        this.productVariantRepository = productVariantRepository;
        this.productionOrderRepository = productionOrderRepository;
        this.sellPriceSuggestionService = sellPriceSuggestionService;
        this.appConfigService = appConfigService;
        this.ownerNotifier = ownerNotifier;
    }

    /** listPrice &lt; vốn khay hoặc &lt; giá gợi ý (cùng quy cách). */
    public static boolean needsReview(BigDecimal listPrice, BigDecimal unitCost, BigDecimal suggested) {
        BigDecimal list = nz(listPrice);
        BigDecimal cost = nz(unitCost);
        BigDecimal suggest = nz(suggested);
        if (cost.signum() > 0 && list.compareTo(cost) < 0) {
            return true;
        }
        return suggest.signum() > 0 && list.compareTo(suggest) < 0;
    }

    /**
     * Sau nhập TP: nếu giá đang bán thấp hơn vốn/gợi ý → thông báo Chủ/Admin.
     * Truyền sẵn productId/name/code — tránh lazy sau {@code clearAutomatically} khi đóng LSX.
     */
    public void notifyAfterFinishedReceipt(
            Long productId,
            String productName,
            String orderCode,
            List<ProductVariant> variants,
            List<BigDecimal> trayUnitCosts,
            BigDecimal suggestedOneKg) {
        if (productId == null || variants == null || variants.isEmpty()) {
            return;
        }
        boolean review = false;
        BigDecimal worstList = null;
        BigDecimal worstCost = null;
        BigDecimal worstSuggest = null;
        for (int i = 0; i < variants.size(); i++) {
            ProductVariant variant = variants.get(i);
            if (variant == null) {
                continue;
            }
            BigDecimal trayCost = i < trayUnitCosts.size() ? trayUnitCosts.get(i) : null;
            BigDecimal suggested = suggestedForTray(variant, suggestedOneKg);
            if (needsReview(variant.getListPrice(), trayCost, suggested)) {
                review = true;
                worstList = variant.getListPrice();
                worstCost = trayCost;
                worstSuggest = suggested;
            }
        }
        if (!review) {
            return;
        }
        String name = productName == null || productName.isBlank() ? "sản phẩm" : productName;
        String code = orderCode == null ? "" : orderCode;
        String body = "Lệnh "
                + code
                + " đã nhập TP. Giá đang bán "
                + money(worstList)
                + " thấp hơn vốn "
                + money(worstCost)
                + (worstSuggest != null && worstSuggest.signum() > 0
                        ? " (gợi ý " + money(worstSuggest) + ")"
                        : "")
                + ". Mở sản phẩm để Áp dụng giá mới.";
        ownerNotifier.notifyOwners(
                INBOX_TYPE,
                "Cần xem lại giá bán · " + name,
                body,
                productLink(productId));
    }

    /** Việc inbox: mỗi sản phẩm gần đây có LSX xong mà giá niêm yết vẫn thấp hơn gợi ý/vốn. */
    public List<OwnerInboxItemResponse> inboxItems() {
        List<ProductionOrder> recent = productionOrderRepository
                .findByStatusOrderByIdDesc(ProductionOrderStatus.COMPLETED, PageRequest.of(0, INBOX_SCAN))
                .getContent();
        Map<Long, OwnerInboxItemResponse> byProduct = new LinkedHashMap<>();
        Set<Long> seen = new HashSet<>();
        for (ProductionOrder order : recent) {
            if (order.getProduct() == null || order.getProduct().getId() == null) {
                continue;
            }
            Long productId = order.getProduct().getId();
            if (!seen.add(productId)) {
                continue;
            }
            ProductVariant anchor = anchorVariant(order);
            if (anchor == null) {
                continue;
            }
            try {
                var suggestion = sellPriceSuggestionService.suggest(anchor.getId(), SellPriceCostSource.WAC);
                BigDecimal list = suggestion.currentListPrice();
                BigDecimal cost = suggestion.unitCost();
                BigDecimal suggested = suggestion.suggestedListPrice();
                if (!needsReview(list, cost, suggested)) {
                    continue;
                }
                String name = order.getProduct().getName() == null
                        ? suggestion.sku()
                        : order.getProduct().getName();
                Instant at = order.getUpdatedAt() != null ? order.getUpdatedAt() : Instant.EPOCH;
                byProduct.put(
                        productId,
                        new OwnerInboxItemResponse(
                                INBOX_TYPE,
                                "Giá bán thấp hơn vốn/gợi ý · " + name,
                                null,
                                order.getCode(),
                                productId,
                                at,
                                productLink(productId)));
            } catch (RuntimeException ignored) {
                // Thiếu WAC / chưa SX — bỏ qua, không làm hỏng cả inbox.
            }
            if (byProduct.size() >= INBOX_MAX) {
                break;
            }
        }
        List<OwnerInboxItemResponse> items = new ArrayList<>(byProduct.values());
        items.sort(Comparator.comparing(
                OwnerInboxItemResponse::createdAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return items;
    }

    private ProductVariant anchorVariant(ProductionOrder order) {
        if (order.getFinishedVariant() != null) {
            return productVariantRepository
                    .findWithProductAndCategoryById(order.getFinishedVariant().getId())
                    .orElse(order.getFinishedVariant());
        }
        Long productId = order.getProduct().getId();
        List<ProductVariant> variants = productVariantRepository.findByProduct_IdOrderByIdAsc(productId);
        return variants.stream()
                .filter(ProductVariant::isActive)
                .filter(PackSizes::isOneKg)
                .findFirst()
                .or(() -> variants.stream().filter(ProductVariant::isActive).findFirst())
                .orElse(null);
    }

    private BigDecimal suggestedForTray(ProductVariant variant, BigDecimal suggestedOneKg) {
        if (suggestedOneKg == null || suggestedOneKg.signum() <= 0) {
            return null;
        }
        if (PackSizes.isHalfKg(variant)) {
            return appConfigService.halfKgSellPrice(suggestedOneKg);
        }
        if (PackSizes.isOneKg(variant)) {
            return suggestedOneKg.setScale(0, RoundingMode.HALF_UP);
        }
        BigDecimal kg = PackSizes.trayWeightKg(variant);
        if (kg == null || kg.signum() <= 0) {
            return suggestedOneKg;
        }
        return AppConfigService.roundToThousand(suggestedOneKg.multiply(kg));
    }

    private static String productLink(Long productId) {
        return "/products/" + productId;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String money(BigDecimal v) {
        if (v == null) {
            return "—";
        }
        return VND.format(v.setScale(0, RoundingMode.HALF_UP)) + " đ";
    }
}
