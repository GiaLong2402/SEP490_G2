package com.hbsisms.feature.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.dashboard.dto.DashboardSummaryResponse;
import com.hbsisms.feature.inventory.GoodsReceiptLine;
import com.hbsisms.feature.inventory.GoodsReceiptLineRepository;
import com.hbsisms.feature.inventory.Lot;
import com.hbsisms.feature.inventory.Stock;
import com.hbsisms.feature.inventory.StockRepository;
import com.hbsisms.feature.sales.Delivery;
import com.hbsisms.feature.sales.DeliveryRepository;
import com.hbsisms.feature.sales.DeliveryState;
import com.hbsisms.feature.sales.SalesOrderRepository;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.security.AuthUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class DashboardServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Instant FIXED = LocalDate.of(2026, 11, 25).atStartOfDay(ZONE).toInstant();

    @Mock
    private StockRepository stockRepository;
    @Mock
    private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private SalesOrderRepository salesOrderRepository;
    @Mock
    private ApprovalTaskRepository approvalTaskRepository;
    @Mock
    private DeliveryRepository deliveryRepository;

    private DashboardService service;

    @BeforeEach
    void setUp() {
        service = new DashboardService(
                stockRepository,
                goodsReceiptLineRepository,
                appConfigService,
                salesOrderRepository,
                approvalTaskRepository,
                deliveryRepository,
                Clock.fixed(FIXED, ZONE));
    }

    @Test
    void inventoryKpis_valueLowNearExpired() {
        when(appConfigService.lowStockThreshold()).thenReturn(15);
        when(appConfigService.expiryWarningDays()).thenReturn(5);

        Stock ok = stock(1L, "LOT-A", "SKU-1", "Cá basa", 10, 0, LocalDate.of(2026, 12, 1));
        Stock near = stock(2L, "LOT-B", "SKU-2", "Tôm", 4, 0, LocalDate.of(2026, 11, 27));
        Stock expired = stock(3L, "LOT-C", "SKU-2", "Tôm", 0, 3, LocalDate.of(2026, 11, 1));
        when(stockRepository.findAllWithDetails()).thenReturn(List.of(ok, near, expired));

        GoodsReceiptLine costA = new GoodsReceiptLine();
        costA.setLotCode("LOT-A");
        costA.setUnitPrice(new BigDecimal("10000"));
        GoodsReceiptLine costB = new GoodsReceiptLine();
        costB.setLotCode("LOT-B");
        costB.setUnitPrice(new BigDecimal("20000"));
        when(goodsReceiptLineRepository.findCostLinesByLotCodes(anyCollection()))
                .thenReturn(List.of(costA, costB));

        AuthUser actor = new AuthUser(1L, "admin", "admin", Set.of("inventory"));
        DashboardSummaryResponse summary = service.summary(actor);

        assertThat(summary.sales()).isNull();
        assertThat(summary.inventory()).isNotNull();
        assertThat(summary.inventory().inventoryValue()).isEqualByComparingTo("180000.00");
        assertThat(summary.inventory().available()).isEqualTo(14);
        assertThat(summary.inventory().nearExpiryLots()).isEqualTo(1);
        assertThat(summary.inventory().expiredLots()).isEqualTo(1);
        assertThat(summary.inventory().nearExpiry()).extracting(i -> i.lotCode()).containsExactly("LOT-B");
        assertThat(summary.inventory().lowStock())
                .extracting(i -> i.sku())
                .containsExactlyInAnyOrder("SKU-1", "SKU-2");
    }

    @Test
    void lowStock_countsOnlyLotsWithMinSellShelfLife() {
        when(appConfigService.lowStockThreshold()).thenReturn(50);
        when(appConfigService.expiryWarningDays()).thenReturn(5);
        when(appConfigService.onlineMinShelfLifeDays()).thenReturn(15);

        // 49 khay còn 6 ngày HSD (không bán được) + 10 khay còn đủ hạn → chỉ 10 khay bán được.
        Stock shortDated = stock(1L, "LOT-A", "SKU-1", "Mực ống", 49, 0, LocalDate.of(2026, 12, 1));
        Stock fresh = stock(2L, "LOT-B", "SKU-1", "Mực ống", 10, 0, LocalDate.of(2026, 12, 20));
        when(stockRepository.findAllWithDetails()).thenReturn(List.of(shortDated, fresh));

        DashboardSummaryResponse summary =
                service.summary(new AuthUser(1L, "kho", "warehouse", Set.of("inventory")));

        assertThat(summary.inventory().available()).isEqualTo(59);
        assertThat(summary.inventory().lowStock()).singleElement().satisfies(item -> {
            assertThat(item.sku()).isEqualTo("SKU-1");
            assertThat(item.available()).isEqualTo(10);
        });
    }

    private static Stock stock(
            long lotId,
            String lotCode,
            String sku,
            String productName,
            int available,
            int expired,
            LocalDate exp) {
        Product product = new Product();
        product.setName(productName);
        ProductVariant variant = new ProductVariant();
        setId(variant, sku.hashCode() & 0xffff);
        variant.setSku(sku);
        variant.setProduct(product);
        Lot lot = new Lot();
        setId(lot, lotId);
        lot.setLotCode(lotCode);
        lot.setExpDate(exp);
        Stock stock = new Stock();
        stock.setVariant(variant);
        stock.setLot(lot);
        stock.setQtyAvailable(available);
        stock.setQtyHeld(0);
        stock.setQtyQuarantine(0);
        stock.setQtyExpired(expired);
        return stock;
    }

    private static void setId(Object entity, long id) {
        try {
            var f = entity.getClass().getDeclaredField("id");
            f.setAccessible(true);
            f.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** "Giao hàng hôm nay" dùng bộ lọc màn Giao hàng — không lấy thẳng mọi đợt theo ngày (đợt của đơn đã hủy). */
    @Test
    @SuppressWarnings("unchecked")
    void deliveriesToday_usesDeliveryBoardFilter() {
        Delivery ready = new Delivery();
        ready.setCode("DL-2026-0020");
        ready.setState(DeliveryState.READY);
        Delivery done = new Delivery();
        done.setCode("DL-2026-0021");
        done.setState(DeliveryState.DELIVERED);
        when(deliveryRepository.findAll(any(Specification.class), any(Sort.class))).thenReturn(List.of(ready, done));

        DashboardSummaryResponse res = service.summary(new AuthUser(1L, "kho", "warehouse", Set.of("inventory")));

        assertThat(res.deliveries().today()).isEqualTo(2);
        assertThat(res.deliveries().items()).extracting(DashboardSummaryResponse.DeliveryItem::code)
                .containsExactly("DL-2026-0020");
        verify(deliveryRepository, never()).findByScheduledDateOrderByIdAsc(any());
    }
}
