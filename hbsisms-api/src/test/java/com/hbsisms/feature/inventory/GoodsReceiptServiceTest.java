package com.hbsisms.feature.inventory;

import com.hbsisms.feature.role.AppRole;
import com.hbsisms.feature.system.AuditLog;
import com.hbsisms.feature.inventory.dto.ReceiptDetailResponse;
import com.hbsisms.feature.inventory.dto.ReceiptLineResponse;
import com.hbsisms.feature.inventory.dto.ReceiptVarianceNoteRequest;
import com.hbsisms.feature.inventory.dto.ReceiptExcessRequest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.catalog.Product;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.catalog.ProductVariantRepository;
import com.hbsisms.feature.inventory.dto.FinishedReceiptLineRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptLineRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptLotRequest;
import com.hbsisms.feature.inventory.dto.ReceiptItemResponse;
import com.hbsisms.feature.production.MaterialIssue;
import com.hbsisms.feature.production.ProductionOrder;
import com.hbsisms.feature.production.ProductionOrderRepository;
import com.hbsisms.feature.production.ProductionOrderStatus;
import com.hbsisms.feature.supplier.Supplier;
import com.hbsisms.feature.supplier.SupplierService;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.feature.system.AuditLogService;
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
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class GoodsReceiptServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-23T03:00:00Z");

    @Mock
    private GoodsReceiptRepository goodsReceiptRepository;
    @Mock
    private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Mock
    private StockLedgerRepository stockLedgerRepository;
    @Mock
    private ProductVariantRepository productVariantRepository;
    @Mock
    private LocationRepository locationRepository;
    @Mock
    private LotRepository lotRepository;
    @Mock
    private RawMaterialRepository rawMaterialRepository;
    @Mock
    private RawMaterialStockService rawMaterialStockService;
    @Mock
    private StockService stockService;
    @Mock
    private ProductionOrderRepository productionOrderRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AppConfigService appConfigService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SupplierService supplierService;

    private GoodsReceiptService service;
    private Supplier supplier;
    private ProductVariant variant;
    private Location location;
    private AppUser actor;

    @BeforeEach
    void setUp() {
        service = new GoodsReceiptService(
                goodsReceiptRepository,
                goodsReceiptLineRepository,
                stockLedgerRepository,
                productVariantRepository,
                locationRepository,
                lotRepository,
                rawMaterialRepository,
                rawMaterialStockService,
                stockService,
                productionOrderRepository,
                userRepository,
                org.mockito.Mockito.mock(com.hbsisms.feature.sales.PreorderFulfillmentService.class),
                appConfigService,
                auditLogService,
                supplierService,
                Clock.fixed(NOW, ZoneOffset.UTC));
        supplier = new Supplier();
        setId(supplier, 2L);
        supplier.setCode("NCC-002");
        supplier.setName("Chợ đầu mối");
        supplier.setGoodsGroups(java.util.EnumSet.allOf(com.hbsisms.feature.supplier.GoodsGroup.class));
        lenient().when(supplierService.requireActive(2L)).thenReturn(supplier);
        lenient().when(appConfigService.sellPriceMarkupPercent()).thenReturn(30);
        lenient().when(appConfigService.rawReceiptTolerance()).thenReturn(QtyTolerance.DEFAULT);
        lenient().when(appConfigService.rawReceiptMaxLateDays()).thenReturn(2);
        lenient().when(appConfigService.rawReceiptMinShelfLife()).thenReturn(MinShelfLife.DEFAULT);
        Product product = new Product();
        product.setName("Tôm");
        variant = new ProductVariant();
        setId(variant, 1L);
        variant.setSku("TOM-1");
        variant.setProduct(product);
        location = new Location();
        setId(location, 10L);
        location.setCode("A-01");
        actor = new AppUser();
        setId(actor, 1L);
        actor.setFullName("Thủ kho");
    }

    // ---- Lô / HSD / vị trí của phiếu TP đã nhập (màn Hoàn thành lệnh SX) ----

    @Test
    void finishedPutAway_readsLotExpFromLine_andLocationFromInLedger() {
        Warehouse warehouse = new Warehouse();
        warehouse.setName("Kho thành phẩm");
        location.setZone("Tôm");
        location.setWarehouse(warehouse);
        GoodsReceiptLine line = new GoodsReceiptLine();
        line.setProductVariant(variant);
        line.setQtyReceived(BigDecimal.valueOf(2));
        line.setLotCode("LOT-261125-01");
        line.setExpDate(LocalDate.of(2026, 12, 25));
        StockLedger hold = new StockLedger();
        hold.setEntryType(LedgerEntryType.HOLD);
        hold.setLocation(new Location());
        StockLedger in = new StockLedger();
        in.setEntryType(LedgerEntryType.IN);
        in.setLocation(location);
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(39L)).thenReturn(List.of(line));
        when(stockLedgerRepository.findByRefTypeAndRefIdForAllocation("goods_receipt", 39L))
                .thenReturn(List.of(hold, in));

        var result = service.finishedPutAway(39L);

        assertThat(result.lotCode()).isEqualTo("LOT-261125-01");
        assertThat(result.expDate()).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(result.locationCode()).isEqualTo("A-01");
        assertThat(result.locationZone()).isEqualTo("Tôm");
        assertThat(result.warehouseName()).isEqualTo("Kho thành phẩm");
    }

    @Test
    void finishedPutAway_pendingReceiptOrNullId_returnsNull() {
        GoodsReceiptLine pending = new GoodsReceiptLine();
        pending.setProductVariant(variant);
        pending.setQtyExpected(BigDecimal.valueOf(2));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(40L)).thenReturn(List.of(pending));

        assertThat(service.finishedPutAway(40L)).isNull();
        assertThat(service.finishedPutAway(null)).isNull();
        verify(stockLedgerRepository, never()).findByRefTypeAndRefIdForAllocation(anyString(), any());
    }

    // ---- Thành phẩm: giữ nguyên hành vi nhập ngay ----

    @Test
    void createFinished_callsReceiveInPerLineWithReceiptRef_andIsCompleted() {
        lenient().when(goodsReceiptRepository.findMaxPnCode()).thenReturn(Optional.empty());
        lenient().when(goodsReceiptRepository.saveAndFlush(any(GoodsReceipt.class))).thenAnswer(inv -> {
            GoodsReceipt g = inv.getArgument(0);
            setId(g, 5L);
            return g;
        });
        lenient().when(productVariantRepository.findWithProductById(1L)).thenReturn(Optional.of(variant));
        lenient().when(locationRepository.findById(10L)).thenReturn(Optional.of(location));
        lenient().when(lotRepository.findByLotCodeIgnoreCase("LOT-A")).thenReturn(Optional.empty());
        lenient().when(lotRepository.saveAndFlush(any(Lot.class))).thenAnswer(inv -> {
            Lot lot = inv.getArgument(0);
            setId(lot, 7L);
            return lot;
        });
        lenient().when(stockService.receiveIn(any())).thenReturn(new Stock());
        lenient().when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        assertStatus(
                () -> service.create(
                        new GoodsReceiptRequest(
                                ReceiptType.FINISHED,
                                "Xưởng demo",
                                null,
                                List.of(new FinishedReceiptLineRequest(
                                        1L, "LOT-A", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), 10L, 15)),
                                null,
                                null),
                        1L),
                HttpStatus.BAD_REQUEST,
                "Không tạo phiếu nhập thành phẩm");
        verify(stockService, never()).receiveIn(any());
    }

    @Test
    void createFinished_rejectsEmptyLines() {
        assertStatus(
                () -> service.create(
                        new GoodsReceiptRequest(ReceiptType.FINISHED, "Nguồn", null, List.of(), null, null), null),
                HttpStatus.BAD_REQUEST,
                "Không tạo phiếu nhập thành phẩm");
    }

    // ---- Inter 1 dòng 46: tạo phiếu NVL chờ nhập ----

    @Test
    void createRaw_isPending_savesLines_andDoesNotTouchStock() {
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        RawMaterial salt = material(4L, "Muối", "bao");
        when(goodsReceiptRepository.findMaxPnCode()).thenReturn(Optional.of("PN-0012"));
        stubSaveAndFlush(9L);
        when(rawMaterialRepository.findById(3L)).thenReturn(Optional.of(ice));
        when(rawMaterialRepository.findById(4L)).thenReturn(Optional.of(salt));
        when(goodsReceiptLineRepository.saveAll(any())).thenAnswer(inv -> {
            List<GoodsReceiptLine> lines = new ArrayList<>(inv.getArgument(0));
            for (int i = 0; i < lines.size(); i++) {
                setId(lines.get(i), 100L + i);
            }
            return lines;
        });

        GoodsReceiptResponse created = service.create(
                new GoodsReceiptRequest(
                        ReceiptType.RAW,
                        null,
                        "Giao sáng",
                        null,
                        List.of(
                                new RawReceiptLineRequest(3L, new BigDecimal("12.5")),
                                new RawReceiptLineRequest(4L, new BigDecimal("2"))),
                        LocalDate.of(2026, 11, 25),
                        2L,
                        null),
                null);

        assertThat(created.supplierId()).isEqualTo(2L);
        assertThat(created.supplierCode()).isEqualTo("NCC-002");
        assertThat(created.supplierName()).isEqualTo("Chợ đầu mối");
        assertThat(created.source()).isEqualTo("Chợ đầu mối");
        assertThat(created.forProductionOrderId()).isNull();

        assertThat(created.code()).isEqualTo("PN-0013");
        assertThat(created.status()).isEqualTo(ReceiptStatus.PENDING);
        assertThat(created.expectedDate()).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(created.note()).isEqualTo("Giao sáng");
        assertThat(created.totalAmount()).isNull();
        assertThat(created.lines()).hasSize(2);
        assertThat(created.lines().get(0).rawMaterialName()).isEqualTo("Đá lạnh");
        assertThat(created.lines().get(0).qtyExpected()).isEqualByComparingTo("12.5");
        assertThat(created.lines().get(0).qtyReceived()).isNull();
        assertThat(created.items()).extracting(ReceiptItemResponse::name).containsExactly("Đá lạnh", "Muối");
        // Chưa cộng tồn: không gọi nhập lô, tồn NVL giữ nguyên.
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(ice.getQtyOnHand()).isEqualByComparingTo("0");
        verify(auditLogService).record(isNull(), eq("create"), eq("goods_receipt"), eq(9L), anyMap());
    }

    @Test
    void createRaw_rejectsDuplicateMaterialZeroQtyAndInactiveMaterial() {
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        RawMaterial old = material(5L, "Bao cũ", "cái");
        old.setActive(false);
        when(goodsReceiptRepository.findMaxPnCode()).thenReturn(Optional.empty());
        when(rawMaterialRepository.findById(3L)).thenReturn(Optional.of(ice));
        when(rawMaterialRepository.findById(5L)).thenReturn(Optional.of(old));

        assertStatus(() -> service.create(rawRequest(List.of(
                        new RawReceiptLineRequest(3L, BigDecimal.ONE), new RawReceiptLineRequest(3L, BigDecimal.TEN))), null),
                HttpStatus.BAD_REQUEST, "một dòng");
        assertStatus(() -> service.create(rawRequest(List.of(new RawReceiptLineRequest(3L, BigDecimal.ZERO))), null),
                HttpStatus.BAD_REQUEST, "lớn hơn 0");
        assertStatus(() -> service.create(rawRequest(List.of(new RawReceiptLineRequest(5L, BigDecimal.ONE))), null),
                HttpStatus.CONFLICT, "ngừng dùng");
        assertStatus(() -> service.create(rawRequest(List.of()), null), HttpStatus.BAD_REQUEST, "ít nhất một dòng");
        verify(goodsReceiptRepository, never()).saveAndFlush(any());
    }

    @Test
    void createRaw_rejectsMaterialOutsideSupplierGoodsGroups() {
        supplier.setGoodsGroups(java.util.EnumSet.of(com.hbsisms.feature.supplier.GoodsGroup.COLD));
        RawMaterial squid = material(3L, "Mực tươi", "kg");
        RawMaterial spice = material(4L, "Gia vị", "kg");
        RawMaterial wrap = material(6L, "Màng bọc", "cuộn");
        when(goodsReceiptRepository.findMaxPnCode()).thenReturn(Optional.empty());
        when(rawMaterialRepository.findById(3L)).thenReturn(Optional.of(squid));
        when(rawMaterialRepository.findById(4L)).thenReturn(Optional.of(spice));
        lenient().when(rawMaterialRepository.findById(6L)).thenReturn(Optional.of(wrap));

        assertStatus(() -> service.create(rawRequest(List.of(
                        new RawReceiptLineRequest(3L, BigDecimal.ONE), new RawReceiptLineRequest(4L, BigDecimal.ONE))), null),
                HttpStatus.BAD_REQUEST, "chưa được đánh dấu bán Gia vị");
        verify(goodsReceiptRepository, never()).saveAndFlush(any());
    }

    @Test
    void goodsGroupOfMaterial_matchesWebRules() {
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Cá thu", null)).isEqualTo(com.hbsisms.feature.supplier.GoodsGroup.COLD);
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Đá lạnh", "LANH-01")).isEqualTo(com.hbsisms.feature.supplier.GoodsGroup.COLD);
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Khay xốp đóng gói", "KHO")).isEqualTo(com.hbsisms.feature.supplier.GoodsGroup.TRAY);
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Túi hút chân không", "KHO")).isEqualTo(com.hbsisms.feature.supplier.GoodsGroup.BAG);
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Gia vị", "KHO")).isEqualTo(com.hbsisms.feature.supplier.GoodsGroup.SPICE);
        assertThat(com.hbsisms.feature.supplier.GoodsGroup.ofMaterial("Màng bọc", "KHO")).isNull();
    }

    @Test
    void createRaw_requiresActiveSupplierAndExpectedDate() {
        when(supplierService.requireActive(null)).thenThrow(ApiException.badRequest("Vui lòng chọn nhà cung cấp"));

        assertStatus(() -> service.create(new GoodsReceiptRequest(ReceiptType.RAW, "Chợ gõ tay", null, null,
                        List.of(new RawReceiptLineRequest(3L, BigDecimal.ONE)), LocalDate.of(2026, 11, 25)), null),
                HttpStatus.BAD_REQUEST, "nhà cung cấp");
        assertStatus(() -> service.create(new GoodsReceiptRequest(ReceiptType.RAW, null, null, null,
                        List.of(new RawReceiptLineRequest(3L, BigDecimal.ONE)), null, 2L, null), null),
                HttpStatus.BAD_REQUEST, "hẹn giao");
        // Hôm nay 23/11 → hẹn 22/11 là ngày đã qua.
        assertStatus(() -> service.create(new GoodsReceiptRequest(ReceiptType.RAW, null, null, null,
                        List.of(new RawReceiptLineRequest(3L, BigDecimal.ONE)), LocalDate.of(2026, 11, 22), 2L, null), null),
                HttpStatus.BAD_REQUEST, "không được trước hôm nay");
        verify(goodsReceiptRepository, never()).saveAndFlush(any());
    }

    @Test
    void createRaw_forProductionOrder_storesOrderCode_andRejectsFinishedOrder() {
        RawMaterial squid = material(3L, "Mực mo", "kg");
        ProductionOrder running = productionOrder(70L, "LSX-2026-0070", ProductionOrderStatus.IN_PROGRESS);
        ProductionOrder done = productionOrder(71L, "LSX-2026-0071", ProductionOrderStatus.COMPLETED);
        when(productionOrderRepository.findById(70L)).thenReturn(Optional.of(running));
        when(productionOrderRepository.findById(71L)).thenReturn(Optional.of(done));
        when(goodsReceiptRepository.findMaxPnCode()).thenReturn(Optional.of("PN-0012"));
        stubSaveAndFlush(9L);
        when(rawMaterialRepository.findById(3L)).thenReturn(Optional.of(squid));
        when(goodsReceiptLineRepository.saveAll(any())).thenAnswer(inv -> new ArrayList<>(inv.getArgument(0)));
        List<RawReceiptLineRequest> lines = List.of(new RawReceiptLineRequest(3L, new BigDecimal("20")));

        GoodsReceiptResponse created = service.create(new GoodsReceiptRequest(
                ReceiptType.RAW, null, null, null, lines, LocalDate.of(2026, 11, 25), 2L, 70L), null);

        assertThat(created.forProductionOrderId()).isEqualTo(70L);
        assertThat(created.forProductionOrderCode()).isEqualTo("LSX-2026-0070");
        assertStatus(() -> service.create(new GoodsReceiptRequest(
                        ReceiptType.RAW, null, null, null, lines, LocalDate.of(2026, 11, 25), 2L, 71L), null),
                HttpStatus.BAD_REQUEST, "đã kết thúc");
    }

    // ---- Inter 1 dòng 47: xác nhận nhập kho NVL ----

    @Test
    void complete_receivesLotPerLine_marksCompleted_andComputesTotal() {
        GoodsReceipt receipt = pendingReceipt(20L);
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        RawMaterial salt = material(4L, "Muối", "bao");
        GoodsReceiptLine iceLine = line(200L, receipt, ice, 1, "10");
        GoodsReceiptLine saltLine = line(201L, receipt, salt, 2, "5");
        when(goodsReceiptRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(20L)).thenReturn(List.of(iceLine, saltLine));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));
        when(rawMaterialRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(ice));
        when(rawMaterialRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(salt));
        when(rawMaterialStockService.receive(eq(ice), isNull(), any(), any(), any(), any(), eq(receipt), eq(actor), anyString()))
                .thenReturn(lot(300L, ice, "NVL-261123-01"));
        when(rawMaterialStockService.receive(eq(salt), isNull(), any(), any(), any(), any(), eq(receipt), eq(actor), anyString()))
                .thenReturn(lot(301L, salt, "NVL-261123-02"));

        GoodsReceiptResponse done = service.complete(20L, new RawReceiptCompleteRequest(List.of(
                        new RawReceiptCompleteLineRequest(200L, new BigDecimal("9.5"), "DA-01",
                                LocalDate.of(2026, 11, 22), LocalDate.of(2026, 12, 5), new BigDecimal("4000")),
                        new RawReceiptCompleteLineRequest(201L, new BigDecimal("5"), null, null, null, new BigDecimal("15000"))),
                "Thiếu 0.5kg đá", null), 1L);

        assertThat(done.status()).isEqualTo(ReceiptStatus.COMPLETED);
        assertThat(done.completerName()).isEqualTo("Thủ kho");
        assertThat(done.completedAt()).isEqualTo(NOW);
        assertThat(done.note()).isEqualTo("Thiếu 0.5kg đá");
        // 9.5 × 4.000 + 5 × 15.000 = 113.000
        assertThat(done.totalAmount()).isEqualByComparingTo("113000");
        assertThat(done.lines()).extracting(l -> l.lotCode()).containsExactly("NVL-261123-01", "NVL-261123-02");
        assertThat(done.items().get(0).qty()).isEqualTo(9.5);
        assertThat(iceLine.getQtyReceived()).isEqualByComparingTo("9.5");
        assertThat(iceLine.getRawLot().getId()).isEqualTo(300L);
        // Mã lô gõ tay "DA-01" bị bỏ qua: luôn tự sinh.
        verify(rawMaterialStockService).receive(eq(ice), isNull(), eq(LocalDate.of(2026, 11, 22)),
                eq(LocalDate.of(2026, 12, 5)), eq(new BigDecimal("4000")), eq(new BigDecimal("9.5")),
                eq(receipt), eq(actor), anyString());
        verify(auditLogService).record(eq(1L), eq("complete"), eq("goods_receipt"), eq(20L), anyMap());
    }

    @Test
    void complete_splitLine_receivesEachLot_lineKeepsEarliestExpiry() {
        GoodsReceipt receipt = pendingReceipt(26L);
        RawMaterial spice = material(3L, "Gia vị", "kg");
        GoodsReceiptLine spiceLine = line(260L, receipt, spice, 1, "10");
        when(goodsReceiptRepository.findByIdForUpdate(26L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(26L)).thenReturn(List.of(spiceLine));
        when(rawMaterialRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(spice));
        when(rawMaterialStockService.receive(eq(spice), isNull(), any(), any(), any(), any(), eq(receipt), any(), anyString()))
                .thenReturn(
                        lot(360L, spice, "NVL-261123-01"),
                        lot(361L, spice, "NVL-261123-02"),
                        lot(362L, spice, "NVL-261123-03"));
        BigDecimal price = new BigDecimal("50000");

        GoodsReceiptResponse done = service.complete(26L, complete(split(260L, "10", price,
                new RawReceiptLotRequest(new BigDecimal("2"), null, null),
                new RawReceiptLotRequest(new BigDecimal("5.5"), LocalDate.of(2026, 10, 1), LocalDate.of(2027, 10, 1)),
                new RawReceiptLotRequest(new BigDecimal("2.5"), LocalDate.of(2026, 6, 1), LocalDate.of(2027, 6, 1)))), null);

        verify(rawMaterialStockService).receive(eq(spice), isNull(), isNull(), isNull(), eq(price),
                eq(new BigDecimal("2")), eq(receipt), any(), anyString());
        verify(rawMaterialStockService).receive(eq(spice), isNull(), eq(LocalDate.of(2026, 10, 1)),
                eq(LocalDate.of(2027, 10, 1)), eq(price), eq(new BigDecimal("5.5")), eq(receipt), any(), anyString());
        verify(rawMaterialStockService).receive(eq(spice), isNull(), eq(LocalDate.of(2026, 6, 1)),
                eq(LocalDate.of(2027, 6, 1)), eq(price), eq(new BigDecimal("2.5")), eq(receipt), any(), anyString());
        assertThat(spiceLine.getQtyReceived()).isEqualByComparingTo("10");
        assertThat(spiceLine.getRawLot().getId()).isEqualTo(362L);
        assertThat(spiceLine.getLotCode()).isEqualTo("NVL-261123-03");
        assertThat(spiceLine.getExpDate()).isEqualTo(LocalDate.of(2027, 6, 1));
        assertThat(done.totalAmount()).isEqualByComparingTo("500000");
    }

    @Test
    void complete_splitLine_validatesSumAndEachLot_beforeTouchingStock() {
        GoodsReceipt receipt = pendingReceipt(27L);
        RawMaterial spice = material(3L, "Gia vị", "kg");
        when(goodsReceiptRepository.findByIdForUpdate(27L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(27L))
                .thenReturn(List.of(line(270L, receipt, spice, 1, "10")));
        RawReceiptLotRequest six = new RawReceiptLotRequest(new BigDecimal("6"), null, null);
        BigDecimal four = new BigDecimal("4");

        assertStatus(() -> service.complete(27L, complete(split(270L, "10", BigDecimal.TEN, six,
                        new RawReceiptLotRequest(new BigDecimal("3.5"), null, null))), null),
                HttpStatus.BAD_REQUEST, "(9,5) phải bằng số vào kho (10)");
        assertStatus(() -> service.complete(27L, complete(split(270L, "6", BigDecimal.TEN, six,
                        new RawReceiptLotRequest(BigDecimal.ZERO, null, null))), null),
                HttpStatus.BAD_REQUEST, "phải lớn hơn 0");
        // Lô thứ hai sai ngày cũng bị chặn.
        assertStatus(() -> service.complete(27L, complete(split(270L, "10", BigDecimal.TEN, six,
                        new RawReceiptLotRequest(four, null, LocalDate.of(2026, 11, 22)))), null),
                HttpStatus.BAD_REQUEST, "đã qua");
        assertStatus(() -> service.complete(27L, complete(split(270L, "10", BigDecimal.TEN, six,
                        new RawReceiptLotRequest(four, LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1)))), null),
                HttpStatus.BAD_REQUEST, "trước ngày sản xuất");
        assertStatus(() -> service.complete(27L, complete(split(270L, "10", BigDecimal.TEN, six,
                        new RawReceiptLotRequest(four, LocalDate.of(2026, 11, 24), null))), null),
                HttpStatus.BAD_REQUEST, "không được sau ngày hàng về");

        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.PENDING);
    }

    @Test
    void complete_lineWithZeroReceived_isSkipped_otherLinesReceived() {
        GoodsReceipt receipt = pendingReceipt(21L);
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        RawMaterial salt = material(4L, "Muối", "bao");
        GoodsReceiptLine iceLine = line(210L, receipt, ice, 1, "10");
        GoodsReceiptLine saltLine = line(211L, receipt, salt, 2, "5");
        when(goodsReceiptRepository.findByIdForUpdate(21L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(21L)).thenReturn(List.of(iceLine, saltLine));
        when(rawMaterialRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(ice));
        when(rawMaterialRepository.findByIdForUpdate(4L)).thenReturn(Optional.of(salt));
        when(rawMaterialStockService.receive(eq(ice), any(), any(), any(), any(), any(), any(), any(), anyString()))
                .thenReturn(lot(310L, ice, "NVL-261123-01"));

        GoodsReceiptResponse done = service.complete(21L, new RawReceiptCompleteRequest(List.of(
                new RawReceiptCompleteLineRequest(210L, BigDecimal.TEN, null, null, null, new BigDecimal("4000")),
                new RawReceiptCompleteLineRequest(211L, BigDecimal.ZERO, null, null, null, null)),
                "Muối không về", null), null);

        assertThat(done.status()).isEqualTo(ReceiptStatus.COMPLETED);
        assertThat(saltLine.getQtyReceived()).isEqualByComparingTo("0");
        assertThat(saltLine.getRawLot()).isNull();
        verify(rawMaterialStockService, never())
                .receive(eq(salt), any(), any(), any(), any(), any(), any(), any(), anyString());
    }

    @Test
    void complete_validatesPriceDatesAndAllLines_beforeTouchingStock() {
        GoodsReceipt receipt = pendingReceipt(22L);
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        RawMaterial salt = material(4L, "Muối", "bao");
        when(goodsReceiptRepository.findByIdForUpdate(22L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(22L))
                .thenReturn(List.of(line(220L, receipt, ice, 1, "10"), line(221L, receipt, salt, 2, "5")));
        RawReceiptCompleteLineRequest saltOk =
                new RawReceiptCompleteLineRequest(221L, BigDecimal.ONE, null, null, null, BigDecimal.TEN);

        // Thiếu đơn giá
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(220L, BigDecimal.TEN, null, null, null, null), saltOk), null),
                HttpStatus.BAD_REQUEST, "đơn giá");
        // HSD trước NSX
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(220L, BigDecimal.TEN, null,
                                LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1), BigDecimal.TEN), saltOk), null),
                HttpStatus.BAD_REQUEST, "trước ngày sản xuất");
        // HSD đã qua (hôm nay 23/11/2026 giờ VN)
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(220L, BigDecimal.TEN, null, null,
                                LocalDate.of(2026, 11, 22), BigDecimal.TEN), saltOk), null),
                HttpStatus.BAD_REQUEST, "đã qua");
        // Thiếu dòng Muối
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(220L, BigDecimal.TEN, null, null, null, BigDecimal.TEN)), null),
                HttpStatus.BAD_REQUEST, "Muối");
        // Dòng lạ
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(999L, BigDecimal.TEN, null, null, null, BigDecimal.TEN), saltOk), null),
                HttpStatus.BAD_REQUEST, "không thuộc phiếu");
        // Cả phiếu thực nhận = 0
        assertStatus(() -> service.complete(22L, complete(
                        new RawReceiptCompleteLineRequest(220L, BigDecimal.ZERO, null, null, null, null),
                        new RawReceiptCompleteLineRequest(221L, BigDecimal.ZERO, null, null, null, null)), null),
                HttpStatus.BAD_REQUEST, "Không có món nào được nhận. Hãy hủy phiếu.");

        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.PENDING);
    }

    @Test
    void complete_alreadyCompletedOrCancelledOrFinished_returns409() {
        GoodsReceipt completed = pendingReceipt(23L);
        completed.setStatus(ReceiptStatus.COMPLETED);
        GoodsReceipt cancelled = pendingReceipt(24L);
        cancelled.setStatus(ReceiptStatus.CANCELLED);
        GoodsReceipt finished = pendingReceipt(25L);
        finished.setReceiptType(ReceiptType.FINISHED);
        when(goodsReceiptRepository.findByIdForUpdate(23L)).thenReturn(Optional.of(completed));
        when(goodsReceiptRepository.findByIdForUpdate(24L)).thenReturn(Optional.of(cancelled));
        when(goodsReceiptRepository.findByIdForUpdate(25L)).thenReturn(Optional.of(finished));
        RawReceiptCompleteRequest any = complete(
                new RawReceiptCompleteLineRequest(1L, BigDecimal.ONE, null, null, null, BigDecimal.ONE));

        assertStatus(() -> service.complete(23L, any, null), HttpStatus.CONFLICT, "đã nhập kho");
        assertStatus(() -> service.complete(24L, any, null), HttpStatus.CONFLICT, "đã hủy");
        assertStatus(() -> service.complete(25L, any, null), HttpStatus.CONFLICT, "nguyên liệu");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void complete_unknownReceipt_returns404() {
        when(goodsReceiptRepository.findByIdForUpdate(99L)).thenReturn(Optional.empty());
        assertStatus(() -> service.complete(99L, complete(
                        new RawReceiptCompleteLineRequest(1L, BigDecimal.ONE, null, null, null, BigDecimal.ONE)), null),
                HttpStatus.NOT_FOUND, "Không tìm thấy phiếu");
    }

    // ---- Hủy phiếu chờ ----

    @Test
    void cancel_pendingReceipt_marksCancelled_withReason_noStockChange() {
        GoodsReceipt receipt = pendingReceipt(30L);
        receipt.setReceivedBy(actor);
        receipt.setNote("Giao sáng");
        when(goodsReceiptRepository.findByIdForUpdate(30L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(30L)).thenReturn(List.of());
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        GoodsReceiptResponse cancelled = service.cancel(30L, "  Nhà cung cấp hết hàng ", false, false, 1L);

        assertThat(cancelled.status()).isEqualTo(ReceiptStatus.CANCELLED);
        assertThat(cancelled.note()).isEqualTo("Giao sáng - Hủy: Nhà cung cấp hết hàng");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        verify(auditLogService).record(eq(1L), eq("cancel"), eq("goods_receipt"), eq(30L), anyMap());
    }

    @Test
    void cancel_completedReceipt_returns409() {
        GoodsReceipt receipt = pendingReceipt(31L);
        receipt.setStatus(ReceiptStatus.COMPLETED);
        when(goodsReceiptRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(receipt));

        assertStatus(() -> service.cancel(31L, "Đặt nhầm", false, false, null), HttpStatus.CONFLICT, "đã nhập kho");
    }

    @Test
    void cancel_rawReceiptOfSomeoneElse_onlyOwnerAllowed() {
        AppUser creator = new AppUser();
        setId(creator, 9L);
        GoodsReceipt receipt = pendingReceipt(33L);
        receipt.setReceivedBy(creator);
        when(goodsReceiptRepository.findByIdForUpdate(33L)).thenReturn(Optional.of(receipt));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        actor.setRole(role("warehouse"));
        assertStatus(() -> service.cancel(33L, "Đặt nhầm", false, false, 1L), HttpStatus.FORBIDDEN, "do chính mình tạo");
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.PENDING);

        actor.setRole(role("owner"));
        assertThat(service.cancel(33L, "Đặt nhầm", false, false, 1L).status()).isEqualTo(ReceiptStatus.CANCELLED);
    }

    @Test
    void cancel_withoutReason_returns400() {
        assertStatus(() -> service.cancel(32L, "   ", false, false, null), HttpStatus.BAD_REQUEST, "lý do hủy");
        verify(goodsReceiptRepository, never()).save(any());
    }

    // ---- Giao hàng của nhà cung cấp (sớm / đúng hẹn / trễ) — hôm nay 23/11/2026 giờ VN ----

    @Test
    void complete_deliveredOnDefaultsToday_andJudgesAgainstPromisedDate() {
        // Hẹn giao 20/11, hàng về hôm nay 23/11 → trễ 3 ngày.
        GoodsReceipt receipt = pendingReceipt(40L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 20));
        GoodsReceiptResponse done = completeDelivered(receipt, null, "10");

        assertThat(receipt.getDeliveredOn()).isEqualTo(LocalDate.of(2026, 11, 23));
        // Giờ lập phiếu giữ nguyên, giờ nhập kho ghi riêng.
        assertThat(receipt.getReceivedAt()).isEqualTo(Instant.parse("2026-11-22T01:00:00Z"));
        assertThat(receipt.getCompletedAt()).isEqualTo(NOW);
        assertThat(receipt.getDeliveryStatus()).isEqualTo(DeliveryStatus.LATE);
        assertThat(receipt.getDeliveryDays()).isEqualTo(3);
        assertThat(done.delivery().status()).isEqualTo(DeliveryStatus.LATE);
        assertThat(done.delivery().days()).isEqualTo(3);
        assertThat(done.delivery().dueDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(done.delivery().shortDelivered()).isFalse();
    }

    @Test
    void complete_mfgDateAfterDeliveredOn_isRejected_sameDayAllowed() {
        GoodsReceipt receipt = pendingReceipt(44L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 22));
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        GoodsReceiptLine iceLine = line(440L, receipt, ice, 1, "10");
        when(goodsReceiptRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(44L)).thenReturn(List.of(iceLine));
        lenient().when(rawMaterialRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(ice));
        lenient().when(rawMaterialStockService.receive(eq(ice), any(), any(), any(), any(), any(), eq(receipt), any(), anyString()))
                .thenReturn(lot(4400L, ice, "NVL-44"));
        LocalDate delivered = LocalDate.of(2026, 11, 22);

        // Hàng về 22/11 nhưng NSX 23/11 (vẫn trước hôm nay) → chặn.
        assertStatus(() -> service.complete(44L, new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                        440L, BigDecimal.TEN, null, LocalDate.of(2026, 11, 23), null, new BigDecimal("4000"))), "Về hôm qua, nay mới kiểm", delivered), null),
                HttpStatus.BAD_REQUEST, "không được sau ngày hàng về");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());

        // NSX trùng ngày hàng về → hợp lệ.
        service.complete(44L, new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                440L, BigDecimal.TEN, null, delivered, null, new BigDecimal("4000"))), "Về hôm qua, nay mới kiểm", delivered), null);
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.COMPLETED);
        assertThat(receipt.getNote()).endsWith("Về hôm qua, nay mới kiểm");
    }

    @Test
    void complete_sameDayIsOnTime_earlierIsEarly() {
        GoodsReceipt onTime = pendingReceipt(41L);
        onTime.setExpectedDate(LocalDate.of(2026, 11, 23));
        completeDelivered(onTime, LocalDate.of(2026, 11, 23), "10");
        assertThat(onTime.getDeliveryStatus()).isEqualTo(DeliveryStatus.ON_TIME);
        assertThat(onTime.getDeliveryDays()).isZero();

        GoodsReceipt early = pendingReceipt(42L);
        early.setExpectedDate(LocalDate.of(2026, 11, 25));
        completeDelivered(early, LocalDate.of(2026, 11, 22), "10");
        assertThat(early.getDeliveryStatus()).isEqualTo(DeliveryStatus.EARLY);
        assertThat(early.getDeliveryDays()).isEqualTo(3);
        assertThat(early.getDeliveredOn()).isEqualTo(LocalDate.of(2026, 11, 22));
    }

    @Test
    void complete_legacyReceiptWithoutOriginalDate_usesExpectedDate_andFlagsShortDelivery() {
        GoodsReceipt receipt = pendingReceipt(43L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 22));
        // Dự kiến 10, chỉ nhận 9 → giao thiếu.
        GoodsReceiptResponse done = completeDelivered(receipt, null, "9");

        assertThat(receipt.getDeliveryStatus()).isEqualTo(DeliveryStatus.LATE);
        assertThat(receipt.getDeliveryDays()).isEqualTo(1);
        assertThat(done.delivery().shortDelivered()).isTrue();
    }

    @Test
    void complete_deliveredOnInFutureOrBeforeReceiptCreated_rejected() {
        GoodsReceipt receipt = pendingReceipt(44L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 23));
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        when(goodsReceiptRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(44L))
                .thenReturn(List.of(line(440L, receipt, ice, 1, "10")));
        List<RawReceiptCompleteLineRequest> lines =
                List.of(new RawReceiptCompleteLineRequest(440L, BigDecimal.TEN, null, null, null, BigDecimal.TEN));

        assertStatus(() -> service.complete(44L, new RawReceiptCompleteRequest(lines, null, LocalDate.of(2026, 11, 24)), null),
                HttpStatus.BAD_REQUEST, "sau hôm nay");
        // Phiếu lập 22/11 giờ VN.
        assertStatus(() -> service.complete(44L, new RawReceiptCompleteRequest(lines, null, LocalDate.of(2026, 11, 21)), null),
                HttpStatus.BAD_REQUEST, "trước ngày lập phiếu");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(receipt.getDeliveryStatus()).isNull();
    }

    @Test
    void complete_deliveredBeforeReceiptCreated_allowedWhenTestSwitchOn() {
        service.setRawReceiptProperties(new RawReceiptProperties(false, true));
        GoodsReceipt receipt = pendingReceipt(65L);
        stubSingleLine(receipt, material(3L, "Mực", "kg"));
        List<RawReceiptCompleteLineRequest> lines = singleLine(650L, "10").lines();

        assertStatus(() -> service.complete(65L, new RawReceiptCompleteRequest(lines, "Test", LocalDate.of(2026, 11, 24)), null),
                HttpStatus.BAD_REQUEST, "sau hôm nay");
        // Phiếu lập 22/11, hàng về 21/11.
        service.complete(65L, new RawReceiptCompleteRequest(lines, "Test", LocalDate.of(2026, 11, 21)), null);
        assertThat(receipt.getDeliveredOn()).isEqualTo(LocalDate.of(2026, 11, 21));
    }

    @Test
    void complete_deliveredBeforeToday_requiresReason() {
        GoodsReceipt receipt = pendingReceipt(44L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 22));
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        when(goodsReceiptRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(44L))
                .thenReturn(List.of(line(440L, receipt, ice, 1, "10")));
        List<RawReceiptCompleteLineRequest> lines =
                List.of(new RawReceiptCompleteLineRequest(440L, BigDecimal.TEN, null, null, null, BigDecimal.TEN));

        // Hàng về 22/11, hôm nay 23/11: không ghi lý do (trống hoặc toàn dấu cách) → chặn.
        assertStatus(() -> service.complete(44L, new RawReceiptCompleteRequest(lines, null, LocalDate.of(2026, 11, 22)), null),
                HttpStatus.BAD_REQUEST, "lý do nhập kho muộn");
        assertStatus(() -> service.complete(44L, new RawReceiptCompleteRequest(lines, "   ", LocalDate.of(2026, 11, 22)), null),
                HttpStatus.BAD_REQUEST, "lý do nhập kho muộn");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void get_pendingReceipt_waitingOnDueDay_overdueAfter() {
        GoodsReceipt dueToday = pendingReceipt(45L);
        dueToday.setExpectedDate(LocalDate.of(2026, 11, 23));
        GoodsReceipt overdue = pendingReceipt(46L);
        overdue.setExpectedDate(LocalDate.of(2026, 11, 20));
        GoodsReceipt withinGrace = pendingReceipt(48L);
        withinGrace.setExpectedDate(LocalDate.of(2026, 11, 21));
        when(goodsReceiptRepository.findById(48L)).thenReturn(Optional.of(withinGrace));
        GoodsReceipt noDate = pendingReceipt(47L);
        when(goodsReceiptRepository.findById(45L)).thenReturn(Optional.of(dueToday));
        when(goodsReceiptRepository.findById(46L)).thenReturn(Optional.of(overdue));
        when(goodsReceiptRepository.findById(47L)).thenReturn(Optional.of(noDate));

        assertThat(service.get(45L).delivery().status()).isEqualTo(DeliveryStatus.WAITING);
        assertThat(service.get(45L).delivery().days()).isZero();
        // Trễ 2 ngày vẫn trong hạn cho phép: chưa tính quá hẹn, days âm = đã trễ.
        assertThat(service.get(48L).delivery().status()).isEqualTo(DeliveryStatus.WAITING);
        assertThat(service.get(48L).delivery().days()).isEqualTo(-2);
        assertThat(service.get(46L).delivery().status()).isEqualTo(DeliveryStatus.OVERDUE);
        assertThat(service.get(46L).delivery().days()).isEqualTo(3);
        assertThat(service.get(47L).delivery().status()).isNull();
    }

    @Test
    void get_pendingReceipt_overdueFollowsConfiguredLateDays() {
        GoodsReceipt receipt = pendingReceipt(46L);
        receipt.setExpectedDate(LocalDate.of(2026, 11, 20));
        when(goodsReceiptRepository.findById(46L)).thenReturn(Optional.of(receipt));
        when(appConfigService.rawReceiptMaxLateDays()).thenReturn(30);

        assertThat(service.get(46L).delivery().status()).isEqualTo(DeliveryStatus.WAITING);
    }

    @Test
    void cancel_overdueReceipt_notCountedAsDeliveryResult() {
        GoodsReceipt overdue = pendingReceipt(52L);
        overdue.setExpectedDate(LocalDate.of(2026, 11, 21));
        overdue.setReceivedBy(actor);
        when(goodsReceiptRepository.findByIdForUpdate(52L)).thenReturn(Optional.of(overdue));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        GoodsReceiptResponse res = service.cancel(52L, "Không cần hàng nữa", false, false, 1L);

        // Hủy vì lý do của cửa hàng → không ghi kết quả giao hàng, kể cả khi đã quá hẹn.
        assertThat(overdue.getDeliveryStatus()).isNull();
        assertThat(res.delivery().status()).isNull();
        assertThat(res.note()).isEqualTo("Hủy: Không cần hàng nữa");
    }

    @Test
    void cancel_becauseSupplierLate_countsAsLate_withDaysUntilCancel() {
        GoodsReceipt late = pendingReceipt(53L);
        late.setExpectedDate(LocalDate.of(2026, 11, 20));
        late.setReceivedBy(actor);
        when(goodsReceiptRepository.findByIdForUpdate(53L)).thenReturn(Optional.of(late));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        GoodsReceiptResponse res = service.cancel(53L, "Nhà cung cấp trễ", true, false, 1L);

        // Hẹn 20/11, hủy 23/11 → trễ 3 ngày; hàng không về nên không có ngày hàng về.
        assertThat(late.getStatus()).isEqualTo(ReceiptStatus.CANCELLED);
        assertThat(res.delivery().status()).isEqualTo(DeliveryStatus.LATE);
        assertThat(res.delivery().days()).isEqualTo(3);
        assertThat(res.delivery().deliveredOn()).isNull();
    }

    @Test
    void cancel_becauseShelfLifeRejected_beforeDueDate_countsAsShort_notAsDeliveryResult() {
        GoodsReceipt early = pendingReceipt(56L);
        early.setExpectedDate(LocalDate.of(2026, 11, 25));
        early.setReceivedBy(actor);
        when(goodsReceiptRepository.findByIdForUpdate(56L)).thenReturn(Optional.of(early));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        GoodsReceiptResponse res = service.cancel(56L, "Hàng không đạt hạn dùng", false, true, 1L);

        assertThat(res.status()).isEqualTo(ReceiptStatus.CANCELLED);
        assertThat(early.getShelfLifeRejected()).isTrue();
        assertThat(res.delivery().shortDelivered()).isTrue();
        // Không chờ Chủ quyết phần thiếu, không tính sớm / trễ.
        assertThat(res.delivery().shortPending()).isFalse();
        assertThat(res.delivery().status()).isNull();
        assertThat(res.note()).isEqualTo("Hủy: Hàng không đạt hạn dùng");
    }

    @Test
    void cancel_twoSupplierReasonsAtOnce_rejected() {
        GoodsReceipt receipt = pendingReceipt(57L);
        receipt.setReceivedBy(actor);
        when(goodsReceiptRepository.findByIdForUpdate(57L)).thenReturn(Optional.of(receipt));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        assertStatus(() -> service.cancel(57L, "Lý do", true, true, 1L), HttpStatus.BAD_REQUEST, "một lý do");
        assertThat(receipt.getStatus()).isEqualTo(ReceiptStatus.PENDING);
    }

    @Test
    void cancel_becauseSupplierLate_beforeDueDatePassed_rejected() {
        GoodsReceipt dueToday = pendingReceipt(55L);
        dueToday.setExpectedDate(LocalDate.of(2026, 11, 23));
        dueToday.setReceivedBy(actor);
        when(goodsReceiptRepository.findByIdForUpdate(55L)).thenReturn(Optional.of(dueToday));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));

        assertStatus(() -> service.cancel(55L, "Nhà cung cấp trễ", true, false, 1L),
                HttpStatus.BAD_REQUEST, "chưa quá ngày hẹn giao");
        assertThat(dueToday.getStatus()).isEqualTo(ReceiptStatus.PENDING);
        assertThat(dueToday.getDeliveryStatus()).isNull();
    }

    // ---- Lệch số lượng so với số đặt: mức cho phép theo nhóm hàng ----

    @Test
    void tolerance_followsGoodsGroup() {
        QtyTolerance tolerance = QtyTolerance.DEFAULT;
        assertThat(tolerance.percentFor(material(1L, "Cá thu", "kg"))).isEqualByComparingTo("2");
        assertThat(tolerance.percentFor(material(2L, "Muối", "kg"))).isEqualByComparingTo("1");
        assertThat(tolerance.percentFor(material(3L, "Khay xốp", "cai"))).isEqualByComparingTo("0");
        assertThat(tolerance.percentFor(material(4L, "Túi hút chân không", "cai"))).isEqualByComparingTo("0");
        // Không đoán được nhóm: đồ đếm cái như khay / túi, đồ cân đong như gia vị.
        assertThat(tolerance.percentFor(material(5L, "Màng bọc", "cuon"))).isEqualByComparingTo("0");
        assertThat(tolerance.percentFor(material(6L, "Bột mì", "kg"))).isEqualByComparingTo("1");
    }

    // ---- Hạn sử dụng tối thiểu lúc hàng về: số ngày theo nhóm hàng ----

    @ParameterizedTest
    @CsvSource({
        // Hàng về 23/11/2026. Hải sản 5 ngày, gia vị 30 ngày, đúng mức vẫn nhận; khay, túi, món không rõ nhóm không xét.
        "Mực,      kg,  2026-11-28, ",
        "Mực,      kg,  2026-11-27, còn 4 ngày",
        "Muối,     kg,  2026-12-23, ",
        "Muối,     kg,  2026-12-22, còn 29 ngày",
        "Khay xốp, cai, 2026-11-23, ",
        "Túi,      cai, 2026-11-24, ",
        "Màng bọc, cuon, 2026-11-24, "})
    void complete_lotBelowMinShelfLife_isRejected(String name, String unit, LocalDate exp, String error) {
        GoodsReceipt receipt = pendingReceipt(60L);
        stubSingleLine(receipt, material(3L, name, unit));
        RawReceiptCompleteRequest request = new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                600L, BigDecimal.TEN, null, null, exp, new BigDecimal("4000"))), null);

        if (error == null) {
            assertThat(service.complete(60L, request, null).status()).isEqualTo(ReceiptStatus.COMPLETED);
            return;
        }
        assertStatus(() -> service.complete(60L, request, null), HttpStatus.BAD_REQUEST, error);
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void complete_anySplitLotBelowMinShelfLife_isRejected() {
        GoodsReceipt receipt = pendingReceipt(61L);
        stubSingleLine(receipt, material(3L, "Mực", "kg"));

        assertStatus(() -> service.complete(61L, complete(split(610L, "10", BigDecimal.TEN,
                        new RawReceiptLotRequest(new BigDecimal("6"), null, LocalDate.of(2026, 12, 30)),
                        new RawReceiptLotRequest(new BigDecimal("4"), null, LocalDate.of(2026, 11, 25)))), null),
                HttpStatus.BAD_REQUEST, "cần tối thiểu 5 ngày. Không nhận lô này.");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    /** Tính từ ngày hàng về (22/11), không phải ngày nhập (23/11): HSD 27/11 còn đúng 5 ngày. Đổi Cấu hình thì phiếu giữ mức cũ. */
    @Test
    void complete_shelfLifeCountsFromDeliveredOn_andKeepsMinAfterConfigChanges() {
        GoodsReceipt receipt = pendingReceipt(62L);
        stubSingleLine(receipt, material(3L, "Mực", "kg"));

        service.complete(62L, new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                620L, BigDecimal.TEN, null, null, LocalDate.of(2026, 11, 27), new BigDecimal("4000"))),
                "Về tối qua", LocalDate.of(2026, 11, 22)), null);

        lenient().when(appConfigService.rawReceiptMinShelfLife()).thenReturn(new MinShelfLife(20, 30));
        when(goodsReceiptRepository.findById(62L)).thenReturn(Optional.of(receipt));
        assertThat(service.get(62L).lines().get(0).minShelfLifeDays()).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({
        // Mực (hải sản) đặt 10 kg, lệch 2%: 9,8 - 10,2.
        "Mực,       kg,  9.8,  false, true",
        "Mực,       kg,  9.79, true,  true",
        "Mực,       kg,  10.2, false, true",
        "Mực,       kg,  10.21, false, false",
        "Muối,      kg,  10.1, false, true",
        "Muối,      kg,  10.11, false, false",
        "Khay xốp,  cai, 9,    true,  true",
        "Khay xốp,  cai, 11,   false, false"})
    void complete_shortIsClosed_excessWaitsForOwner(
            String name, String unit, String received, boolean shortDelivered, boolean withinMax) {
        GoodsReceipt receipt = pendingReceipt(60L);
        stubSingleLine(receipt, material(3L, name, unit));
        RawReceiptCompleteRequest request = singleLine(600L, received);

        GoodsReceiptResponse done = service.complete(60L, request, null);
        assertThat(done.status()).isEqualTo(ReceiptStatus.COMPLETED);
        assertThat(done.delivery().shortDelivered()).isEqualTo(shortDelivered);
        assertThat(done.delivery().shortPending()).isEqualTo(shortDelivered);
        assertThat(done.delivery().overDelivered()).isEqualTo(!withinMax);
        ReceiptLineResponse line = done.lines().get(0);
        if (withinMax) {
            assertThat(line.qtyReceived()).isEqualByComparingTo(received);
            assertThat(line.qtyDelivered()).isNull();
            assertThat(line.qtyExcessPending()).isNull();
        } else {
            // Chỉ đúng số đặt vào tồn, phần dư chờ Chủ.
            assertThat(line.qtyReceived()).isEqualByComparingTo("10");
            assertThat(line.qtyDelivered()).isEqualByComparingTo(received);
            assertThat(line.qtyExcessPending()).isEqualByComparingTo(new BigDecimal(received).subtract(BigDecimal.TEN));
            assertThat(done.totalAmount()).isEqualByComparingTo("40000");
            verify(rawMaterialStockService).receive(any(), isNull(), isNull(), isNull(), eq(new BigDecimal("4000")),
                    eq(new BigDecimal("10")), eq(receipt), any(), anyString());
        }
    }

    @Test
    void complete_overDelivered_splitLotsMustMatchStockQty() {
        GoodsReceipt receipt = pendingReceipt(61L);
        stubSingleLine(receipt, material(3L, "Mực", "kg"));

        assertStatus(() -> service.complete(61L, splitLine("7", "5"), null), HttpStatus.BAD_REQUEST, "phải bằng số vào kho (10)");
        GoodsReceiptResponse done = service.complete(61L, splitLine("7", "3"), null);
        assertThat(done.lines().get(0).qtyExcessPending()).isEqualByComparingTo("2");
    }

    /** Đặt 10, giao 11, mức cho phép 10%: vào kho hết. Sau đó siết mức về 2% thì phiếu đã nhập vẫn không thành giao dư. */
    @Test
    void complete_usesConfiguredTolerance_andKeepsItAfterConfigChanges() {
        when(appConfigService.rawReceiptTolerance()).thenReturn(new QtyTolerance(10, 1, 0, 0));
        GoodsReceipt receipt = pendingReceipt(61L);
        GoodsReceiptLine line = stubSingleLine(receipt, material(3L, "Mực", "kg"));

        service.complete(61L, new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                610L, new BigDecimal("11"), null, null, null, new BigDecimal("4000"), null)), null), null);
        assertThat(line.getQtyReceived()).isEqualByComparingTo("11");
        assertThat(line.getQtyExcessPending()).isNull();

        lenient().when(appConfigService.rawReceiptTolerance()).thenReturn(QtyTolerance.DEFAULT);
        when(goodsReceiptRepository.findById(61L)).thenReturn(Optional.of(receipt));
        GoodsReceiptResponse later = service.get(61L);
        assertThat(later.delivery().overDelivered()).isFalse();
        assertThat(later.lines().get(0).qtyTolerancePercent()).isEqualByComparingTo("10");
    }

    /** Giao 12, đặt 10, tách hai lô. */
    private static RawReceiptCompleteRequest splitLine(String first, String second) {
        return new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                610L, new BigDecimal("12"), null, null, null, new BigDecimal("4000"),
                List.of(new RawReceiptLotRequest(new BigDecimal(first), null, null),
                        new RawReceiptLotRequest(new BigDecimal(second), null, null)))), null);
    }

    /** Đặt 10, giao 15: 10 đã vào tồn, 5 chờ Chủ. */
    private GoodsReceiptLine overDeliveredLine(GoodsReceipt receipt, RawMaterial material) {
        GoodsReceiptLine line = stubSingleLine(receipt, material);
        line.setQtyReceived(new BigDecimal("10"));
        line.setQtyDelivered(new BigDecimal("15"));
        line.setQtyExcessPending(new BigDecimal("5"));
        line.setUnitPrice(new BigDecimal("4000"));
        return line;
    }

    @Test
    void receiveExcess_addsLot_restIsNotTaken() {
        GoodsReceipt receipt = completedReceipt(62L);
        RawMaterial squid = material(3L, "Mực", "kg");
        GoodsReceiptLine line = overDeliveredLine(receipt, squid);
        asOwner();

        GoodsReceiptResponse done = service.receiveExcess(62L, excess(620L, "2.5", null, null), 1L);

        assertThat(line.getQtyReceived()).isEqualByComparingTo("12.5");
        assertThat(line.getQtyExcessPending()).isNull();
        assertThat(line.getExcessUnitPrice()).isNull();
        assertThat(done.totalAmount()).isEqualByComparingTo("50000");
        assertThat(done.delivery().overDelivered()).isTrue();
        verify(rawMaterialStockService).receive(eq(squid), isNull(), isNull(), isNull(), eq(new BigDecimal("4000")),
                eq(new BigDecimal("2.5")), eq(receipt), eq(actor), anyString());
        ArgumentCaptor<java.util.Map<String, Object>> detail = ArgumentCaptor.captor();
        verify(auditLogService).record(eq(1L), eq("receive_excess"), eq("goods_receipt"), eq(62L), detail.capture());
        assertThat(detail.getValue()).containsEntry("items", "Mực 2,5 kg. Không lấy Mực 2,5 kg, trả nhà cung cấp")
                .containsEntry("note", "Giá như cũ");
        assertStatus(() -> service.receiveExcess(62L, excess(620L, "1", null, null), 1L),
                HttpStatus.BAD_REQUEST, "không còn phần dư");
    }

    @Test
    void receiveExcess_atOtherPrice_onlyExcessUsesIt() {
        GoodsReceipt receipt = completedReceipt(67L);
        GoodsReceiptLine line = overDeliveredLine(receipt, material(3L, "Mực", "kg"));
        asOwner();

        GoodsReceiptResponse done = service.receiveExcess(67L, new ReceiptExcessRequest(List.of(
                new ReceiptExcessRequest.Line(670L, new BigDecimal("5"), new BigDecimal("3000"), null, null)), null), 1L);

        // 10 kg giá 4.000 + 5 kg giá 3.000.
        assertThat(done.totalAmount()).isEqualByComparingTo("55000");
        assertThat(line.getUnitPrice()).isEqualByComparingTo("4000");
        verify(rawMaterialStockService).receive(any(), isNull(), isNull(), isNull(), eq(new BigDecimal("3000")),
                eq(new BigDecimal("5")), eq(receipt), eq(actor), anyString());
    }

    @Test
    void receiveExcess_onlyOwner_onlyCompleted_onlyUpToPending() {
        GoodsReceipt receipt = completedReceipt(63L);
        overDeliveredLine(receipt, material(3L, "Mực", "kg"));

        assertStatus(() -> service.receiveExcess(63L, excess(630L, "1", null, null), null),
                HttpStatus.FORBIDDEN, "Chỉ Chủ cửa hàng");
        asOwner();
        assertStatus(() -> service.receiveExcess(63L, excess(630L, "5.5", null, null), 1L),
                HttpStatus.BAD_REQUEST, "chỉ dư 5");
        assertStatus(() -> service.receiveExcess(63L, excess(630L, "1", null, LocalDate.of(2026, 11, 22)), 1L),
                HttpStatus.BAD_REQUEST, "đã qua");
        receipt.setStatus(ReceiptStatus.PENDING);
        assertStatus(() -> service.receiveExcess(63L, excess(630L, "1", null, null), 1L),
                HttpStatus.CONFLICT, "đã nhập kho");
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void rejectExcess_closesPending_keepsStockAndOverTag() {
        GoodsReceipt receipt = completedReceipt(66L);
        GoodsReceiptLine line = overDeliveredLine(receipt, material(3L, "Mực", "kg"));

        assertStatus(() -> service.rejectExcess(66L, new ReceiptVarianceNoteRequest(null), null),
                HttpStatus.FORBIDDEN, "Chỉ Chủ cửa hàng");
        asOwner();
        GoodsReceiptResponse done = service.rejectExcess(66L, new ReceiptVarianceNoteRequest(" Đủ dùng "), 1L);

        assertThat(line.getQtyReceived()).isEqualByComparingTo("10");
        assertThat(line.getQtyExcessPending()).isNull();
        assertThat(done.delivery().overDelivered()).isTrue();
        verify(rawMaterialStockService, never()).receive(any(), any(), any(), any(), any(), any(), any(), any(), any());
        ArgumentCaptor<java.util.Map<String, Object>> detail = ArgumentCaptor.captor();
        verify(auditLogService).record(eq(1L), eq("reject_excess"), eq("goods_receipt"), eq(66L), detail.capture());
        assertThat(detail.getValue()).containsEntry("items", "Mực 5 kg").containsEntry("note", "Đủ dùng");
        assertStatus(() -> service.rejectExcess(66L, new ReceiptVarianceNoteRequest(null), 1L),
                HttpStatus.CONFLICT, "không còn phần dư");
    }

    @Test
    void nextLotCodes_onePerMaterial_forRawReceipt() {
        GoodsReceipt receipt = pendingReceipt(65L);
        RawMaterial squid = material(3L, "Mực", "kg");
        when(goodsReceiptRepository.findById(65L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(65L))
                .thenReturn(List.of(line(650L, receipt, squid, 1, "10"), line(651L, receipt, squid, 2, "5")));
        when(rawMaterialStockService.nextLotCodes(3L, 50)).thenReturn(List.of("NVL-261123-02", "NVL-261123-03"));

        assertThat(service.nextLotCodes(65L)).singleElement().satisfies(m -> {
            assertThat(m.rawMaterialId()).isEqualTo(3L);
            assertThat(m.lotCodes()).containsExactly("NVL-261123-02", "NVL-261123-03");
        });
    }

    @Test
    void detail_returnsLots_andHistoryWithNotePerStep() {
        GoodsReceipt receipt = completedReceipt(64L);
        receipt.setReceivedBy(actor);
        receipt.setCompletedBy(actor);
        receipt.setNote("Giao buổi sáng - Về tối qua");
        RawMaterial squid = material(3L, "Mực", "kg");
        when(goodsReceiptRepository.findById(64L)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(64L))
                .thenReturn(List.of(line(640L, receipt, squid, 1, "10")));
        when(rawMaterialStockService.lotsOfReceipt(64L)).thenReturn(List.of(lot(6400L, squid, "NVL-64")));
        // Nhật ký trả về mới nhất trước.
        when(auditLogService.historyOf("goods_receipt", 64L)).thenReturn(List.of(
                auditLog("receive_excess", java.util.Map.of("items", "Mực 2 kg")),
                auditLog("complete", java.util.Map.of("note", "Về tối qua")),
                auditLog("create", java.util.Map.of())));

        ReceiptDetailResponse detail = service.detail(64L);

        assertThat(detail.lots()).singleElement().satisfies(l -> {
            assertThat(l.rawMaterialId()).isEqualTo(3L);
            assertThat(l.lotCode()).isEqualTo("NVL-64");
        });
        assertThat(detail.history()).extracting(e -> e.type()).containsExactly("created", "completed", "excess");
        assertThat(detail.history()).extracting(e -> e.note()).containsExactly("Giao buổi sáng", "Về tối qua", null);
        assertThat(detail.history().get(2).items()).isEqualTo("Mực 2 kg");
    }

    @Test
    void createCompensation_onlyOwner_onlyShortReceipt_linksBothWays() {
        GoodsReceipt original = completedReceipt(70L);
        RawMaterial squid = material(3L, "Mực", "kg");
        GoodsReceiptLine received = line(700L, original, squid, 1, "10");
        received.setQtyReceived(new BigDecimal("5"));
        when(goodsReceiptRepository.findById(70L)).thenReturn(Optional.of(original));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(70L)).thenReturn(List.of(received));
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));
        lenient().when(rawMaterialRepository.findById(3L)).thenReturn(Optional.of(squid));
        lenient().when(goodsReceiptLineRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        stubSaveAndFlush(71L);
        GoodsReceiptRequest request = new GoodsReceiptRequest(
                ReceiptType.RAW, null, null, null,
                List.of(new RawReceiptLineRequest(3L, new BigDecimal("5"))), LocalDate.of(2026, 11, 25), 2L, null, 70L);

        assertStatus(() -> service.create(request, 1L), HttpStatus.FORBIDDEN, "Chỉ Chủ");
        verify(goodsReceiptRepository, never()).saveAndFlush(any());

        asOwner();
        service.create(request, 1L);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Map<String, Object>> detail = ArgumentCaptor.forClass(java.util.Map.class);
        verify(auditLogService).record(eq(1L), eq("create"), eq("goods_receipt"), eq(71L), detail.capture());
        assertThat(detail.getValue()).containsEntry("compensatesReceiptId", 70L);
        verify(auditLogService).record(eq(1L), eq("compensate"), eq("goods_receipt"), eq(70L), detail.capture());
        assertThat(detail.getValue()).containsEntry("receiptId", 71L);
        assertThat(original.getShortPending()).isFalse();

        received.setQtyReceived(new BigDecimal("10"));
        assertStatus(() -> service.create(request, 1L), HttpStatus.CONFLICT, "không giao thiếu");
    }

    @Test
    void acceptShort_onlyOwner_onlyOnce() {
        GoodsReceipt receipt = completedReceipt(72L);
        stubSingleLine(receipt, material(3L, "Mực", "kg")).setQtyReceived(new BigDecimal("7"));
        receipt.setShortPending(true);

        assertStatus(() -> service.acceptShort(72L, null, null), HttpStatus.FORBIDDEN, "Chỉ Chủ cửa hàng");
        asOwner();
        GoodsReceiptResponse done = service.acceptShort(72L, new ReceiptVarianceNoteRequest(" Kho còn đủ "), 1L);

        assertThat(done.delivery().shortPending()).isFalse();
        assertThat(done.delivery().shortDelivered()).isTrue();
        verify(auditLogService).record(1L, "accept_short", "goods_receipt", 72L,
                java.util.Map.of("code", receipt.getCode(), "items", "Mực 3 kg", "note", "Kho còn đủ"));
        assertStatus(() -> service.acceptShort(72L, new ReceiptVarianceNoteRequest(" Kho còn đủ "), 1L), HttpStatus.CONFLICT, "đã được quyết định");
    }

    @Test
    void acceptShort_blockedWhenCompensated_orNotShort() {
        GoodsReceipt receipt = completedReceipt(70L);
        GoodsReceiptLine line = stubSingleLine(receipt, material(3L, "Mực", "kg"));
        line.setQtyReceived(new BigDecimal("7"));
        when(auditLogService.historyOf("goods_receipt", 70L)).thenReturn(List.of(
                auditLog("compensate", java.util.Map.of("receiptId", 71, "receiptCode", "PN-0071"))));
        when(goodsReceiptRepository.findAllById(List.of(71L))).thenReturn(List.of(pendingReceipt(71L)));
        asOwner();
        // Phiếu nhập trước khi có bước này (shortPending trống) mà đã lập phiếu bù.
        assertStatus(() -> service.acceptShort(70L, null, 1L), HttpStatus.CONFLICT, "đã được quyết định");
        line.setQtyReceived(new BigDecimal("10"));
        assertStatus(() -> service.acceptShort(70L, null, 1L), HttpStatus.CONFLICT, "không giao thiếu");
    }

    @Test
    void compensation_completed_isLoggedOnOriginal_cancelled_reopensOriginal() {
        GoodsReceipt original = completedReceipt(70L);
        original.setShortPending(false);
        GoodsReceipt extra = pendingReceipt(71L);
        stubSingleLine(extra, material(3L, "Mực", "kg"));
        when(goodsReceiptRepository.findById(70L)).thenReturn(Optional.of(original));
        when(auditLogService.historyOf("goods_receipt", 71L)).thenReturn(List.of(
                auditLog("create", java.util.Map.of("compensatesReceiptId", 70))));

        service.complete(71L, singleLine(710L, "8"), null);
        verify(auditLogService).record(null, "compensation_completed", "goods_receipt", 70L,
                java.util.Map.of("code", original.getCode(), "items", extra.getCode() + ", còn thiếu Mực 2 kg"));
        assertThat(extra.getShortPending()).isTrue();
        assertThat(original.getShortPending()).isFalse();

        extra.setStatus(ReceiptStatus.PENDING);
        when(auditLogService.historyOf("goods_receipt", 70L)).thenReturn(List.of(
                auditLog("compensate", java.util.Map.of("receiptId", 71, "receiptCode", "PN-0071"))));
        when(goodsReceiptRepository.findAllById(List.of(71L))).thenReturn(List.of(extra));
        asOwner();
        service.cancel(71L, "Đặt nhầm", false, false, 1L);
        assertThat(original.getShortPending()).isTrue();
    }

    @Test
    void detail_showsCompensationLinks_bothWays() {
        GoodsReceipt original = completedReceipt(70L);
        GoodsReceipt extra = pendingReceipt(71L);
        when(goodsReceiptRepository.findById(70L)).thenReturn(Optional.of(original));
        when(goodsReceiptRepository.findById(71L)).thenReturn(Optional.of(extra));
        when(goodsReceiptRepository.findAllById(List.of(71L))).thenReturn(List.of(extra));
        when(goodsReceiptRepository.findAllById(List.of(70L))).thenReturn(List.of(original));
        // JSON đọc từ DB ra số nhỏ là Integer.
        when(auditLogService.historyOf("goods_receipt", 70L)).thenReturn(List.of(
                auditLog("compensate", java.util.Map.of("receiptId", 71, "receiptCode", "PN-0071"))));
        when(auditLogService.historyOf("goods_receipt", 71L)).thenReturn(List.of(
                auditLog("create", java.util.Map.of("compensatesReceiptId", 70))));

        ReceiptDetailResponse first = service.detail(70L);
        assertThat(first.compensations()).extracting(l -> l.id()).containsExactly(71L);
        assertThat(first.compensates()).isNull();
        assertThat(first.history()).extracting(e -> e.type()).contains("compensated");
        ReceiptDetailResponse second = service.detail(71L);
        assertThat(second.compensates().id()).isEqualTo(70L);
        assertThat(second.compensations()).isEmpty();
    }

    private GoodsReceipt completedReceipt(long id) {
        GoodsReceipt receipt = pendingReceipt(id);
        receipt.setStatus(ReceiptStatus.COMPLETED);
        receipt.setCompletedAt(NOW);
        receipt.setDeliveredOn(LocalDate.of(2026, 11, 23));
        return receipt;
    }

    private GoodsReceiptLine stubSingleLine(GoodsReceipt receipt, RawMaterial material) {
        long id = receipt.getId();
        GoodsReceiptLine line = line(id * 10, receipt, material, 1, "10");
        lenient().when(goodsReceiptRepository.findByIdForUpdate(id)).thenReturn(Optional.of(receipt));
        lenient().when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id)).thenReturn(List.of(line));
        lenient().when(rawMaterialRepository.findByIdForUpdate(material.getId())).thenReturn(Optional.of(material));
        lenient().when(rawMaterialStockService.receive(any(), any(), any(), any(), any(), any(), any(), any(), anyString()))
                .thenReturn(lot(id * 100, material, "NVL-" + id));
        return line;
    }

    private static RawReceiptCompleteRequest singleLine(long lineId, String received) {
        return new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                lineId, new BigDecimal(received), null, null, null, new BigDecimal("4000"))), null);
    }

    private static ReceiptExcessRequest excess(long lineId, String qty, LocalDate mfg, LocalDate exp) {
        return new ReceiptExcessRequest(
                List.of(new ReceiptExcessRequest.Line(lineId, new BigDecimal(qty), null, mfg, exp)), "Giá như cũ");
    }

    private static AuditLog auditLog(String action, java.util.Map<String, Object> detail) {
        AuditLog entry = new AuditLog();
        entry.setAction(action);
        entry.setDetail(detail);
        return entry;
    }

    private void asOwner() {
        AppRole role = new AppRole();
        org.springframework.test.util.ReflectionTestUtils.setField(role, "code", "owner");
        actor.setRole(role);
        when(userRepository.findById(1L)).thenReturn(Optional.of(actor));
    }

    @Test
    void get_legacyNotDelivered_showsNoDeliveryResult() {
        GoodsReceipt legacy = pendingReceipt(54L);
        legacy.setStatus(ReceiptStatus.CANCELLED);
        legacy.setDeliveryStatus(DeliveryStatus.NOT_DELIVERED);
        when(goodsReceiptRepository.findById(54L)).thenReturn(Optional.of(legacy));

        assertThat(service.get(54L).delivery().status()).isNull();
    }

    /** Nhập kho phiếu 1 dòng Đá lạnh (dự kiến 10) với ngày hàng về {@code deliveredOn} (trống = hôm nay). */
    private GoodsReceiptResponse completeDelivered(GoodsReceipt receipt, LocalDate deliveredOn, String received) {
        long id = receipt.getId();
        RawMaterial ice = material(3L, "Đá lạnh", "kg");
        GoodsReceiptLine iceLine = line(id * 10, receipt, ice, 1, "10");
        when(goodsReceiptRepository.findByIdForUpdate(id)).thenReturn(Optional.of(receipt));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(id)).thenReturn(List.of(iceLine));
        when(rawMaterialRepository.findByIdForUpdate(3L)).thenReturn(Optional.of(ice));
        when(rawMaterialStockService.receive(eq(ice), any(), any(), any(), any(), any(), eq(receipt), any(), anyString()))
                .thenReturn(lot(id * 100, ice, "NVL-" + id));
        return service.complete(id, new RawReceiptCompleteRequest(List.of(new RawReceiptCompleteLineRequest(
                id * 10, new BigDecimal(received), null, null, null, new BigDecimal("4000"))),
                "Hàng về ngày " + deliveredOn, deliveredOn), null);
    }

    // ---- Danh sách ----

    @Test
    void list_legacyRawReceiptWithoutLines_parsesNote_andIsCompleted() {
        GoodsReceipt stored = new GoodsReceipt();
        setId(stored, 9L);
        stored.setCode("PN-0001");
        stored.setReceiptType(ReceiptType.RAW);
        stored.setSource("Chợ");
        stored.setNote("Giao sáng — Đá lạnh: 12.5 kg");
        stored.setReceivedAt(Instant.parse("2026-11-06T10:00:00Z"));
        when(goodsReceiptRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(stored)));
        when(goodsReceiptLineRepository.findByReceipt_IdInOrderByLineNoAsc(List.of(9L))).thenReturn(List.of());

        var page = service.list(null, "raw", "completed", 1, 20);

        assertThat(page.items()).singleElement().satisfies(row -> {
            assertThat(row.status()).isEqualTo(ReceiptStatus.COMPLETED);
            assertThat(row.lines()).isEmpty();
            ReceiptItemResponse item = row.items().get(0);
            assertThat(item.name()).isEqualTo("Đá lạnh");
            assertThat(item.qty()).isEqualTo(12.5);
            assertThat(item.unit()).isEqualTo("kg");
        });
    }

    @Test
    void list_rejectsInvalidReceiptTypeOrStatus() {
        assertStatus(() -> service.list(null, "bogus", 1, 20), HttpStatus.BAD_REQUEST, "Loại phiếu không hợp lệ");
        assertStatus(() -> service.list(null, null, "bogus", 1, 20), HttpStatus.BAD_REQUEST, "Trạng thái phiếu không hợp lệ");
    }

    @Test
    void list_sortsByCode_descByDefault_ascWhenRequested() {
        when(goodsReceiptRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);

        service.list(null, null, null, null, 1, 20);
        service.list(null, null, null, " ASC ", 1, 20);
        service.list(null, null, null, "bogus", 1, 20);

        verify(goodsReceiptRepository, times(3)).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getAllValues()).extracting(p -> p.getSort().toString())
                .containsExactly("id: DESC", "id: ASC", "id: DESC");
    }

    @Test
    void parseRawItemsFromNote_readsSummaryAfterUserNote() {
        List<ReceiptItemResponse> items =
                GoodsReceiptService.parseRawItemsFromNote("Giao sáng — Đá lạnh: 12.5 kg; Muối: 2 bao");
        assertThat(items).hasSize(2);
        assertThat(items.get(0).name()).isEqualTo("Đá lạnh");
        assertThat(items.get(0).qty()).isEqualTo(12.5);
        assertThat(items.get(1).name()).isEqualTo("Muối");
        assertThat(items.get(1).unit()).isEqualTo("bao");
    }

    // ---- Giá niêm yết sau nhập TP từ lệnh SX: chỉ gợi ý, không tự đổi giá đang bán ----

    @Test
    void completeFinished_traysAlreadyPriced_keepListPrices() {
        Product product = new Product();
        setId(product, 7L);
        ProductVariant half = tray(product, 31L, 500);
        ProductVariant oneKg = tray(product, 32L, 1000);
        half.setListPrice(new BigDecimal("15000"));
        oneKg.setListPrice(new BigDecimal("30000"));
        stubFinishedReceipt(half, product, List.of(half, oneKg));

        service.completeFinished(50L, finishedRequest(), null);

        // Giá gợi ý 26.000 / 13.000 nhưng không ghi đè giá Chủ đang bán
        assertThat(oneKg.getListPrice()).isEqualByComparingTo("30000");
        assertThat(half.getListPrice()).isEqualByComparingTo("15000");
        verify(productVariantRepository, never()).save(any(ProductVariant.class));
    }

    @Test
    void completeFinished_trayWithoutPrice_staysUnpriced() {
        Product product = new Product();
        setId(product, 7L);
        ProductVariant half = tray(product, 31L, 500);
        ProductVariant oneKg = tray(product, 32L, 1000);
        half.setListPrice(BigDecimal.ZERO);
        stubFinishedReceipt(half, product, List.of(half, oneKg));

        service.completeFinished(50L, finishedRequest(), null);

        // Không tự ghi giá kể cả khay 0 ₫ / chưa có giá — Chủ áp dụng giá gợi ý (Inter 5 #6)
        assertThat(half.getListPrice()).isEqualByComparingTo("0");
        assertThat(oneKg.getListPrice()).isNull();
        verify(productVariantRepository, never()).save(any(ProductVariant.class));
    }

    @Test
    void completeFinished_rejectsMfgDateAfterToday() {
        ProductVariant oneKg = tray(new Product(), 32L, 1000);
        stubFinishedReceiptForMfgValidation(oneKg, null);

        assertStatus(
                () -> service.completeFinished(
                        50L,
                        new com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest(
                                "LO-TP-1",
                                LocalDate.of(2026, 11, 24),
                                LocalDate.of(2027, 5, 24),
                                10L,
                                10,
                                null),
                        null),
                HttpStatus.BAD_REQUEST,
                "Ngày sản xuất không được sau hôm nay");
    }

    @Test
    void completeFinished_rejectsMfgDateBeforeMaterialIssue() {
        ProductVariant oneKg = tray(new Product(), 32L, 1000);
        MaterialIssue issue = new MaterialIssue();
        setId(issue, 5L);
        issue.setCompletedAt(Instant.parse("2026-11-22T10:00:00Z"));
        stubFinishedReceiptForMfgValidation(oneKg, issue);

        assertStatus(
                () -> service.completeFinished(
                        50L,
                        new com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest(
                                "LO-TP-1",
                                LocalDate.of(2026, 11, 21),
                                LocalDate.of(2027, 5, 21),
                                10L,
                                10,
                                null),
                        null),
                HttpStatus.BAD_REQUEST,
                "Ngày sản xuất không được trước ngày xuất nguyên liệu");
    }

    /** Stub tối thiểu tới bước validate NSX (không cần giá / lô). */
    private void stubFinishedReceiptForMfgValidation(ProductVariant received, MaterialIssue issue) {
        GoodsReceipt receipt = pendingReceipt(50L);
        receipt.setReceiptType(ReceiptType.FINISHED);
        receipt.setProductionOrderId(70L);
        GoodsReceiptLine line = new GoodsReceiptLine();
        setId(line, 51L);
        line.setReceipt(receipt);
        line.setProductVariant(received);
        line.setLineNo(1);
        line.setQtyExpected(BigDecimal.TEN);
        ProductionOrder order = new ProductionOrder();
        setId(order, 70L);
        order.setCode("LSX-2026-0070");
        order.setStatus(ProductionOrderStatus.AWAITING_RECEIPT);
        order.setMaterialIssue(issue);
        when(goodsReceiptRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(receipt));
        when(locationRepository.findById(10L)).thenReturn(Optional.of(location));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(50L)).thenReturn(List.of(line));
        when(productionOrderRepository.findById(70L)).thenReturn(Optional.of(order));
    }

    private ProductionOrder stubFinishedReceipt(ProductVariant received, Product product, List<ProductVariant> variants) {
        GoodsReceipt receipt = pendingReceipt(50L);
        receipt.setReceiptType(ReceiptType.FINISHED);
        receipt.setProductionOrderId(70L);
        GoodsReceiptLine line = new GoodsReceiptLine();
        setId(line, 51L);
        line.setReceipt(receipt);
        line.setProductVariant(received);
        line.setLineNo(1);
        line.setQtyExpected(BigDecimal.TEN);
        ProductionOrder order = new ProductionOrder();
        setId(order, 70L);
        order.setCode("LSX-2026-0070");
        order.setStatus(ProductionOrderStatus.AWAITING_RECEIPT);
        order.setActualMaterialCost(new BigDecimal("100000"));
        order.setActualProductionCost(new BigDecimal("30000")); // ignored — OH tháng lúc khóa sổ

        when(goodsReceiptRepository.findByIdForUpdate(50L)).thenReturn(Optional.of(receipt));
        when(locationRepository.findById(10L)).thenReturn(Optional.of(location));
        when(goodsReceiptLineRepository.findByReceipt_IdOrderByLineNoAsc(50L)).thenReturn(List.of(line));
        when(productVariantRepository.findWithProductById(received.getId())).thenReturn(Optional.of(received));
        when(productionOrderRepository.findById(70L)).thenReturn(Optional.of(order));
        when(appConfigService.sellPriceFromUnitCost(
                        org.mockito.ArgumentMatchers.argThat(c -> c != null && c.compareTo(new BigDecimal("20000")) == 0)))
                .thenReturn(new BigDecimal("26000"));
        when(lotRepository.findByLotCodeIgnoreCase("LO-TP-1")).thenReturn(Optional.empty());
        when(lotRepository.saveAndFlush(any(Lot.class))).thenAnswer(inv -> {
            Lot lot = inv.getArgument(0);
            setId(lot, 90L);
            return lot;
        });
        when(productionOrderRepository.markCompletedAfterFinishedReceipt(70L)).thenReturn(1);
        return order;
    }

    private static com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest finishedRequest() {
        // NSX mặc định = clock test 2026-11-23 → HSD khóa = +6 tháng.
        return new com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest(
                "LO-TP-1", null, LocalDate.of(2027, 5, 23), 10L, 10, null);
    }

    private static ProductVariant tray(Product product, long id, int grams) {
        ProductVariant v = new ProductVariant();
        setId(v, id);
        v.setSku("SKU-" + id);
        v.setProduct(product);
        v.setUnitWeightG(grams);
        v.setActive(true);
        return v;
    }

    // ---- helpers ----

    private void stubSaveAndFlush(long id) {
        when(goodsReceiptRepository.saveAndFlush(any(GoodsReceipt.class))).thenAnswer(inv -> {
            GoodsReceipt g = inv.getArgument(0);
            setId(g, id);
            return g;
        });
    }

    private static ProductionOrder productionOrder(long id, String code, ProductionOrderStatus status) {
        ProductionOrder order = new ProductionOrder();
        setId(order, id);
        order.setCode(code);
        order.setStatus(status);
        return order;
    }

    private static GoodsReceiptRequest rawRequest(List<RawReceiptLineRequest> lines) {
        return new GoodsReceiptRequest(ReceiptType.RAW, null, null, null, lines, LocalDate.of(2026, 11, 25), 2L, null);
    }

    private static RawReceiptCompleteLineRequest split(
            long lineId, String qtyReceived, BigDecimal unitPrice, RawReceiptLotRequest... lots) {
        return new RawReceiptCompleteLineRequest(
                lineId, new BigDecimal(qtyReceived), null, null, null, unitPrice, List.of(lots));
    }

    private static RawReceiptCompleteRequest complete(RawReceiptCompleteLineRequest... lines) {
        return new RawReceiptCompleteRequest(List.of(lines), null);
    }

    private static RawMaterial material(long id, String name, String unit) {
        RawMaterial m = new RawMaterial();
        setId(m, id);
        m.setCode("NVL-" + id);
        m.setName(name);
        m.setUnit(unit);
        m.setActive(true);
        m.setQtyOnHand(BigDecimal.ZERO);
        return m;
    }

    private static com.hbsisms.feature.role.AppRole role(String code) {
        com.hbsisms.feature.role.AppRole role = new com.hbsisms.feature.role.AppRole();
        org.springframework.test.util.ReflectionTestUtils.setField(role, "code", code);
        return role;
    }

    private static GoodsReceipt pendingReceipt(long id) {
        GoodsReceipt r = new GoodsReceipt();
        setId(r, id);
        r.setCode("PN-" + id);
        r.setReceiptType(ReceiptType.RAW);
        r.setStatus(ReceiptStatus.PENDING);
        r.setSource("Chợ");
        r.setReceivedAt(Instant.parse("2026-11-22T01:00:00Z"));
        return r;
    }

    private static GoodsReceiptLine line(long id, GoodsReceipt receipt, RawMaterial m, int no, String expected) {
        GoodsReceiptLine l = new GoodsReceiptLine();
        setId(l, id);
        l.setReceipt(receipt);
        l.setRawMaterial(m);
        l.setLineNo(no);
        l.setQtyExpected(new BigDecimal(expected));
        return l;
    }

    private static RawMaterialLot lot(long id, RawMaterial m, String code) {
        RawMaterialLot lot = new RawMaterialLot();
        setId(lot, id);
        lot.setRawMaterial(m);
        lot.setLotCode(code);
        return lot;
    }

    private static void assertStatus(ThrowingCallable call, HttpStatus status, String messagePart) {
        assertThatThrownBy(call)
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(status);
                    assertThat(api.getMessage()).contains(messagePart);
                });
    }

    private static void setId(Object entity, Long id) {
        try {
            var field = entity.getClass().getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
