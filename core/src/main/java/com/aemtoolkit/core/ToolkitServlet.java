package com.aemtoolkit.core;

import com.aemtoolkit.core.util.Http;
import java.io.IOException;
import org.apache.sling.api.SlingHttpServletRequest;
import org.apache.sling.api.SlingHttpServletResponse;
import org.apache.sling.api.servlets.SlingAllMethodsServlet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for the three tool servlets. Each is bound to its tool's component resource type and
 * dispatches on the first selector (e.g. {@code .scan.json}). Errors become JSON, never stack traces.
 */
public abstract class ToolkitServlet extends SlingAllMethodsServlet {

    private static final long serialVersionUID = 1L;
    private final transient Logger log = LoggerFactory.getLogger(getClass());

    /** @return false if the selector is not handled (-&gt; 404) */
    protected abstract boolean handleGet(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception;

    /** @return false if the selector is not handled (-&gt; 404) */
    protected abstract boolean handlePost(SlingHttpServletRequest req, SlingHttpServletResponse res, String selector)
            throws Exception;

    @Override
    protected final void doGet(SlingHttpServletRequest req, SlingHttpServletResponse res) throws IOException {
        dispatch(req, res, false);
    }

    @Override
    protected final void doPost(SlingHttpServletRequest req, SlingHttpServletResponse res) throws IOException {
        dispatch(req, res, true);
    }

    private void dispatch(SlingHttpServletRequest req, SlingHttpServletResponse res, boolean post) throws IOException {
        String[] selectors = req.getRequestPathInfo().getSelectors();
        String selector = selectors.length > 0 ? selectors[0] : "";
        try {
            boolean handled = post ? handlePost(req, res, selector) : handleGet(req, res, selector);
            if (!handled) {
                Http.error(res, 404, "Unknown operation");
            }
        } catch (IllegalArgumentException e) {
            Http.error(res, 400, e.getMessage());
        } catch (Exception e) {
            log.error("Toolkit request failed: {} {}", req.getMethod(), req.getRequestURI(), e);
            if (!res.isCommitted()) {
                Http.error(res, 500, "Unexpected error - see the AEM error log");
            }
        }
    }

    /** Sends 403 and returns false unless the user is a Toolkit admin. */
    protected static boolean requireAdmin(SlingHttpServletRequest req, SlingHttpServletResponse res,
            ToolkitSettings settings) throws IOException {
        if (settings.isAdmin(req.getResourceResolver())) {
            return true;
        }
        Http.error(res, 403, "Administrator privileges are required for this operation");
        return false;
    }
}
