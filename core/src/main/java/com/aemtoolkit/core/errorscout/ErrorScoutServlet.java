package com.aemtoolkit.core.errorscout;

import com.aemtoolkit.core.ToolkitServlet;
import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import javax.servlet.Servlet;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.request.RequestParameter;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * GET  &lt;tool&gt;.config.json   - limits and whether AI is usable
 * POST &lt;tool&gt;.analyze.json  - multipart: logfile, useAI
 * Admin only: logs routinely contain user data, paths and internals.
 */
@Component(service = Servlet.class, property = {
        "sling.servlet.resourceTypes=aemtoolkit/components/errorscout",
        "sling.servlet.selectors=config",
        "sling.servlet.selectors=analyze",
        "sling.servlet.extensions=json",
        "sling.servlet.methods=GET",
        "sling.servlet.methods=POST"
})
public class ErrorScoutServlet extends ToolkitServlet {

    private static final long serialVersionUID = 1L;

    @Reference
    private transient ToolkitSettings settings;

    @Reference
    private transient AiAdvisor ai;

    @Override
    protected boolean handleGet(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws IOException {
        if (!"config".equals(selector)) {
            return false;
        }
        if (!requireAdmin(req, res, settings)) {
            return true;
        }
        JsonObject o = new JsonObject();
        o.addProperty("maxFileSizeMB", settings.getLogMaxSizeMb());
        o.addProperty("aiAvailable", ai.isAvailable());
        Http.json(res, 200, o);
        return true;
    }

    @Override
    protected boolean handlePost(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws IOException {
        if (!"analyze".equals(selector)) {
            return false;
        }
        if (!requireAdmin(req, res, settings)) {
            return true;
        }
        RequestParameter file = req.getRequestParameter("logfile");
        if (file == null || file.isFormField() || file.getSize() == 0) {
            Http.error(res, 400, "No file uploaded");
            return true;
        }
        String name = Http.baseName(file.getFileName());
        if (!LogParser.isValidLogFileName(name)) {
            Http.error(res, 400, "Invalid file type. Please upload a .log or .txt file");
            return true;
        }
        if (file.getSize() > settings.getLogMaxSizeMb() * 1024L * 1024L) {
            Http.error(res, 413, "File is larger than the " + settings.getLogMaxSizeMb() + " MB limit");
            return true;
        }

        LogAnalysisResult result;
        try (InputStream in = file.getInputStream()) {
            result = new LogParser(settings.getLogMaxErrors()).parse(in, name);
        }
        result.setFileSize(file.getSize());
        result.setOverallSummary(result.defaultSummary());

        boolean useAi = "true".equals(req.getParameter("useAI")) && ai.isAvailable();
        if (useAi) {
            ai.enrich(result);
        }
        Http.json(res, 200, result);
        return true;
    }
}
