package com.hbsisms.feature.inventory;

import com.hbsisms.feature.inventory.dto.RawLotDiscardRequest;
import com.hbsisms.feature.inventory.dto.RawLotDiscardResponse;
import com.hbsisms.security.AuthUser;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Thao tác trên một lô nguyên liệu (dòng 54: bỏ lô hết hạn / hư hỏng). */
@RestController
@RequestMapping("/raw-material-lots")
@PreAuthorize("hasAuthority('inventory')")
public class RawMaterialLotController {

    private final RawLotDiscardService rawLotDiscardService;

    public RawMaterialLotController(RawLotDiscardService rawLotDiscardService) {
        this.rawLotDiscardService = rawLotDiscardService;
    }

    /**
     * Bỏ lô (Thủ kho / Chủ / Admin). Chủ / Admin: bỏ ngay → 200. Nhân viên kho: tạo yêu cầu chờ Chủ duyệt → 202.
     */
    @PostMapping("/{id}/discard")
    @PreAuthorize("hasAuthority('inventory') and @roles.warehouseOps()")
    public ResponseEntity<RawLotDiscardResponse> discard(
            @PathVariable Long id, @RequestBody RawLotDiscardRequest request, @AuthenticationPrincipal AuthUser actor) {
        RawLotDiscardResponse result = rawLotDiscardService.submit(id, request, actor);
        return ResponseEntity.status(result.pendingApproval() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(result);
    }
}
