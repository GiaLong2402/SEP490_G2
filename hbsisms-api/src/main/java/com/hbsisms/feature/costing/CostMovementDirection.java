package com.hbsisms.feature.costing;

/** Chiều giao dịch trên sổ lịch sử WAC. */
public enum CostMovementDirection {
    IN,
    OUT,
    /** Đánh giá lại giá trị tồn (giữ SL, đổi ĐG/WAC) — vd. áp giá mua NVL mới. */
    ADJUST
}
