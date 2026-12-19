package com.hbsisms.feature.catalog;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.text.Strings;
import com.hbsisms.feature.catalog.dto.TierInput;
import com.hbsisms.feature.catalog.dto.VariantOptionResponse;
import com.hbsisms.feature.catalog.dto.VariantRequest;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.sales.SalesShelfLifePolicy;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class VariantService {

    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
    private final VolumeTierRepository volumeTierRepository;
    private final StockRepository stockRepository;
    private final AppConfigService appConfigService;

    public VariantService(
            ProductRepository productRepository,
            ProductVariantRepository productVariantRepository,
            VolumeTierRepository volumeTierRepository,
            StockRepository stockRepository,
            AppConfigService appConfigService) {
        this.productRepository = productRepository;
        this.productVariantRepository = productVariantRepository;
        this.volumeTierRepository = volumeTierRepository;
        this.stockRepository = stockRepository;
        this.appConfigService = appConfigService;
    }

    /** Dropdown đơn/POS: kèm số khay bán được (lô còn đủ HSD tối thiểu). */
    public List<VariantOptionResponse> listOptions() {
        LocalDate minExpDate =
                SalesShelfLifePolicy.minExpDate(LocalDate.now(), appConfigService.onlineMinShelfLifeDays());
        return productVariantRepository.findAll(Sort.by("id")).stream()
                .filter(ProductVariant::isActive)
                .map(v -> VariantOptionResponse.from(
                        v, stockRepository.sumAvailableByVariantExcludingExpired(v.getId(), minExpDate)))
                .toList();
    }

    @Transactional
    public void create(Long productId, VariantRequest request) {
        Product product = productRepository
                .findById(productId)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy sản phẩm"));

        String sku = requireSku(request.sku());
        String packLabel = requirePackLabel(request.packLabel());
        // Tạo mới cho phép 0 (chưa có giá); nhập TP từ LSX không tự ghi giá (Inter 5 #6).
        BigDecimal listPrice = normalizeListPrice(request.listPrice());
        short packPerCase = requirePackPerCase(request.packPerCase());
        assertSkuAvailable(sku, null);

        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        apply(variant, sku, packLabel, listPrice, packPerCase, request);
        ProductVariant saved = productVariantRepository.save(variant);
        replaceTiers(saved, request.tiers());
    }

    @Transactional
    public void update(Long id, VariantRequest request) {
        ProductVariant variant = productVariantRepository
                .findWithProductById(id)
                .orElseThrow(() -> ApiException.notFound("Không tìm thấy quy cách"));

        String sku = requireSku(request.sku());
        String packLabel = requirePackLabel(request.packLabel());
        // Không cho sửa giá tay; nhập TP từ LSX chỉ gợi ý giá, không tự ghi (Inter 5 #6: Chủ áp dụng).
        BigDecimal listPrice = variant.getListPrice() == null ? BigDecimal.ZERO : variant.getListPrice();
        short packPerCase = requirePackPerCase(request.packPerCase());
        assertSkuAvailable(sku, id);

        apply(variant, sku, packLabel, listPrice, packPerCase, request);
        productVariantRepository.save(variant);
        replaceTiers(variant, request.tiers());
    }

    private void apply(
            ProductVariant variant,
            String sku,
            String packLabel,
            BigDecimal listPrice,
            short packPerCase,
            VariantRequest request) {
        variant.setSku(sku);
        variant.setPackLabel(packLabel);
        variant.setUnitWeightG(normalizeWeight(request.unitWeightG()));
        variant.setListPrice(listPrice);
        variant.setPackPerCase(packPerCase);
        variant.setBarcode(Strings.trimToNull(request.barcode()));
        variant.setActive(Boolean.TRUE.equals(request.isActive()));
    }

    void replaceTiers(ProductVariant variant, List<TierInput> rawTiers) {
        volumeTierRepository.deleteByVariant_Id(variant.getId());
        // Flush so DELETE hits DB before INSERT — otherwise uk_tier_variant_qty fires.
        volumeTierRepository.flush();
        List<TierInput> tiers = rawTiers == null ? List.of() : rawTiers;
        if (tiers.isEmpty()) {
            return;
        }

        List<TierInput> sorted = new ArrayList<>(tiers);
        sorted.sort(Comparator.comparingInt(t -> t.minQtyKhay() == null ? 0 : t.minQtyKhay()));

        Set<Integer> seenQty = new HashSet<>();
        BigDecimal previousDiscount = BigDecimal.ZERO;
        // Chiết khấu số lượng thực tế chỉ vài % trên niêm yết (max 5%).
        BigDecimal maxDiscount = new BigDecimal("5");
        for (TierInput tier : sorted) {
            int minQty = tier.minQtyKhay() == null ? 0 : tier.minQtyKhay();
            if (minQty <= 0) {
                throw ApiException.badRequest("Mỗi bậc cần số khay lớn hơn 0");
            }
            if (!seenQty.add(minQty)) {
                throw ApiException.badRequest("Các bậc số lượng không được trùng nhau");
            }
            BigDecimal discountPercent = tier.discountPercent();
            if (discountPercent == null
                    || discountPercent.compareTo(BigDecimal.ZERO) <= 0
                    || discountPercent.compareTo(maxDiscount) > 0) {
                throw ApiException.badRequest("Mỗi bậc cần % giảm lớn hơn 0 và tối đa 5");
            }
            if (discountPercent.compareTo(previousDiscount) < 0) {
                throw ApiException.badRequest("% giảm bậc sau phải lớn hơn hoặc bằng bậc trước");
            }

            VolumeTier row = new VolumeTier();
            row.setVariant(variant);
            row.setMinQtyKhay(minQty);
            row.setDiscountPercent(discountPercent);
            volumeTierRepository.save(row);
            previousDiscount = discountPercent;
        }
    }

    private void assertSkuAvailable(String sku, Long excludeId) {
        boolean taken = excludeId == null
                ? productVariantRepository.existsBySkuIgnoreCase(sku)
                : productVariantRepository.existsBySkuIgnoreCaseAndIdNot(sku, excludeId);
        if (taken) {
            throw ApiException.conflict("SKU " + sku + " đã tồn tại");
        }
    }

    private static String requireSku(String sku) {
        String trimmed = Strings.trimToNull(sku);
        if (trimmed == null) {
            throw ApiException.badRequest("Vui lòng nhập SKU");
        }
        return trimmed;
    }

    private static String requirePackLabel(String packLabel) {
        String trimmed = Strings.trimToNull(packLabel);
        if (trimmed == null) {
            throw ApiException.badRequest("Vui lòng nhập quy cách");
        }
        return trimmed;
    }

    /** Cho phép 0 khi chưa sản xuất; từ chối số âm. */
    private static BigDecimal normalizeListPrice(BigDecimal listPrice) {
        if (listPrice == null) {
            return BigDecimal.ZERO;
        }
        if (listPrice.compareTo(BigDecimal.ZERO) < 0) {
            throw ApiException.badRequest("Giá niêm yết không hợp lệ");
        }
        return listPrice;
    }

    private static short requirePackPerCase(Integer packPerCase) {
        if (packPerCase == null || packPerCase < 1) {
            throw ApiException.badRequest("Số khay / thùng phải từ 1 trở lên");
        }
        if (packPerCase > Short.MAX_VALUE) {
            throw ApiException.badRequest("Số khay / thùng quá lớn");
        }
        return packPerCase.shortValue();
    }

    private static Integer normalizeWeight(Integer unitWeightG) {
        if (unitWeightG == null) {
            return null;
        }
        if (unitWeightG < 0) {
            throw ApiException.badRequest("Khối lượng không hợp lệ");
        }
        return unitWeightG;
    }
}
