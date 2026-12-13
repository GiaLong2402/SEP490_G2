package com.hbsisms.feature.production;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductRepository;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.inventory.GoodsReceiptService;
import com.hbsisms.feature.inventory.RawMaterialStockService;
import com.hbsisms.feature.production.dto.FinishedPackInput;
import com.hbsisms.feature.production.dto.ProductionOrderCreateRequest;
import com.hbsisms.feature.production.dto.ProductionOrderResponse;
import com.hbsisms.feature.production.dto.ProductionOrderUpdateRequest;
import com.hbsisms.feature.production.dto.TrayPriceResponse;
import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.role.DefaultRoles;
import com.hbsisms.feature.sales.Quote;
import com.hbsisms.feature.sales.SalesOrder;
import com.hbsisms.feature.sales.SalesRequest;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.BusinessCodeService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.system.StaffNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ProductionOrderServiceTest {

    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private ProductionOrderMaterialLineRepository materialLineRepository;
    @Mock
    private ProductionOrderPlannedPackRepository plannedPackRepository;
    @Mock
    private ProductionLeftoverRepository leftoverRepository;
    @Mock
    private MaterialIssueLineRepository materialIssueLineRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductVariantRepository productVariantRepository;
    @Mock
    private BomExplosionService bomExplosionService;
    @Mock
    private MaterialIssueService materialIssueService;
    @Mock
    private GoodsReceiptService goodsReceiptService;
    @Mock
    private RawMaterialStockService rawMaterialStockService;
    @Mock
    private com.hbsisms.feature.costing.CostingService costingService;
    @Mock
    private BusinessCodeService businessCodeService;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private OwnerNotifier ownerNotifier;
    @Mock
    private StaffNotifier staffNotifier;

    private ProductionOrderService service;

    @BeforeEach
    void setUp() {
        service = new ProductionOrderService(
                productionOrderRepository,
                materialLineRepository,
                plannedPackRepository,
                leftoverRepository,
                materialIssueLineRepository,
                productRepository,
                productVariantRepository,
                bomExplosionService,
                materialIssueService,
                goodsReceiptService,
                rawMaterialStockService,
                costingService,
                businessCodeService,
                appConfigService,
                auditLogService,
                userRepository,
                Clock.fixed(Instant.parse("2026-11-23T03:00:00Z"), ZoneOffset.UTC));
        service.setOwnerNotifier(ownerNotifier);
        service.setStaffNotifier(staffNotifier);
        lenient().when(leftoverRepository.findByProductionOrder_IdOrderByIdAsc(anyLong())).thenReturn(List.of());
        lenient()
                .when(plannedPackRepository.findByProductionOrder_IdOrderBySortOrderAscIdAsc(anyLong()))
                .thenReturn(List.of());
        lenient()
                .when(bomExplosionService.explodePackaging(any(), any()))
                .thenReturn(new BomExplosionService.ExplosionResult(List.of(), BigDecimal.ZERO));
        lenient()
                .when(costingService.resolveRawIssueUnitCost(any(), any()))
                .thenAnswer(inv -> {
                    java.math.BigDecimal lot = inv.getArgument(1);
                    return lot == null ? java.math.BigDecimal.ZERO : lot;
                });
        lenient().when(appConfigService.sellPriceMarkupPercent()).thenReturn(30);
        lenient().when(productVariantRepository.findById(21L)).thenAnswer(inv -> {
            Product p = product(10L, "TP-001", "Bánh quy");
            return Optional.of(variant(p, 21L, 1000));
        });
    }

    @Test
    void create_withSufficientStock_returnsDraftAndDu() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-0001");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 100L);
            return o;
        });

        ProductionOrderResponse response = service.create(
                new ProductionOrderCreateRequest(
                        10L,
                        new BigDecimal("100"),
                        LocalDate.of(2026, 11, 28),
                        "mẻ thử",
                        new BigDecimal("500000"),
                        null,
                        packsOneKg(new BigDecimal("100"))),
                1L);

        assertThat(response.code()).isEqualTo("LSX-2026-0001");
        assertThat(response.status()).isEqualTo(ProductionOrderStatus.DRAFT);
        assertThat(response.allMaterialsSufficient()).isTrue();
        assertThat(response.materials()).hasSize(1);
        assertThat(response.materials().get(0).stockStatus()).isEqualTo("Đủ");
        assertThat(response.estimatedMaterialCost()).isEqualByComparingTo("1000");
    }

    @Test
    void create_estimatedMaterialCost_includesPackaging() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-0001b");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));
        when(bomExplosionService.explodePackaging(eq(10L), eq(new BigDecimal("100"))))
                .thenReturn(new BomExplosionService.ExplosionResult(List.of(), new BigDecimal("250.50")));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 100L);
            return o;
        });

        ProductionOrderResponse response = service.create(
                new ProductionOrderCreateRequest(
                        10L,
                        new BigDecimal("100"),
                        null,
                        null,
                        null,
                        null,
                        packsOneKg(new BigDecimal("100"))),
                1L);

        // NVL 1000 + VT đóng gói 250.50 (khớp Giá vốn tạm bước 1)
        assertThat(response.estimatedMaterialCost()).isEqualByComparingTo("1250.50");
        assertThat(response.materials()).hasSize(1);
    }

    @Test
    void create_withShortage_stillSavesDraftAsThieu() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-0002");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(false, "42"));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 101L);
            return o;
        });

        ProductionOrderResponse response = service.create(
                new ProductionOrderCreateRequest(
                        10L, new BigDecimal("100"), null, null, null, null, packsOneKg(new BigDecimal("100"))),
                null);

        assertThat(response.status()).isEqualTo(ProductionOrderStatus.DRAFT);
        assertThat(response.allMaterialsSufficient()).isFalse();
        assertThat(response.materials().get(0).stockStatus()).isEqualTo("Thiếu");
    }

    @Test
    void create_whenBomHasComponent_propagates400() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(bomExplosionService.explode(eq(10L), any()))
                .thenThrow(ApiException.badRequest("BOM chứa sản phẩm cấu thành — hiện chỉ hỗ trợ nguyên liệu thô"));

        assertThatThrownBy(() -> service.create(
                        new ProductionOrderCreateRequest(
                                10L, BigDecimal.ONE, null, null, null, null, packsOneKg(BigDecimal.ONE)),
                        null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(productionOrderRepository, never()).save(any());
    }

    @Test
    void create_whenBomEmpty_propagates400() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(bomExplosionService.explode(eq(10L), any()))
                .thenThrow(ApiException.badRequest("Sản phẩm chưa có định mức nguyên liệu (BOM)"));

        assertThatThrownBy(() -> service.create(
                        new ProductionOrderCreateRequest(
                                10L, BigDecimal.ONE, null, null, null, null, packsOneKg(BigDecimal.ONE)),
                        null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("BOM");
    }

    @Test
    void approve_whenAllSufficient_createsPendingMaterialIssue() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));
        MaterialIssue issue = new MaterialIssue();
        ReflectionTestUtils.setField(issue, "id", 50L);
        issue.setCode("PX-2026-0001");
        issue.setStatus(MaterialIssueStatus.PENDING);
        when(materialIssueService.createPendingFromOrder(any(), any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            o.setMaterialIssue(issue);
            issue.setProductionOrder(o);
            return issue;
        });

        ProductionOrderResponse response = service.approve(100L, 1L);

        assertThat(response.status()).isEqualTo(ProductionOrderStatus.APPROVED);
        assertThat(response.materialIssueCode()).isEqualTo("PX-2026-0001");
        verify(materialIssueService).createPendingFromOrder(order, 1L);
    }

    @Test
    void approve_whenShortage_returns409AndDoesNotCreateIssue() {
        ProductionOrder order = draftOrder(false);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(false, "42"));

        assertThatThrownBy(() -> service.approve(100L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("Không đủ nguyên liệu");
        verify(materialIssueService, never()).createPendingFromOrder(any(), anyLong());
    }

    @Test
    void approve_whenNotDraft_returns409() {
        ProductionOrder order = draftOrder(true);
        order.setStatus(ProductionOrderStatus.APPROVED);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.approve(100L, 1L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(bomExplosionService, never()).explode(anyLong(), any());
    }

    @Test
    void update_draft_recomputesBom() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "84"));

        ProductionOrderResponse response = service.update(
                100L,
                new ProductionOrderUpdateRequest(
                        new BigDecimal("200"), null, "sửa", null, null, packsOneKg(new BigDecimal("200"))),
                null);

        assertThat(response.plannedQty()).isEqualByComparingTo("200");
        verify(bomExplosionService).explode(10L, new BigDecimal("200"));
        assertThat(response.materials().get(0).requiredQty()).isEqualByComparingTo("84");
    }

    /** Hôm nay (clock cố định) = 23/11/2026. */
    @Test
    void get_preorderDraftWithoutDueDate_suggestsOneDayBeforePromised() {
        ProductionOrder order = preorderDraft(LocalDate.of(2026, 11, 26));
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));

        ProductionOrderResponse response = service.get(100L);

        assertThat(response.plannedDueDate()).isNull();
        assertThat(response.suggestedDueDate()).isEqualTo(LocalDate.of(2026, 11, 25));
    }

    @Test
    void update_preorderDue_mustBeBeforePromised() {
        ProductionOrder order = preorderDraft(LocalDate.of(2026, 11, 26));
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));

        assertThatThrownBy(() -> service.update(100L, dueOnly(LocalDate.of(2026, 11, 26)), null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("26/11/2026");

        assertThat(service.update(100L, dueOnly(LocalDate.of(2026, 11, 25)), null).plannedDueDate())
                .isEqualTo(LocalDate.of(2026, 11, 25));
    }

    @Test
    void update_preorderPromisedToday_acceptsTodayOnly() {
        ProductionOrder order = preorderDraft(LocalDate.of(2026, 11, 23));
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));

        assertThatThrownBy(() -> service.update(100L, dueOnly(LocalDate.of(2026, 11, 24)), null))
                .isInstanceOf(ApiException.class);
        assertThat(service.update(100L, dueOnly(LocalDate.of(2026, 11, 23)), null).plannedDueDate())
                .isEqualTo(LocalDate.of(2026, 11, 23));
    }

    @Test
    void update_preorderPromisedPassed_acceptsFromTodayOnly() {
        ProductionOrder order = preorderDraft(LocalDate.of(2026, 11, 20));
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));

        assertThatThrownBy(() -> service.update(100L, dueOnly(LocalDate.of(2026, 11, 22)), null))
                .isInstanceOf(ApiException.class);

        ProductionOrderResponse response = service.update(100L, dueOnly(LocalDate.of(2026, 11, 23)), null);
        assertThat(response.plannedDueDate()).isEqualTo(LocalDate.of(2026, 11, 23));
        assertThat(response.suggestedDueDate()).isNull();
    }

    private static ProductionOrderUpdateRequest dueOnly(LocalDate due) {
        return new ProductionOrderUpdateRequest(new BigDecimal("100"), due, null, null, null, null);
    }

    private ProductionOrder preorderDraft(LocalDate promised) {
        SalesRequest request = new SalesRequest();
        request.setExpectedDate(promised);
        Quote quote = new Quote();
        quote.setRequest(request);
        SalesOrder salesOrder = new SalesOrder();
        salesOrder.setSourceQuote(quote);
        ProductionOrder order = draftOrder(true);
        order.setSalesOrder(salesOrder);
        return order;
    }

    @Test
    void create_kgEquivalentNotMultipleOfHalf_returns400_withoutSaving() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> service.create(
                        new ProductionOrderCreateRequest(
                                10L,
                                new BigDecimal("1.25"),
                                null,
                                null,
                                null,
                                null,
                                packsOneKg(new BigDecimal("1"))),
                        null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("bội số của 0,5")
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(bomExplosionService, never()).explode(anyLong(), any());
        verify(productionOrderRepository, never()).save(any());
    }

    @Test
    void create_fractionalPhysicalPackQty_returns400() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "1"));

        assertThatThrownBy(() -> service.create(
                        new ProductionOrderCreateRequest(
                                10L,
                                new BigDecimal("1.5"),
                                null,
                                null,
                                null,
                                null,
                                packsOneKg(new BigDecimal("1.5"))),
                        null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("số khay nguyên")
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(productionOrderRepository, never()).save(any());
    }

    @Test
    void create_fiveHalfKgTrays_plannedQtyTwoPointFive_ok() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(productVariantRepository.findById(22L)).thenAnswer(inv -> {
            Product p = product(10L, "TP-001", "Bánh quy");
            return Optional.of(variant(p, 22L, 500));
        });
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-half");
        when(bomExplosionService.explode(eq(10L), eq(new BigDecimal("2.5")))).thenReturn(explosion(true, "3"));
        when(bomExplosionService.explodePackaging(eq(10L), eq(new BigDecimal("5"))))
                .thenReturn(new BomExplosionService.ExplosionResult(List.of(), new BigDecimal("10")));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 200L);
            return o;
        });

        ProductionOrderResponse response = service.create(
                new ProductionOrderCreateRequest(
                        10L,
                        new BigDecimal("2.5"),
                        null,
                        null,
                        null,
                        22L,
                        List.of(new FinishedPackInput(22L, new BigDecimal("5")))),
                null);

        assertThat(response.plannedQty()).isEqualByComparingTo("2.5");
        assertThat(response.estimatedMaterialCost()).isEqualByComparingTo("1010");
        verify(bomExplosionService).explode(10L, new BigDecimal("2.5"));
        verify(bomExplosionService, times(2)).explodePackaging(10L, new BigDecimal("5"));
    }

    @Test
    void update_fractionalTrays_returns400_wholeWithTrailingZerosOk() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "84"));

        assertThatThrownBy(() -> service.update(
                        100L,
                        new ProductionOrderUpdateRequest(
                                new BigDecimal("2.5"), null, null, null, null, packsOneKg(new BigDecimal("2.5"))),
                        null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("số khay nguyên");
        // 2.0000 (cách DB lưu numeric) vẫn là số nguyên.
        assertThat(service.update(
                                100L,
                                new ProductionOrderUpdateRequest(
                                        new BigDecimal("2.0000"),
                                        null,
                                        null,
                                        null,
                                        null,
                                        packsOneKg(new BigDecimal("2"))),
                                null)
                        .plannedQty())
                .isEqualByComparingTo("2");
    }

    @Test
    void update_approved_returns409() {
        ProductionOrder order = draftOrder(true);
        order.setStatus(ProductionOrderStatus.APPROVED);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.update(
                        100L,
                        new ProductionOrderUpdateRequest(
                                BigDecimal.ONE, null, null, null, null, packsOneKg(BigDecimal.ONE)),
                        null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void get_completed_suggestsSellPriceFromUnitCostAndMarkup() {
        ProductionOrder order = draftOrder(true);
        order.setStatus(ProductionOrderStatus.COMPLETED);
        order.setActualQty(new BigDecimal("10"));
        order.setActualMaterialCost(new BigDecimal("100000"));
        order.setActualProductionCost(new BigDecimal("30000")); // ignored — OH tháng lúc khóa sổ
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(appConfigService.sellPriceMarkupPercent()).thenReturn(30);
        when(appConfigService.sellPriceFromUnitCost(any())).thenReturn(new BigDecimal("13000"));

        ProductionOrderResponse response = service.get(100L);

        assertThat(response.unitCost()).isEqualByComparingTo("10000.00");
        assertThat(response.markupPercent()).isEqualTo(30);
        assertThat(response.suggestedSellPrice()).isEqualByComparingTo("13000");
    }

    @Test
    void create_withPacks_setsFinishedVariant() {
        Product product = product(10L, "TP-001", "Chả cá");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-0003");
        when(bomExplosionService.explode(10L, new BigDecimal("6"))).thenReturn(explosion(true, "5"));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        ProductionOrderResponse response = service.create(
                new ProductionOrderCreateRequest(
                        10L, new BigDecimal("6"), null, null, null, null, packsOneKg(new BigDecimal("6"))),
                null);

        assertThat(response.finishedVariantId()).isEqualTo(21L);
        assertThat(response.plannedPacks()).hasSize(1);
        verify(bomExplosionService).explode(10L, new BigDecimal("6"));
        // refreshEstimatedMaterialCost + requirePackagingStock
        verify(bomExplosionService, times(2)).explodePackaging(eq(10L), eq(new BigDecimal("6")));
    }

    @Test
    void create_withoutPacks_returns400() {
        Product product = product(10L, "TP-001", "Chả cá");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(bomExplosionService.explode(10L, BigDecimal.ONE)).thenReturn(explosion(true, "1"));

        assertThatThrownBy(() -> service.create(
                        new ProductionOrderCreateRequest(10L, BigDecimal.ONE, null, null, null, null, null), null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("quy cách khay");
        verify(productionOrderRepository, never()).save(any());
    }

    @Test
    void approve_reExplodesWeightOnly() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(10L, new BigDecimal("100"))).thenReturn(explosion(true, "42"));

        service.approve(100L, null);

        verify(bomExplosionService).explode(10L, new BigDecimal("100"));
    }

    @Test
    void create_notifiesOwnersDraftAwaitingApproval() {
        Product product = product(10L, "TP-001", "Bánh quy");
        when(productRepository.findById(10L)).thenReturn(Optional.of(product));
        when(businessCodeService.nextProductionOrderCode()).thenReturn("LSX-2026-0099");
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "An Kho", DefaultRoles.WAREHOUSE)));
        when(productionOrderRepository.save(any())).thenAnswer(inv -> {
            ProductionOrder o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 99L);
            return o;
        });

        service.create(
                new ProductionOrderCreateRequest(
                        10L, new BigDecimal("10"), null, null, null, null, packsOneKg(new BigDecimal("10"))),
                7L);

        verify(ownerNotifier).notifyOwners(
                eq("production-draft"),
                eq("Lệnh SX chờ duyệt"),
                org.mockito.ArgumentMatchers.contains("LSX-2026-0099"),
                eq("/production-orders/99"));
    }

    @Test
    void approve_notifiesWarehouseStaff() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(bomExplosionService.explode(eq(10L), any())).thenReturn(explosion(true, "42"));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "Chủ Shop", DefaultRoles.OWNER)));
        when(materialIssueService.createPendingFromOrder(any(), any())).thenAnswer(inv -> {
            MaterialIssue issue = new MaterialIssue();
            ReflectionTestUtils.setField(issue, "id", 50L);
            issue.setCode("PX-1");
            issue.setStatus(MaterialIssueStatus.PENDING);
            ProductionOrder o = inv.getArgument(0);
            o.setMaterialIssue(issue);
            return issue;
        });

        service.approve(100L, 1L);

        verify(staffNotifier).notifyRoles(
                eq(List.of(DefaultRoles.WAREHOUSE)),
                eq("production-approved"),
                eq("Lệnh SX đã được duyệt"),
                org.mockito.ArgumentMatchers.contains("đã duyệt"),
                eq("/production-orders/100"));
    }

    private static final String CANCEL_REASON = "Kho thành phẩm còn đủ, không cần làm: còn 20 khay";

    @Test
    void cancel_needsReasonAndNote_thenKeepsThem() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "An Kho", DefaultRoles.WAREHOUSE)));

        for (String missing : new String[] {null, "  ", "Kho thành phẩm còn đủ, không cần làm"}) {
            assertThatThrownBy(() -> service.cancel(100L, missing, 7L))
                    .isInstanceOf(ApiException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.DRAFT);

        var cancelled = service.cancel(100L, " " + CANCEL_REASON + " ", 7L);

        assertThat(cancelled.status()).isEqualTo(ProductionOrderStatus.CANCELLED);
        assertThat(cancelled.cancelReason()).isEqualTo(CANCEL_REASON);
        assertThat(cancelled.cancelledByName()).isEqualTo("An Kho");
        assertThat(cancelled.cancelledAt()).isNotNull();
    }

    @Test
    void cancel_linkedToPreorderWaitingForGoods_isRefusedEvenForOwner() {
        ProductionOrder order = draftOrder(true);
        var salesOrder = new com.hbsisms.feature.sales.SalesOrder();
        salesOrder.setCode("SO-2026-0042");
        salesOrder.setState(com.hbsisms.feature.sales.OrderState.IN_PRODUCTION);
        order.setSalesOrder(salesOrder);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "Chủ Shop", DefaultRoles.OWNER)));

        assertThatThrownBy(() -> service.cancel(100L, CANCEL_REASON, 1L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("SO-2026-0042");
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.DRAFT);

        // Đơn của khách đã hủy thì lệnh không còn bị giữ.
        salesOrder.setState(com.hbsisms.feature.sales.OrderState.CANCELLED);
        assertThat(service.cancel(100L, CANCEL_REASON, 1L).status()).isEqualTo(ProductionOrderStatus.CANCELLED);
    }

    @Test
    void cancel_byOwner_notifiesWarehouse() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "Chủ Shop", DefaultRoles.OWNER)));

        service.cancel(100L, CANCEL_REASON, 1L);

        verify(staffNotifier).notifyRoles(
                eq(List.of(DefaultRoles.WAREHOUSE)),
                eq("production-cancelled"),
                eq("Lệnh SX đã bị từ chối/hủy"),
                org.mockito.ArgumentMatchers.contains("đã hủy"),
                eq("/production-orders/100"));
        verify(ownerNotifier, never()).notifyOwners(any(), any(), any(), any());
    }

    @Test
    void cancel_byWarehouse_notifiesOwners() {
        ProductionOrder order = draftOrder(true);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "An Kho", DefaultRoles.WAREHOUSE)));

        service.cancel(100L, CANCEL_REASON, 7L);

        verify(ownerNotifier).notifyOwners(
                eq("production-cancelled"),
                eq("Lệnh SX đã bị từ chối/hủy"),
                org.mockito.ArgumentMatchers.contains("LSX-2026-0001"),
                eq("/production-orders/100"));
        verify(staffNotifier, never()).notifyRoles(any(), any(), any(), any(), any());
    }

    @Test
    void cancel_approvedByOwner_cancelsPendingIssue() {
        ProductionOrder order = draftOrder(true);
        order.setStatus(ProductionOrderStatus.APPROVED);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "Chủ Shop", DefaultRoles.OWNER)));

        service.cancel(100L, CANCEL_REASON, 1L);

        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.CANCELLED);
        verify(materialIssueService).cancelIfPending(order.getMaterialIssue());
    }

    @Test
    void cancel_approvedByWarehouse_forbidden() {
        ProductionOrder order = draftOrder(true);
        order.setStatus(ProductionOrderStatus.APPROVED);
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "An Kho", DefaultRoles.WAREHOUSE)));

        assertThatThrownBy(() -> service.cancel(100L, CANCEL_REASON, 7L))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(order.getStatus()).isEqualTo(ProductionOrderStatus.APPROVED);
        verify(materialIssueService, never()).cancelIfPending(any());
    }

    private static AppUser user(Long id, String fullName, String roleCode) {
        AppUser user = new AppUser();
        ReflectionTestUtils.setField(user, "id", id);
        user.setFullName(fullName);
        AppRole role = new AppRole();
        ReflectionTestUtils.setField(role, "id", (short) 1);
        ReflectionTestUtils.setField(role, "code", roleCode);
        role.setName(roleCode);
        user.setRole(role);
        return user;
    }

    @Test
    void get_completedHalfKgTray_suggestsOneKgPriceFromCostPerKg() {
        ProductionOrder order = draftOrder(true);
        ProductVariant half = variant(order.getProduct(), 21L, 500);
        ProductVariant oneKg = variant(order.getProduct(), 22L, 1000);
        ProductVariant stopped = variant(order.getProduct(), 23L, 2000);
        stopped.setActive(false);
        half.setListPrice(new BigDecimal("15000"));
        oneKg.setListPrice(new BigDecimal("30000"));
        order.setFinishedVariant(half);
        when(productVariantRepository.findByProduct_IdOrderByIdAsc(10L)).thenReturn(List.of(half, oneKg, stopped));
        order.setStatus(ProductionOrderStatus.COMPLETED);
        // actualQty = quy đổi 1 kg (20 khay 0,5 kg → 10); unitCost lệnh = /kg
        order.setActualQty(new BigDecimal("10"));
        order.setActualMaterialCost(new BigDecimal("100000"));
        order.setActualProductionCost(new BigDecimal("30000")); // ignored
        when(productionOrderRepository.findWithHeaderById(100L)).thenReturn(Optional.of(order));
        // 10.000/kg → giá bán 1 kg 13.000 (UI ×0,5 → khay 0,5 kg)
        when(appConfigService.sellPriceFromUnitCost(argThat(c -> c.compareTo(new BigDecimal("10000.00")) == 0)))
                .thenReturn(new BigDecimal("13000"));

        ProductionOrderResponse response = service.get(100L);

        assertThat(response.unitCost()).isEqualByComparingTo("10000.00");
        assertThat(response.finishedTrayKg()).isEqualByComparingTo("0.5");
        assertThat(response.suggestedSellPrice()).isEqualByComparingTo("13000");
        // Khay 1 kg trước; khay ngừng bán không hiện; giá đang bán giữ nguyên, chỉ kèm giá gợi ý
        assertThat(response.trayPrices()).extracting(TrayPriceResponse::variantId).containsExactly(22L, 21L);
        assertThat(response.trayPrices().get(0).listPrice()).isEqualByComparingTo("30000");
        assertThat(response.trayPrices().get(0).suggestedPrice()).isEqualByComparingTo("13000");
        assertThat(response.trayPrices().get(0).produced()).isFalse();
        assertThat(response.trayPrices().get(1).listPrice()).isEqualByComparingTo("15000");
        assertThat(response.trayPrices().get(1).suggestedPrice()).isEqualByComparingTo("7000");
        assertThat(response.trayPrices().get(1).produced()).isTrue();
    }

    private static ProductVariant variant(Product product, Long id, int grams) {
        ProductVariant v = new ProductVariant();
        ReflectionTestUtils.setField(v, "id", id);
        v.setProduct(product);
        v.setSku("SKU-" + id);
        v.setUnitWeightG(grams);
        v.setActive(true);
        return v;
    }

    private static List<FinishedPackInput> packsOneKg(BigDecimal physicalQty) {
        return List.of(new FinishedPackInput(21L, physicalQty));
    }

    private ProductionOrder draftOrder(boolean sufficient) {
        ProductionOrder order = new ProductionOrder();
        ReflectionTestUtils.setField(order, "id", 100L);
        order.setCode("LSX-2026-0001");
        Product product = product(10L, "TP-001", "Bánh quy");
        order.setProduct(product);
        order.setPlannedQty(new BigDecimal("100"));
        order.setStatus(ProductionOrderStatus.DRAFT);
        order.setEstimatedMaterialCost(new BigDecimal("1000"));
        order.replaceMaterialLines(explosion(sufficient, "42").lines());
        ProductVariant oneKg = variant(product, 21L, 1000);
        order.setFinishedVariant(oneKg);
        ProductionOrderPlannedPack pack = new ProductionOrderPlannedPack();
        pack.setVariant(oneKg);
        pack.setQty(new BigDecimal("100"));
        order.replacePlannedPacks(List.of(pack));
        return order;
    }

    private BomExplosionService.ExplosionResult explosion(boolean sufficient, String required) {
        var raw = new com.hbsisms.feature.inventory.RawMaterial();
        ReflectionTestUtils.setField(raw, "id", 5L);
        raw.setCode("NL-BOT");
        raw.setName("Bột mì");
        raw.setUnit("kg");
        raw.setQtyOnHand(sufficient ? new BigDecimal("100") : new BigDecimal("1"));

        ProductionOrderMaterialLine line = new ProductionOrderMaterialLine();
        line.setRawMaterial(raw);
        line.setBomQtyPerUnit(new BigDecimal("0.42"));
        line.setWastePercent(BigDecimal.ZERO);
        line.setRequiredQty(new BigDecimal(required));
        line.setOnHandQty(raw.getQtyOnHand());
        line.setSufficient(sufficient);
        line.setLineEstimatedCost(new BigDecimal("1000"));
        return new BomExplosionService.ExplosionResult(new ArrayList<>(List.of(line)), new BigDecimal("1000"));
    }

    private static Product product(Long id, String code, String name) {
        Product p = new Product();
        ReflectionTestUtils.setField(p, "id", id);
        p.setCode(code);
        p.setName(name);
        p.setActive(true);
        return p;
    }
}
