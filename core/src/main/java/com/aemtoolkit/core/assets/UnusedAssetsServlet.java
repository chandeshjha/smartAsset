package com.aemtoolkit.core.assets;

import com.aemtoolkit.core.ToolkitServlet;
import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.schedule.ScheduleApi;
import com.aemtoolkit.core.schedule.ScheduleService;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import javax.servlet.Servlet;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * GET  scan      - one batch of the unused-asset scan (path, offset, batch, olderThanDays)
 * GET  archived  - assets currently in the archive
 * POST archive   - {"paths":[...]}   moves assets to the archive (uses the CALLER's permissions)
 * POST restore   - {"paths":[...]}   moves archived assets back
 * plus schedule operations (admin only), see {@link ScheduleApi}.
 */
@Component(service = Servlet.class, property = {
        "sling.servlet.resourceTypes=aemtoolkit/components/unusedassets",
        "sling.servlet.selectors=scan",
        "sling.servlet.selectors=archived",
        "sling.servlet.selectors=archive",
        "sling.servlet.selectors=restore",
        "sling.servlet.selectors=schedules",
        "sling.servlet.selectors=schedule",
        "sling.servlet.selectors=unschedule",
        "sling.servlet.selectors=runnow",
        "sling.servlet.selectors=outputs",
        "sling.servlet.selectors=download",
        "sling.servlet.extensions=json",
        "sling.servlet.extensions=csv",
        "sling.servlet.methods=GET",
        "sling.servlet.methods=POST"
})
public class UnusedAssetsServlet extends ToolkitServlet {

    private static final long serialVersionUID = 1L;
    private static final int MAX_PATHS_PER_REQUEST = 200;

    @Reference
    private transient UnusedAssetService service;

    @Reference
    private transient ToolkitSettings settings;

    @Reference
    private transient ScheduleService schedules;

    @Override
    protected boolean handleGet(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        switch (selector) {
            case "scan": {
                String path = req.getParameter("path") == null ? "/content/dam" : req.getParameter("path");
                int offset = Http.intParam(req, "offset", 0, 0, Integer.MAX_VALUE);
                int batch = Http.intParam(req, "batch", settings.getScanBatchSize(), 1, settings.getScanBatchSize());
                int age = Http.intParam(req, "olderThanDays", 0, 0, 36500);
                Http.json(res, 200, service.scan(req.getResourceResolver(), path, offset, batch, age));
                return true;
            }
            case "archived": {
                int offset = Http.intParam(req, "offset", 0, 0, Integer.MAX_VALUE);
                int limit = Http.intParam(req, "limit", 100, 1, 500);
                JsonObject o = new JsonObject();
                o.add("items", Http.GSON.toJsonTree(service.listArchived(req.getResourceResolver(), offset, limit)));
                o.addProperty("archivePath", settings.getArchivePath());
                Http.json(res, 200, o);
                return true;
            }
            default:
                return ScheduleApi.handle(ScheduleService.TYPE_ARCHIVE, selector, false, req, res, settings, schedules);
        }
    }

    @Override
    protected boolean handlePost(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        switch (selector) {
            case "archive":
                Http.json(res, 200, service.archive(req.getResourceResolver(), pathsFrom(req)));
                return true;
            case "restore":
                Http.json(res, 200, service.restore(req.getResourceResolver(), pathsFrom(req)));
                return true;
            default:
                return ScheduleApi.handle(ScheduleService.TYPE_ARCHIVE, selector, true, req, res, settings, schedules);
        }
    }

    private static List<String> pathsFrom(SlingHttpServletRequest req) throws java.io.IOException {
        JsonObject body = Http.readJsonObject(req);
        JsonElement el = body.get("paths");
        if (el == null || !el.isJsonArray()) {
            throw new IllegalArgumentException("'paths' must be an array");
        }
        JsonArray arr = el.getAsJsonArray();
        if (arr.size() == 0 || arr.size() > MAX_PATHS_PER_REQUEST) {
            throw new IllegalArgumentException("Send between 1 and " + MAX_PATHS_PER_REQUEST + " paths per request");
        }
        List<String> paths = new ArrayList<>();
        for (JsonElement e : arr) {
            paths.add(e.getAsString());
        }
        return paths;
    }
}
