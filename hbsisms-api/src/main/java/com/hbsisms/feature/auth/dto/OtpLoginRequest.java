package com.hbsisms.feature.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Task 1 Inter 2 — login with Firebase (or stub) ID token after phone OTP.
 *
 * @param keepLoggedIn "Duy trì đăng nhập": customer gets a long, self-renewing session (optional, default false)
 */
public record OtpLoginRequest(
        @NotBlank(message = "idToken là bắt buộc") @Size(max = 4096) String idToken,
        Boolean keepLoggedIn) {

    public OtpLoginRequest(String idToken) {
        this(idToken, null);
    }

    public boolean remember() {
        return Boolean.TRUE.equals(keepLoggedIn);
    }

    @Override
    public String toString() {
        return "OtpLoginRequest[idToken=***, keepLoggedIn=" + keepLoggedIn + "]";
    }
}
