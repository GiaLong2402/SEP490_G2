package com.hbsisms.feature.inventory.dto;

import java.util.List;

/**
 * Các mã lô còn trống trong hôm nay của một nguyên liệu, đúng thứ tự máy sẽ cấp khi xác nhận nhập kho.
 * Chỉ để xem trước, không giữ chỗ: người khác nhập cùng nguyên liệu trước thì mã thật lùi sang số sau.
 */
public record NextLotCodesResponse(Long rawMaterialId, List<String> lotCodes) {
}
