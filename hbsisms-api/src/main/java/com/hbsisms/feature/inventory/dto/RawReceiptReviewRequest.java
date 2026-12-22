package com.hbsisms.feature.inventory.dto;

import jakarta.validation.constraints.Size;

/**
 * Body {@code POST /goods-receipts/{id}/completion-request/review}: Chủ duyệt / từ chối yêu cầu nhập kho, và khi duyệt
 * thì quyết luôn phần giao dư / thiếu vượt mức.
 *
 * @param excessAction {@code receive} = nhận phần dư, {@code reject} = không lấy, trả nhà cung cấp; bắt buộc khi có dư vượt mức
 * @param shortAction {@code accept} = chấp nhận thiếu, {@code compensate} = để lập phiếu bù; bắt buộc khi có thiếu vượt mức
 */
public record RawReceiptReviewRequest(
        boolean approved,
        @Size(max = 500, message = "Ghi chú tối đa 500 ký tự") String note,
        String excessAction,
        String shortAction) {}
