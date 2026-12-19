package com.hbsisms.feature.customer.pricing;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.customer.pricing.dto.PricedLineResponse;
import com.hbsisms.feature.customer.pricing.dto.PricingLineInput;
import com.hbsisms.feature.customer.pricing.dto.PricingRequest;
import com.hbsisms.feature.customer.pricing.dto.PricingResultResponse;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.sales.PriceBasis;
import com.hbsisms.feature.sales.SalesShelfLifePolicy;
import com.hbsisms.feature.sales.SellUnit;
import com.hbsisms.feature.system.AppConfigService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Orchestrates POST /pricing/resolve — dùng {@link PriceResolver} + tồn khả dụng. */
@Service
@Transactional(readOnly = true)
public class PricingService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final PriceResolver priceResolver;
    private final ProductVariantRepository productVariantRepository;
    private final StockRepository stockRepository;
    private final AppConfigService appConfigService;

    public PricingService(
            PriceResolver priceResolver,
            ProductVariantRepository productVariantRepository,
            StockRepository stockRepository,
            AppConfigService appConfigService) {
        this.priceResolver = priceResolver;
        this.productVariantRepository = productVariantRepository;
        this.stockRepository = stockRepository;
        this.appConfigService = appConfigService;
    }

    public PricingResultResponse resolve(PricingRequest request) {
        List<PricedLineResponse> priced = new ArrayList<>(request.lines().size());
        BigDecimal subtotal = ZERO;

        for (PricingLineInput line : request.lines()) {
            PricedLineResponse row = priceLine(request.customerId(), line);
            priced.add(row);
            subtotal = subtotal.add(row.lineTotal());
        }

        BigDecimal discount = moneyOrZero(request.discountTotal());
        BigDecimal shipping = moneyOrZero(request.shippingFee());
        BigDecimal total = subtotal.subtract(discount).add(shipping).max(ZERO);

        return new PricingResultResponse(priced, subtotal, total);
    }

    private PricedLineResponse priceLine(Long customerId, PricingLineInput line) {
        ProductVariant variant = productVariantRepository
                .findById(line.variantId())
                .orElseThrow(() -> ApiException.badRequest("Quy cách không tồn tại"));

        int qtyKhay = toQtyKhay(line.unit(), line.qty(), variant.getPackPerCase());
        ResolvedPrice resolved = priceResolver.resolve(customerId, variant.getId(), qtyKhay);

        boolean manual = line.manualPrice() != null && line.manualPrice().compareTo(BigDecimal.ZERO) >= 0;
        BigDecimal unitPrice = money(manual ? line.manualPrice() : resolved.unitPrice());
        PriceBasis basis = manual ? PriceBasis.MANUAL : resolved.priceBasis();
        BigDecimal lineTotal = unitPrice
                .multiply(BigDecimal.valueOf(qtyKhay))
                .setScale(0, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.HALF_UP);

        LocalDate minExpDate =
                SalesShelfLifePolicy.minExpDate(LocalDate.now(), appConfigService.onlineMinShelfLifeDays());
        long available = stockRepository.sumAvailableByVariantExcludingExpired(variant.getId(), minExpDate);
        long shortfall = Math.max(0L, (long) qtyKhay - available);
        BigDecimal listUnitPrice = manual ? null : resolved.listUnitPrice();
        BigDecimal discountPercent = manual ? null : resolved.discountPercent();
        return new PricedLineResponse(
                variant.getId(),
                line.unit(),
                line.qty(),
                qtyKhay,
                unitPrice,
                basis,
                lineTotal,
                available,
                shortfall,
                listUnitPrice,
                discountPercent);
    }

    public static int toQtyKhay(SellUnit unit, int qty, short packPerCase) {
        if (qty <= 0) {
            throw ApiException.badRequest("Số lượng phải là số nguyên dương");
        }
        if (unit == SellUnit.CASE) {
            int packs = packPerCase <= 0 ? 1 : packPerCase;
            return Math.multiplyExact(qty, packs);
        }
        return qty;
    }

    private static BigDecimal moneyOrZero(BigDecimal value) {
        return value == null ? ZERO : money(value);
    }

    private static BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
