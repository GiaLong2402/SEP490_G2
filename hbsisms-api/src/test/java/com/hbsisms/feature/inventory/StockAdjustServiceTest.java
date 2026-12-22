package com.hbsisms.feature.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hbsisms.common.exception.ApiException;
import com.hbsisms.feature.approval.ApprovalStatus;
import com.hbsisms.feature.approval.ApprovalTask;
import com.hbsisms.feature.approval.ApprovalTaskRepository;
import com.hbsisms.feature.approval.ApprovalType;
import com.hbsisms.feature.catalog.ProductVariant;
import com.hbsisms.feature.inventory.dto.AdjustStockRequest;
import com.hbsisms.feature.inventory.dto.AdjustStockResponse;
import com.hbsisms.feature.system.AuditLogService;
import com.hbsisms.feature.system.OwnerNotifier;
import com.hbsisms.feature.user.AppUser;
import com.hbsisms.feature.user.UserRepository;
import com.hbsisms.security.AuthUser;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class StockAdjustServiceTest {

    private static final AuthUser OWNER = new AuthUser(1L, "owner", "owner", Set.of("inventory", "approve"));
    private static final AuthUser WAREHOUSE = new AuthUser(3L, "kho", "warehouse", Set.of("inventory"));

    @Mock
    private StockService stockService;
    @Mock
    private StockRepository stockRepository;
    @Mock
    private StockAdjustRequestRepository requestRepository;
    @Mock
    private ApprovalTaskRepository approvalTaskRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private OwnerNotifier ownerNotifier;

    private StockAdjustService service;
    private Stock stock;
    private AppUser warehouseUser;

    @BeforeEach
    void setUp() {
        service = new StockAdjustService(
                stockService,
                stockRepository,
                requestRepository,
                approvalTaskRepository,
                userRepository,
                auditLogService,
                ownerNotifier);

        ProductVariant variant = new ProductVariant();
        setId(variant, 1L);
        variant.setSku("TOM-1");
        Lot lot = new Lot();
        setId(lot, 7L);
        lot.setLotCode("LOT-A");
        Location location = new Location();
        setId(location, 10L);
        stock = new Stock();
        setId(stock, 99L);
        stock.setVariant(variant);
        stock.setLot(lot);
        stock.setLocation(location);
        stock.setQtyAvailable(8);

        warehouseUser = new AppUser();
        setId(warehouseUser, 3L);
    }

    @Test
    void submit_byApprover_adjustsImmediately() {
        AdjustStockResponse result = service.submit(new AdjustStockRequest(99L, -2, " hỏng "), OWNER);

        assertThat(result).isNull();
        verify(stockService).adjustByStockId(99L, -2, "hỏng", 1L);
        verify(requestRepository, never()).saveAndFlush(any());
        verify(approvalTaskRepository, never()).save(any());
    }

    @Test
    void submit_byWarehouseStaff_opensApprovalWithoutTouchingStock() {
        when(stockRepository.findWithDetailsById(99L)).thenReturn(Optional.of(stock));
        when(userRepository.findById(3L)).thenReturn(Optional.of(warehouseUser));
        when(requestRepository.saveAndFlush(any())).thenAnswer(inv -> {
            StockAdjustRequest r = inv.getArgument(0);
            setId(r, 50L);
            return r;
        });

        AdjustStockResponse result = service.submit(new AdjustStockRequest(99L, -2, "Đếm thiếu"), WAREHOUSE);

        assertThat(result.pendingApproval()).isTrue();
        assertThat(result.requestId()).isEqualTo(50L);
        verify(stockService, never()).adjustByStockId(anyLong(), anyInt(), any(), any());
        verify(stockService, never()).adjust(any(), anyInt());

        ArgumentCaptor<ApprovalTask> task = ArgumentCaptor.forClass(ApprovalTask.class);
        verify(approvalTaskRepository).save(task.capture());
        assertThat(task.getValue().getApprovalType()).isEqualTo(ApprovalType.STOCK_ADJUST);
        assertThat(task.getValue().getRefType()).isEqualTo(StockAdjustService.REF_TYPE);
        assertThat(task.getValue().getRefId()).isEqualTo(50L);
        assertThat(task.getValue().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(task.getValue().getTitle()).contains("LOT-A", "-2 khay", "TOM-1", "Đếm thiếu");
        verify(ownerNotifier).notifyOwners(eq("approval"), any(), any(), eq("/approvals"));
    }

    @Test
    void submit_byWarehouseStaff_rejectsDeductMoreThanAvailable() {
        when(stockRepository.findWithDetailsById(99L)).thenReturn(Optional.of(stock));

        assertThatThrownBy(() -> service.submit(new AdjustStockRequest(99L, -9, "Đếm thiếu"), WAREHOUSE))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(requestRepository, never()).saveAndFlush(any());
    }

    @Test
    void submit_rejectsZeroDelta() {
        assertThatThrownBy(() -> service.submit(new AdjustStockRequest(99L, 0, "x"), WAREHOUSE))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void applyDecision_approved_adjustsStock() {
        StockAdjustRequest request = pendingRequest(-2);
        when(requestRepository.findDetailedById(50L)).thenReturn(Optional.of(request));
        AppUser owner = new AppUser();
        setId(owner, 1L);

        service.applyDecision(50L, true, owner, null);

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        ArgumentCaptor<StockMutation> mutation = ArgumentCaptor.forClass(StockMutation.class);
        verify(stockService).adjust(mutation.capture(), eq(-2));
        assertThat(mutation.getValue().qty()).isEqualTo(2);
        assertThat(mutation.getValue().refType()).isEqualTo(StockAdjustService.REF_TYPE);
        assertThat(mutation.getValue().refId()).isEqualTo(50L);
    }

    @Test
    void applyDecision_rejected_leavesStock() {
        StockAdjustRequest request = pendingRequest(3);
        when(requestRepository.findDetailedById(50L)).thenReturn(Optional.of(request));

        service.applyDecision(50L, false, new AppUser(), "Không đúng");

        assertThat(request.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(request.getReviewNote()).isEqualTo("Không đúng");
        verify(stockService, never()).adjust(any(), anyInt());
    }

    @Test
    void applyDecision_whenAlreadyDecided_conflict() {
        StockAdjustRequest request = pendingRequest(3);
        request.setStatus(ApprovalStatus.APPROVED);
        when(requestRepository.findDetailedById(50L)).thenReturn(Optional.of(request));

        assertThatThrownBy(() -> service.applyDecision(50L, true, new AppUser(), null))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException) ex).getStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(stockService, never()).adjust(any(), anyInt());
    }

    private StockAdjustRequest pendingRequest(int delta) {
        StockAdjustRequest request = new StockAdjustRequest();
        setId(request, 50L);
        request.setStock(stock);
        request.setQtyDelta(delta);
        request.setReason("Đếm thiếu");
        request.setStatus(ApprovalStatus.PENDING);
        return request;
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
