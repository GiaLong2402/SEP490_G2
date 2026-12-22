package com.hbsisms.feature.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hbsisms.common.exception.ApiException;
import com.hbsisms.common.web.PageRequests;
import com.hbsisms.common.web.PageResponse;
import com.hbsisms.feature.inventory.dto.FinishedReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptRequest;
import com.hbsisms.feature.inventory.dto.GoodsReceiptResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptCompleteRequest;
import com.hbsisms.feature.inventory.dto.RawReceiptCompletionRequestResponse;
import com.hbsisms.feature.inventory.dto.RawReceiptReviewRequest;
import com.hbsisms.feature.inventory.dto.ReceiptCancelRequest;
import com.hbsisms.feature.inventory.dto.NextLotCodesResponse;
import com.hbsisms.feature.inventory.dto.ReceiptDetailResponse;
import com.hbsisms.feature.inventory.dto.ReceiptVarianceNoteRequest;
import com.hbsisms.feature.inventory.dto.ReceiptExcessRequest;
import com.hbsisms.feature.inventory.dto.ReceiptTotalResponse;
import com.hbsisms.feature.system.AppConfigService;
import com.hbsisms.security.AuthUser;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/goods-receipts")
@PreAuthorize("hasAuthority('inventory')")
public class GoodsReceiptController {

