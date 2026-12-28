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

/** Admin-only asynchronous AI analysis servlet. No rule-based recommendation fallback is returned. */
@Component(service = Servlet.class, property = {
        "sling.servlet.resourceTypes=aemtoolkit/components/errorscoutai",
        "sling.servlet.selectors=config",
        "sling.servlet.selectors=analyze",
        "sling.servlet.selectors=status",
        "sling.servlet.extensions=json",
        "sling.servlet.methods=GET",
        "sling.servlet.methods=POST"
})
public class ErrorScoutAiServlet extends ToolkitServlet {

    private static final long serialVersionUID = 1L;

    @Reference
    private transient ToolkitSettings settings;

    @Reference
    private transient ErrorScoutAiService service;

    @Override
    protected boolean handleGet(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        if (!requireAdmin(req, res, settings)) {
            return true;
        }
        if ("config".equals(selector)) {
            JsonObject response = new JsonObject();
            response.addProperty("maxFileSizeMB", settings.getLogMaxSizeMb());
            response.addProperty("aiAvailable", service.isAvailable());
            Http.json(res, 200, response);
            return true;
        }
        if ("status".equals(selector)) {
            Http.json(res, 200, service.status(req.getParameter("jobId"), req.getResourceResolver().getUserID()));
            return true;
        }
        return false;
    }

    @Override
    protected boolean handlePost(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception {
        if (!"analyze".equals(selector)) {
            return false;
        }
        if (!requireAdmin(req, res, settings)) {
            return true;
        }
        if (!"true".equals(req.getParameter("consent"))) {
            Http.error(res, 400, "Confirm that redacted log excerpts may be sent to the configured AI provider.");
            return true;
        }
        if (!service.isAvailable()) {
            Http.error(res, 503, "Error Scout AI is not configured. Contact an AEM administrator.");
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

        try (InputStream input = file.getInputStream()) {
            String id = service.submit(input, name, file.getSize(), req.getResourceResolver().getUserID());
            JsonObject response = new JsonObject();
            response.addProperty("jobId", id);
            response.addProperty("status", "QUEUED");
            res.setStatus(202);
            Http.json(res, 202, response);
        } catch (ErrorScoutAiService.QueueFullException e) {
            Http.error(res, 503, "The Error Scout AI queue is full. Try again after an active analysis finishes.");
        } catch (IllegalStateException e) {
            Http.error(res, 503, e.getMessage());
        }
        return true;
    }
}
