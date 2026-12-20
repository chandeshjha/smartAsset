package com.aemtoolkit.core.util;

import java.util.regex.Pattern;

/**
 * Best-effort scrubbing of log text before it leaves AEM for a third-party AI service.
 * Not a guarantee: logs can contain anything. The UI makes AI an explicit per-run opt-in.
 */
public final class Redactor {

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern IPV4 = Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+[\\w\\-.~+/]+=*");
    private static final Pattern SECRET_KV = Pattern.compile(
            "(?i)(password|passwd|pwd|secret|token|api[_-]?key|authorization)\\s*[=:]\\s*\\S+");

    private Redactor() {
    }

    public static String redact(String text) {
        if (text == null) {
            return "";
        }
        String s = BEARER.matcher(text).replaceAll("Bearer <redacted>");
        s = SECRET_KV.matcher(s).replaceAll("$1=<redacted>");
        s = EMAIL.matcher(s).replaceAll("<email>");
        s = IPV4.matcher(s).replaceAll("<ip>");
        return s;
    }
}
