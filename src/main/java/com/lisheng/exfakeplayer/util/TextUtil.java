package com.lisheng.exfakeplayer.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class TextUtil {

    private TextUtil() {
    }

    public static String safeFileName(String raw) {
        if (raw == null) {
            return "null";
        }
        String safe = raw.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safe.isEmpty() ? "_" : safe;
    }

    public static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
    }
}
