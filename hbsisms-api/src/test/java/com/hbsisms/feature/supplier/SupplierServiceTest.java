package com.hbsisms.feature.supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.supplier.dto.SupplierRequest;
import com.hbsisms.feature.supplier.dto.SupplierResponse;
import com.hbsisms.feature.system.AuditLogService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class SupplierServiceTest {

    @Mock
    private SupplierRepository supplierRepository;
    @Mock
    private AuditLogService auditLogService;

    private SupplierService service;

    @BeforeEach
    void setUp() {
        service = new SupplierService(supplierRepository, auditLogService);
    }

    private static SupplierRequest request(String name) {
        return new SupplierRequest(name, SupplierType.VESSEL, "Anh Ba", "0905 123 456", null, null, null, null, true);
    }

    private static Supplier existing(long id, String code, String name, boolean active) {
        Supplier s = new Supplier();
        ReflectionTestUtils.setField(s, "id", id);
        s.setCode(code);
        s.setName(name);
        s.setNameKey(SupplierService.nameKey(name));
        s.setActive(active);
        return s;
    }

    @Test
    void nameKey_ignoresCaseAccentsAndSpaces() {
        assertThat(SupplierService.nameKey("Đội tàu  Hòa Bình")).isEqualTo("doi-tau-hoa-binh");
        assertThat(SupplierService.nameKey("hoa binh")).isEqualTo(SupplierService.nameKey("Hòa Bình"));
    }

    @Test
    void supplierType_codeIsLowercaseAndParsesLoosely() {
        assertThat(SupplierType.VESSEL.code()).isEqualTo("vessel");
        assertThat(SupplierType.fromCode(" Market ")).isEqualTo(SupplierType.MARKET);
        assertThat(SupplierType.fromCode("")).isNull();
        assertThatThrownBy(() -> SupplierType.fromCode("ship")).isInstanceOf(ApiException.class);
    }

    @Test
    void nextCode_continuesAfterHighestNccCode() {
        assertThat(SupplierService.nextCode(List.of())).isEqualTo("NCC-001");
        assertThat(SupplierService.nextCode(List.of("NCC-001", "NCC-012", "NCC-ABC"))).isEqualTo("NCC-013");
    }

    @Test
    void create_savesWithCodeNormalizedPhoneAndAudits() {
        when(supplierRepository.existsByNameKey("doi-tau-hoa-binh")).thenReturn(false);
        when(supplierRepository.findAllCodes()).thenReturn(List.of("NCC-002"));

        SupplierResponse res = service.create(request("  Đội tàu   Hòa Bình "), 7L);

        ArgumentCaptor<Supplier> saved = ArgumentCaptor.forClass(Supplier.class);
        verify(supplierRepository).save(saved.capture());
        assertThat(saved.getValue().getCode()).isEqualTo("NCC-003");
        assertThat(saved.getValue().getName()).isEqualTo("Đội tàu Hòa Bình");
        assertThat(saved.getValue().getPhone()).isEqualTo("0905123456");
        assertThat(saved.getValue().getSupplierType()).isEqualTo(SupplierType.VESSEL);
        assertThat(res.receiptCount()).isZero();
        verify(auditLogService).record(eq(7L), eq("create"), eq("supplier"), any(), anyMap());
    }

    @Test
    void create_duplicateNameWithoutAccents_conflict() {
        when(supplierRepository.existsByNameKey("hoa-binh")).thenReturn(true);

        assertThatThrownBy(() -> service.create(request("hoa binh"), 1L))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(supplierRepository, never()).save(any());
    }

    @Test
    void create_defaultsTypeOtherAndActive() {
        when(supplierRepository.findAllCodes()).thenReturn(List.of());
        SupplierRequest req = new SupplierRequest("Chợ Hàn", null, null, null, null, null, null, null, null);

        service.create(req, null);

        ArgumentCaptor<Supplier> saved = ArgumentCaptor.forClass(Supplier.class);
        verify(supplierRepository).save(saved.capture());
        assertThat(saved.getValue().getSupplierType()).isEqualTo(SupplierType.OTHER);
        assertThat(saved.getValue().isActive()).isTrue();
    }

    @Test
    void create_invalidPhoneTaxOrEmail_badRequest() {
        SupplierRequest badPhone = new SupplierRequest("A", null, null, "12345", null, null, null, null, true);
        SupplierRequest badTax = new SupplierRequest("B", null, null, null, null, "12AB", null, null, true);
        SupplierRequest badEmail = new SupplierRequest("C", null, null, null, "abc", null, null, null, true);

        for (SupplierRequest req : List.of(badPhone, badTax, badEmail)) {
            assertThatThrownBy(() -> service.create(req, 1L))
                    .isInstanceOf(ApiException.class)
                    .extracting(e -> ((ApiException) e).getStatus())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
        verify(supplierRepository, never()).save(any());
    }

    @Test
    void create_landlinePhoneAccepted() {
        when(supplierRepository.findAllCodes()).thenReturn(List.of());
        SupplierRequest req = new SupplierRequest("Đại lý bao bì", null, null, "+84 236 3812 345", null, "0401234567", null, null, true);

        service.create(req, 1L);

        ArgumentCaptor<Supplier> saved = ArgumentCaptor.forClass(Supplier.class);
        verify(supplierRepository).save(saved.capture());
        assertThat(saved.getValue().getPhone()).isEqualTo("02363812345");
    }

    @Test
    void update_deactivate_keepsCodeAndReturnsStats() {
        Supplier s = existing(5L, "NCC-005", "Chợ Hàn", true);
        when(supplierRepository.findById(5L)).thenReturn(Optional.of(s));
        Instant last = Instant.parse("2026-11-30T03:00:00Z");
        when(supplierRepository.receiptStats(List.of(5L))).thenReturn(List.<Object[]>of(new Object[] {5L, 4L, last}));
        SupplierRequest req = new SupplierRequest("Chợ Hàn", SupplierType.MARKET, null, null, null, null, null, null, false);

        SupplierResponse res = service.update(5L, req, 2L);

        assertThat(res.code()).isEqualTo("NCC-005");
        assertThat(res.isActive()).isFalse();
        assertThat(res.receiptCount()).isEqualTo(4L);
        assertThat(res.lastReceiptAt()).isEqualTo(last);
        verify(auditLogService).record(eq(2L), eq("update"), eq("supplier"), eq(5L), anyMap());
    }

    @Test
    void update_nameTakenByAnother_conflict() {
        Supplier s = existing(5L, "NCC-005", "Chợ Hàn", true);
        when(supplierRepository.findById(5L)).thenReturn(Optional.of(s));
        when(supplierRepository.existsByNameKeyAndIdNot("tau-hoa-binh", 5L)).thenReturn(true);

        assertThatThrownBy(() -> service.update(5L, request("Tàu Hòa Bình"), 1L))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void update_missing_notFound() {
        when(supplierRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(99L, request("X"), 1L))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_mapsStatsAndRejectsBadStatus() {
        Supplier a = existing(1L, "NCC-001", "Chợ Hàn", true);
        Supplier b = existing(2L, "NCC-002", "Tàu Hòa Bình", true);
        when(supplierRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenAnswer(inv -> new PageImpl<>(List.of(a, b), (Pageable) inv.getArgument(1), 2));
        when(supplierRepository.receiptStats(List.of(1L, 2L)))
                .thenReturn(List.<Object[]>of(new Object[] {2L, 3L, Instant.parse("2026-11-29T00:00:00Z")}));

        PageResponse<SupplierResponse> page = service.search("hoa", "active", null, null, null, 1, 15);

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items().get(0).receiptCount()).isZero();
        assertThat(page.items().get(1).receiptCount()).isEqualTo(3);
        assertThatThrownBy(() -> service.search(null, "abc", null, null, null, 1, 15)).isInstanceOf(ApiException.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void search_sortByCode_ascByDefault_descWhenAsked() {
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        when(supplierRepository.findAll(any(Specification.class), pageable.capture()))
                .thenAnswer(inv -> new PageImpl<>(List.of(), (Pageable) inv.getArgument(1), 0));

        service.search(null, null, null, null, null, 1, 15);
        service.search(null, null, null, null, "DESC", 1, 15);

        assertThat(pageable.getAllValues().get(0).getSort().getOrderFor("id").isAscending()).isTrue();
        assertThat(pageable.getAllValues().get(1).getSort().getOrderFor("id").isDescending()).isTrue();
    }

    @Test
    void requireActive_rejectsMissingOrInactive() {
        Supplier off = existing(3L, "NCC-003", "Chợ cũ", false);
        when(supplierRepository.findById(3L)).thenReturn(Optional.of(off));

        assertThatThrownBy(() -> service.requireActive(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.requireActive(3L))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("ngừng hợp tác");
    }

    @Test
    void create_savesGoodsGroupsInFixedOrder_withoutDuplicates() {
        when(supplierRepository.findAllCodes()).thenReturn(List.of());
        SupplierRequest req = new SupplierRequest("Bao bì Minh An", SupplierType.COMPANY, null, null, null, null, null, null, true,
                java.util.Arrays.asList(GoodsGroup.BAG, GoodsGroup.TRAY, GoodsGroup.BAG, null));

        SupplierResponse res = service.create(req, 1L);

        assertThat(res.goodsGroups()).containsExactly(GoodsGroup.TRAY, GoodsGroup.BAG);
    }

    @Test
    void goodsGroupsConverter_roundTrips() {
        GoodsGroupsConverter c = new GoodsGroupsConverter();
        assertThat(c.convertToDatabaseColumn(java.util.EnumSet.of(GoodsGroup.SPICE, GoodsGroup.COLD))).isEqualTo("COLD,SPICE");
        assertThat(c.convertToDatabaseColumn(java.util.EnumSet.noneOf(GoodsGroup.class))).isNull();
        assertThat(c.convertToEntityAttribute("COLD, SPICE,UNKNOWN")).containsExactly(GoodsGroup.COLD, GoodsGroup.SPICE);
        assertThat(c.convertToEntityAttribute(null)).isEmpty();
    }

    @Test
    void delete_removesSupplierWithoutAnyReceipt() {
        Supplier s = new Supplier();
        ReflectionTestUtils.setField(s, "id", 8L);
        s.setName("xin chào");
        when(supplierRepository.findById(8L)).thenReturn(Optional.of(s));
        when(supplierRepository.countAllReceipts(8L)).thenReturn(0L);

        service.delete(8L, 1L);

        verify(supplierRepository).delete(s);
        verify(auditLogService).record(eq(1L), eq("delete"), eq(SupplierService.REF_TYPE), eq(8L), anyMap());
    }

    @Test
    void delete_refusesWhenSupplierHasReceipts_evenCancelled() {
        Supplier s = new Supplier();
        ReflectionTestUtils.setField(s, "id", 1L);
        s.setName("Tàu đánh bắt");
        when(supplierRepository.findById(1L)).thenReturn(Optional.of(s));
        when(supplierRepository.countAllReceipts(1L)).thenReturn(2L);

        assertThatThrownBy(() -> service.delete(1L, 1L))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(supplierRepository, never()).delete(any(Supplier.class));
    }
}