    private final GoodsReceiptService goodsReceiptService;
    private final RawReceiptApprovalService rawReceiptApprovalService;
    private final AppConfigService appConfigService;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public GoodsReceiptController(
            GoodsReceiptService goodsReceiptService,
            RawReceiptApprovalService rawReceiptApprovalService,
            AppConfigService appConfigService,
            ObjectMapper objectMapper,
            Validator validator) {
        this.goodsReceiptService = goodsReceiptService;
        this.rawReceiptApprovalService = rawReceiptApprovalService;
        this.appConfigService = appConfigService;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @GetMapping
    public PageResponse<GoodsReceiptResponse> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String receiptType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) String delivery,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "" + PageRequests.DEFAULT_PAGE_SIZE) int pageSize) {
        return goodsReceiptService.list(q, receiptType, status, sort, supplierId, delivery, from, to, page, pageSize);
    }

    /** Cộng tiền các phiếu nguyên liệu đã nhập kho khớp cùng bộ lọc với danh sách (dòng cộng cuối bảng). */
    @GetMapping("/total")
    public ReceiptTotalResponse total(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String receiptType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) String delivery,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return goodsReceiptService.total(q, receiptType, status, supplierId, delivery, from, to);
    }

    /** Quy định nhập kho đang cấu hình, để hiện cho cả kho và Chủ (màn Cấu hình chỉ Admin vào được). */
    @GetMapping("/rules")
    public RawReceiptRules rules() {
        return appConfigService.rawReceiptRules();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public GoodsReceiptResponse create(
            @Valid @RequestBody GoodsReceiptRequest request, @AuthenticationPrincipal AuthUser actor) {
        return goodsReceiptService.create(request, actor == null ? null : actor.id());
    }

    @GetMapping("/{id}")
    public GoodsReceiptResponse get(@PathVariable Long id) {
        return goodsReceiptService.get(id);
    }

    /** Trang chi tiết phiếu: kèm các lô đã nhập và lịch sử. */
    @GetMapping("/{id}/detail")
    public ReceiptDetailResponse detail(@PathVariable Long id) {
        return goodsReceiptService.detail(id);
    }

    /** Xem trước mã lô sẽ được cấp khi xác nhận nhập kho phiếu nguyên liệu. */
    @GetMapping("/{id}/lot-codes")
    public List<NextLotCodesResponse> nextLotCodes(@PathVariable Long id) {
        return goodsReceiptService.nextLotCodes(id);
    }

    /** Chủ cửa hàng / Admin nhận thêm phần giao dư của phiếu nguyên liệu đã nhập kho. */
    @PostMapping("/{id}/excess")
    public GoodsReceiptResponse receiveExcess(
            @PathVariable Long id,
            @Valid @RequestBody ReceiptExcessRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return goodsReceiptService.receiveExcess(id, request, actor == null ? null : actor.id());
    }

    /** Chủ cửa hàng / Admin chấp nhận phần giao thiếu, không nhập bù. */
    @PostMapping("/{id}/short/accept")
    public GoodsReceiptResponse acceptShort(
            @PathVariable Long id,
            @Valid @RequestBody ReceiptVarianceNoteRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return goodsReceiptService.acceptShort(id, request, actor == null ? null : actor.id());
    }

    /** Chủ cửa hàng / Admin không lấy phần giao dư còn chờ, kho trả lại nhà cung cấp. */
    @PostMapping("/{id}/excess/reject")
    public GoodsReceiptResponse rejectExcess(
            @PathVariable Long id,
            @Valid @RequestBody ReceiptVarianceNoteRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return goodsReceiptService.rejectExcess(id, request, actor == null ? null : actor.id());
    }

    /**
     * Xác nhận nhập kho phiếu đang chờ: NVL (dòng 47, body {@code lines[]}) hoặc TP từ lệnh SX (dòng 52,
     * body lô/vị trí/SL — khớp FE).
     */
    @PostMapping("/{id}/complete")
    public ResponseEntity<GoodsReceiptResponse> complete(
            @PathVariable Long id,
            @RequestBody JsonNode body,
            @AuthenticationPrincipal AuthUser actor) {
        Long actorId = actor == null ? null : actor.id();
        ReceiptType type = goodsReceiptService.requireType(id);
        if (type == ReceiptType.RAW) {
            // Nhân viên kho: 202 — đã gửi Chủ duyệt, tồn chưa cộng.
            GoodsReceiptResponse result =
                    rawReceiptApprovalService.submit(id, read(body, RawReceiptCompleteRequest.class), actor);
            return ResponseEntity.status(result.completionPending() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                    .body(result);
        }
        if (type == ReceiptType.FINISHED) {
            return ResponseEntity.ok(goodsReceiptService.completeFinished(
                    id, read(body, FinishedReceiptCompleteRequest.class), actorId));
        }
        throw ApiException.conflict("Loại phiếu không hỗ trợ xác nhận nhập kho");
    }

    /** Dữ liệu nhân viên kho đã khai của phiếu NVL đang chờ Chủ duyệt nhập kho. */
    @GetMapping("/{id}/completion-request")
    public RawReceiptCompletionRequestResponse completionRequest(@PathVariable Long id) {
        return rawReceiptApprovalService.pendingRequest(id);
    }

    /** Chủ duyệt / từ chối nhập kho, khi duyệt thì quyết luôn phần giao dư / thiếu vượt mức. */
    @PostMapping("/{id}/completion-request/review")
    public GoodsReceiptResponse reviewCompletion(
            @PathVariable Long id,
            @Valid @RequestBody RawReceiptReviewRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return rawReceiptApprovalService.review(id, request, actor);
    }

    /** Hủy phiếu còn chờ nhập. */
    @PostMapping("/{id}/cancel")
    public GoodsReceiptResponse cancel(
            @PathVariable Long id,
            @Valid @RequestBody ReceiptCancelRequest request,
            @AuthenticationPrincipal AuthUser actor) {
        return goodsReceiptService.cancel(
                id,
                request.reason(),
                Boolean.TRUE.equals(request.supplierLate()),
                Boolean.TRUE.equals(request.shelfLifeRejected()),
                actor == null ? null : actor.id());
    }

    private <T> T read(JsonNode body, Class<T> type) {
        T request;
        try {
            request = objectMapper.treeToValue(body, type);
        } catch (Exception ex) {
            throw ApiException.badRequest("Dữ liệu không hợp lệ");
        }
        if (request == null) {
            throw ApiException.badRequest("Dữ liệu không hợp lệ");
        }
        Set<ConstraintViolation<T>> violations = validator.validate(request);
        if (!violations.isEmpty()) {
            String message = violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(Collectors.joining("; "));
            throw ApiException.badRequest(message);
        }
        return request;
    }
}
