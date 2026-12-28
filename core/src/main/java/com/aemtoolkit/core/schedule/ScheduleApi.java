package com.aemtoolkit.core.schedule;

import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.assets.UnusedAssetService;
import com.aemtoolkit.core.reports.ReportDefinition;
import com.aemtoolkit.core.reports.OotbReportService;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;

/**
 * The schedule endpoints shared by the Unused Assets and Asset Reports tools. Admin only.
 * GET  schedules | outputs?id= | download?id=&amp;file=
 * POST schedule | unschedule {"id"} | runnow {"id"}
 */
public final class ScheduleApi {

    private static final List<String> GET_OPS = Arrays.asList("schedules", "outputs", "download");
    private static final List<String> POST_OPS = Arrays.asList("schedule", "unschedule", "runnow");

    private ScheduleApi() {
    }

    /** @return false if {@code selector} is not a schedule operation for this HTTP method */
    public static boolean handle(String type, String selector, boolean post, SlingHttpServletRequest req,
            SlingHttpServletResponse res, ToolkitSettings settings, ScheduleService svc) throws Exception {
        if (!(post ? POST_OPS : GET_OPS).contains(selector)) {
            return false;
        }
        if (!settings.isAdmin(req.getResourceResolver())) {
            Http.error(res, 403, "Administrator privileges are required to manage schedules");
            return true;
        }
        switch (selector) {
            case "schedules": {
                JsonObject o = new JsonObject();
                o.add("schedules", Http.GSON.toJsonTree(svc.list(type)));
                o.addProperty("minAgeDays", settings.getScheduledMinAgeDays());
                Http.json(res, 200, o);
                return true;
            }
            case "schedule": {
                JsonObject o = new JsonObject();
                o.addProperty("id", create(type, req, settings, svc));
                Http.json(res, 200, o);
                return true;
            }
            case "unschedule": {
                svc.delete(Http.str(Http.readJsonObject(req), "id", ""));
                Http.json(res, 200, new JsonObject());
                return true;
            }
            case "runnow": {
                svc.runNow(Http.str(Http.readJsonObject(req), "id", ""));
                Http.json(res, 200, new JsonObject());
                return true;
            }
            case "outputs": {
                JsonObject o = new JsonObject();
                o.add("outputs", Http.GSON.toJsonTree(svc.outputs(req.getParameter("id"))));
                Http.json(res, 200, o);
                return true;
            }
            default: {      // download
                byte[] data = svc.readOutput(req.getParameter("id"), req.getParameter("file"));
                if (data == null) {
                    Http.error(res, 404, "Output not found");
                    return true;
                }
                res.setStatus(200);
                res.setContentType("text/csv");
                res.setHeader("Content-Disposition", "attachment; filename=\"" + req.getParameter("file") + "\"");
                res.setHeader("Cache-Control", "no-store");
                res.setHeader("X-Content-Type-Options", "nosniff");
                res.setContentLength(data.length);
                res.getOutputStream().write(data);
                return true;
            }
        }
    }

    private static String create(String type, SlingHttpServletRequest req, ToolkitSettings settings,
            ScheduleService svc) throws Exception {
        JsonObject body = Http.readJsonObject(req);
        String title = Http.str(body, "title", "").trim();
        if (title.isEmpty()) {
            title = ScheduleService.TYPE_ARCHIVE.equals(type) ? "Archive unused assets" : "Asset report";
        }
        if (title.length() > 100) {
            title = title.substring(0, 100);
        }
        ScheduleSpec spec = ScheduleSpec.of(Http.str(body, "frequency", ""), Http.str(body, "time", ""),
                Http.str(body, "dayOfWeek", ""), Http.integer(body, "dayOfMonth", 1));

        String params;
        if (ScheduleService.TYPE_ARCHIVE.equals(type)) {
            String path = UnusedAssetService.cleanFolderPath(Http.str(body, "path", "/content/dam"));
            int minAge = settings.getScheduledMinAgeDays();
            int age = Http.integer(body, "olderThanDays", minAge);
            if (age < minAge) {
                throw new IllegalArgumentException(
                        "Scheduled archiving only touches assets at least " + minAge + " days old");
            }
            JsonObject p = new JsonObject();
            p.addProperty("path", path);
            p.addProperty("olderThanDays", age);
            params = p.toString();
        } else if (body.has("reportId")) {
            String reportPath = OotbReportService.validateReportPath(Http.str(body, "reportId", ""));
            JsonObject p = new JsonObject();
            p.addProperty("reportId", reportPath);
            return svc.create(ScheduleService.TYPE_OOTB_REPORT, title, spec, p.toString(),
                    req.getResourceResolver().getUserID());
        } else {
            JsonElement el = body.get("definition");
            if (el == null || !el.isJsonObject()) {
                throw new IllegalArgumentException("'definition' is required");
            }
            ReportDefinition def = Http.GSON.fromJson(el, ReportDefinition.class);
            def.validate();
            params = Http.GSON.toJson(def);
        }
        return svc.create(type, title, spec, params, req.getResourceResolver().getUserID());
    }
}
