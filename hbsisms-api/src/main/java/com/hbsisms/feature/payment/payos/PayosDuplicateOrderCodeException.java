package com.hbsisms.feature.payment.payos;

import com.hbsisms.common.exception.ApiException;
import org.springframework.http.HttpStatus;

/**
 * PayOS trả {@code code = "231"} (trùng {@code orderCode} trên cổng PayOS — hay gặp khi DB local và VPS
 * dùng chung tài khoản PayOS nhưng lệch sequence). Kế thừa {@link ApiException} để giữ nguyên HTTP 400.
 */
class PayosDuplicateOrderCodeException extends ApiException {

    PayosDuplicateOrderCodeException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }
}
