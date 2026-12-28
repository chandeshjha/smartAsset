package com.aemtoolkit.core.util;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.Reader;
import javax.servlet.http.HttpServletResponse;
import org.apache.sling.api.SlingHttpServletRequest;

/** Small helpers shared by the servlets: JSON in/out, parameter parsing. */
public final class Http {

    public static final Gson GSON = new Gson();
    private static final int MAX_BODY_CHARS = 512 * 1024;

    private Http() {
    }

    public static void json(HttpServletResponse res, int status, Object body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.setCharacterEncoding("UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.getWriter().write(GSON.toJson(body));
    }

    public static void error(HttpServletResponse res, int status, String message) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        json(res, status, o);
    }

    /** Parses the request body as a JSON object (size-capped). */
    public static JsonObject readJsonObject(SlingHttpServletRequest req) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (Reader r = req.getReader()) {
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) != -1) {
                sb.append(buf, 0, n);
                if (sb.length() > MAX_BODY_CHARS) {
                    throw new IllegalArgumentException("Request body too large");
                }
            }
        }
        JsonElement el;
        try {
            el = GSON.fromJson(sb.toString(), JsonElement.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Request body is not valid JSON");
        }
        if (el == null || !el.isJsonObject()) {
            throw new IllegalArgumentException("A JSON object is expected");
        }
        return el.getAsJsonObject();
    }

    public static int intParam(SlingHttpServletRequest req, String name, int def, int min, int max) {
        String v = req.getParameter(name);
        if (v == null || v.trim().isEmpty()) {
            return def;
        }
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(v.trim())));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Parameter '" + name + "' must be a number");
        }
    }

    public static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? def : e.getAsString();
    }

    public static int integer(JsonObject o, String key, int def) {
        JsonElement e = o.get(key);
        try {
            return e == null || e.isJsonNull() ? def : e.getAsInt();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("'" + key + "' must be a number");
        }
    }

    /** Strips any client-side directory part from an uploaded file name. */
    public static String baseName(String name) {
        return name == null ? "" : name.replaceAll("^.*[\\\\/]", "");
    }
}
