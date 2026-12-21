package com.lisheng.exfakeplayer.util;

import org.jspecify.annotations.Nullable;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class TextUtil {
    private TextUtil() {
    }

    public static String requireNonNullNonEmpty(@Nullable String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
        return value;
    }

    public static String timestamp() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
    }

    public static String safeFileName(String raw) {
        return raw.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static String parseString(@Nullable String value, String fallback) {
        return value == null ? fallback : value;
    }
}
