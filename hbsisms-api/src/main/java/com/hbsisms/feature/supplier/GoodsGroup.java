package com.hbsisms.feature.supplier;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.hbsisms.common.exception.ApiException;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Nhóm hàng một nhà cung cấp bán, để người lập phiếu nhập không chọn nhầm nhà cung cấp. JSON dạng chữ thường:
 * cold | tray | bag | spice.
 */
public enum GoodsGroup {
    /** Kho lạnh: mọi hải sản (cá, mực, tôm…). */
    COLD("Hải sản (kho lạnh)"),
    /** Kho khô: khay. */
    TRAY("Khay"),
    /** Kho khô: túi. */
    BAG("Túi"),
    /** Kho khô: gia vị. */
    SPICE("Gia vị");

    private static final Pattern SEAFOOD = Pattern.compile("\\b(muc|tom|ca|cua|ghe|bach tuoc|hai san|ngao|so|oc)\\b");
    private static final Pattern SPICES = Pattern.compile("(gia vi|muoi|duong|tieu|ot|toi|bot ngot|mam|sa te|spice)");

    private final String label;

    GoodsGroup(String label) {
        this.label = label;
    }

    /** Tên hiện cho người dùng, vd "Gia vị". */
    public String label() {
        return label;
    }

    /**
     * Nhóm hàng của một nguyên liệu (giống materialGoodsGroup ở web nội bộ): cất ở khu lạnh (mã khu bắt đầu LANH)
     * hoặc tên là hải sản → COLD; tên có "khay" → TRAY, "túi" → BAG, gia vị (muối, đường, tiêu…) → SPICE.
     * Không đoán được (vd. màng bọc) → null, không ràng buộc nhà cung cấp.
     */
    public static GoodsGroup ofMaterial(String name, String locationCode) {
        if (locationCode != null && locationCode.toUpperCase(Locale.ROOT).startsWith("LANH")) {
            return COLD;
        }
        if (name == null) {
            return null;
        }
        String folded = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'd')
                .toLowerCase(Locale.ROOT);
        if (folded.contains("khay")) {
            return TRAY;
        }
        if (folded.contains("tui")) {
            return BAG;
        }
        if (SPICES.matcher(folded).find()) {
            return SPICE;
        }
        if (SEAFOOD.matcher(folded).find()) {
            return COLD;
        }
        return null;
    }

    @JsonValue
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Bỏ trống → null. */
    @JsonCreator
    public static GoodsGroup fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return Arrays.stream(values())
                .filter(g -> g.code().equals(code.trim().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> ApiException.badRequest("Nhóm hàng không hợp lệ"));
    }
}
