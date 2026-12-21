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

    /**
     * Chỉ nhắc khi giá đang bán thấp hơn giá vốn bình quân (bán lỗ). Giá bán còn lãi nhưng thấp hơn mức
     * lãi mong muốn thì không nhắc — Owner vẫn tự mở "Gợi ý giá bán" khi cần.
     */
    public static boolean needsReview(BigDecimal listPrice, BigDecimal unitCost) {
        BigDecimal cost = nz(unitCost);
        return cost.signum() > 0 && nz(listPrice).compareTo(cost) < 0;
    }

    /** ĐG bình quân thành phẩm quy đổi 1 kg hiện hành (null nếu chưa có) — gọi TRƯỚC khi nhập lô mới. */
    public BigDecimal currentWacOneKg(Long variantId) {
        if (variantId == null) {
            return null;
        }
        try {
            return sellPriceSuggestionService
                    .suggest(variantId, SellPriceCostSource.WAC)
                    .unitCost();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String percentChange(BigDecimal before, BigDecimal after) {
        if (before == null || after == null || before.signum() <= 0) {
            return "";
        }
        BigDecimal pct = after.subtract(before)
                .multiply(new BigDecimal("100"))
                .divide(before, 1, RoundingMode.HALF_UP);
        return " (" + (pct.signum() >= 0 ? "+" : "") + pct.toPlainString().replace('.', ',') + "%)";
    }

    /**
     * Sau nhập TP: so giá đang bán với gợi ý theo ĐG bình quân tồn kho (cùng nguồn với modal
     * "Gợi ý giá bán" và inbox). Chỉ nhắc khi giá bán thấp hơn vốn BQ; còn lãi thì không nhắc.
     * Truyền sẵn productId/name/code — tránh lazy sau {@code clearAutomatically} khi đóng LSX.
     */
    public void notifyAfterFinishedReceipt(
            Long productId,
            String productName,
            String orderCode,
            List<ProductVariant> variants,
            BigDecimal wacOneKgBefore) {
        if (productId == null || variants == null || variants.isEmpty()) {
            return;
        }
        ProductVariant anchor = variants.stream().filter(v -> v != null).findFirst().orElse(null);
        if (anchor == null) {
            return;
        }
        var wac = sellPriceSuggestionService.suggest(anchor.getId(), SellPriceCostSource.WAC);
        BigDecimal wacOneKg = wac.unitCost();
        BigDecimal suggestedOneKg = wac.suggestedListPrice();

        ProductVariant reviewVariant = null;
        BigDecimal reviewSuggest = null;
        BigDecimal reviewWacTray = null;
        for (ProductVariant variant : variants) {
            if (variant == null) {
                continue;
            }
            BigDecimal wacTray = trayCost(variant, wacOneKg);
            if (needsReview(variant.getListPrice(), wacTray)) {
                reviewVariant = variant;
                reviewSuggest = suggestedForTray(variant, suggestedOneKg);
                reviewWacTray = wacTray;
            }
        }

        String name = productName == null || productName.isBlank() ? "sản phẩm" : productName;
        String code = orderCode == null ? "" : orderCode;
        if (reviewVariant != null) {
            BigDecimal wacTrayBefore = trayCost(reviewVariant, wacOneKgBefore);
            String movement;
            if (wacTrayBefore != null && wacTrayBefore.compareTo(reviewWacTray) != 0) {
                movement = (reviewWacTray.compareTo(wacTrayBefore) > 0 ? "tăng" : "giảm")
                        + " từ "
                        + money(wacTrayBefore)
                        + " lên "
                        + money(reviewWacTray)
                        + percentChange(wacTrayBefore, reviewWacTray);
            } else {
                movement = "hiện " + money(reviewWacTray);
            }
            String body = "Giá vốn bình quân "
                    + name
                    + " · "
                    + packName(reviewVariant)
                    + " "
                    + movement
                    + " sau lệnh "
                    + code
                    + ", cao hơn giá đang bán "
                    + money(reviewVariant.getListPrice())
                    + ". Giá gợi ý với lãi "
                    + wac.markupPercent()
                    + "% là "
                    + money(reviewSuggest)
                    + ". Mở sản phẩm để xem và Áp dụng nếu cần.";
            ownerNotifier.notifyOwners(INBOX_TYPE, "Cần xem lại giá bán · " + name, body, productLink(productId));
        }
    }

    private static BigDecimal trayCost(ProductVariant variant, BigDecimal oneKgCost) {
        if (oneKgCost == null) {
            return null;
        }
        BigDecimal kg = PackSizes.trayWeightKg(variant);
        if (kg == null || kg.signum() <= 0) {
            return oneKgCost;
        }
        return oneKgCost.multiply(kg).setScale(2, RoundingMode.HALF_UP);
    }

    private static String packName(ProductVariant variant) {
        String label = variant.getPackLabel();
        return label == null || label.isBlank() ? variant.getSku() : label;
    }

    /** Việc inbox: mỗi sản phẩm gần đây có LSX xong mà giá niêm yết thấp hơn giá vốn bình quân. */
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
                if (!needsReview(list, cost)) {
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
                                "Giá bán thấp hơn giá vốn · " + name,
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
