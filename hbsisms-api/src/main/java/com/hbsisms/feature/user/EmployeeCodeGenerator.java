package com.hbsisms.feature.user;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sinh mã nhân viên {@code NV-001}, {@code NV-002}, … */
public final class EmployeeCodeGenerator {

    public static final String PREFIX = "NV-";
    private static final Pattern PATTERN = Pattern.compile("^" + Pattern.quote(PREFIX) + "(\\d{3})$");

    private EmployeeCodeGenerator() {
    }

    public static String nextCode(List<String> existingCodes) {
        int max = 0;
        for (String code : existingCodes) {
            if (code == null) {
                continue;
            }
            Matcher matcher = PATTERN.matcher(code);
            if (matcher.matches()) {
                max = Math.max(max, Integer.parseInt(matcher.group(1)));
            }
        }
        return PREFIX + String.format("%03d", max + 1);
    }
}
