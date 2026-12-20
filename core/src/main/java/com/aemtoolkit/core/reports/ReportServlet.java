package com.aemtoolkit.core.reports;

import com.aemtoolkit.core.ToolkitServlet;
import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.schedule.ScheduleApi;
import com.aemtoolkit.core.schedule.ScheduleService;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintWriter;
import javax.servlet.Servlet;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * GET  fields   - metadata property names seen under ?path= (for autocomplete)
 * GET  aemreports - rerunnable native AEM Assets reports under /var/dam/reports
 * POST run      - JSON ReportDefinition -&gt; preview rows
 * POST export   - JSON ReportDefinition -&gt; CSV download (.export.csv)
 * POST rerun    - {"reportId":"/var/dam/reports/<id>"} -&gt; native AEM report job
 * plus schedule operations (admin only), see {@link ScheduleApi}.
 */
@Component(service = Servlet.class, property = {
        "sling.servlet.resourceTypes=aemtoolkit/components/assetreports",
        "sling.servlet.selectors=fields",
        "sling.servlet.selectors=aemreports",
        "sling.servlet.selectors=run",
        "sling.servlet.selectors=export",
        "sling.servlet.selectors=rerun",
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
public class ReportServlet extends ToolkitServlet {

    private static final long serialVersionUID = 1L;

    @Reference
    private transient ReportService reports;

    @Reference
    private transient ToolkitSettings settings;

    @Reference
    private transient ScheduleService schedules;

    @Reference
    private transient OotbReportService ootbReports;

    @Override
    protected boolean handleGet(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        if ("aemreports".equals(selector)) {
            if (!settings.isAdmin(req.getResourceResolver())) {
                Http.error(res, 403, "Administrator privileges are required to manage AEM report schedules");
                return true;
            }
            JsonObject o = new JsonObject();
            o.add("reports", Http.GSON.toJsonTree(ootbReports.list(req.getResourceResolver())));
            Http.json(res, 200, o);
            return true;
        }
        if ("fields".equals(selector)) {
            String path = req.getParameter("path") == null ? "/content/dam" : req.getParameter("path");
            JsonObject o = new JsonObject();
            o.add("fields", Http.GSON.toJsonTree(reports.metadataFields(req.getResourceResolver(), path)));
            Http.json(res, 200, o);
            return true;
        }
        return ScheduleApi.handle(ScheduleService.TYPE_REPORT, selector, false, req, res, settings, schedules);
    }

    @Override
    protected boolean handlePost(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        switch (selector) {
            case "run": {
                ReportDefinition def = definition(req);
                Http.json(res, 200, reports.preview(req.getResourceResolver(), def));
                return true;
            }
            case "export": {
                ReportDefinition def = definition(req);
                res.setContentType("text/csv");
                res.setCharacterEncoding("UTF-8");
                res.setHeader("Content-Disposition", "attachment; filename=\"asset-report.csv\"");
                res.setHeader("Cache-Control", "no-store");
                res.setHeader("X-Content-Type-Options", "nosniff");
                PrintWriter w = res.getWriter();
                w.write('\uFEFF');                       // BOM so Excel detects UTF-8
                reports.writeCsv(req.getResourceResolver(), def, w);
                w.flush();
                return true;
            }
            case "rerun": {
                if (!settings.isAdmin(req.getResourceResolver())) {
                    Http.error(res, 403, "Administrator privileges are required to run saved AEM reports");
                    return true;
                }
                JsonObject body = Http.readJsonObject(req);
                String reportPath = ootbReports.submit(req.getResourceResolver(),
                        Http.str(body, "reportId", ""), req.getResourceResolver().getUserID());
                JsonObject result = new JsonObject();
                result.addProperty("reportId", reportPath);
                Http.json(res, 200, result);
                return true;
            }
            default:
                return ScheduleApi.handle(ScheduleService.TYPE_REPORT, selector, true, req, res, settings, schedules);
        }
    }

    private static ReportDefinition definition(SlingHttpServletRequest req) throws IOException {
        JsonObject body = Http.readJsonObject(req);
        ReportDefinition def = Http.GSON.fromJson(body, ReportDefinition.class);
        if (def == null) {
            throw new IllegalArgumentException("Report definition is required");
        }
        def.validate();
        return def;
    }
}
