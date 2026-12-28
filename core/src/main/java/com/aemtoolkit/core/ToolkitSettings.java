package com.aemtoolkit.core;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import javax.jcr.RepositoryException;
import org.apache.jackrabbit.api.security.user.Authorizable;
import org.apache.jackrabbit.api.security.user.Group;
import org.apache.jackrabbit.api.security.user.UserManager;
import org.apache.sling.api.resource.ResourceResolver;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Single place for all Toolkit configuration and the "who may do admin things" check. */
@Component(service = ToolkitSettings.class, immediate = true)
@Designate(ocd = ToolkitSettings.Config.class)
public class ToolkitSettings {

    private static final Logger LOG = LoggerFactory.getLogger(ToolkitSettings.class);
    private static final String DEFAULT_ARCHIVE = "/content/dam/archive";

    @ObjectClassDefinition(name = "AEM Toolkit - Settings",
            description = "Settings for Error Scout, the Unused Asset Manager and Asset Reports")
    public @interface Config {

        @AttributeDefinition(name = "Admin groups",
                description = "Members of these groups may use Error Scout and create/delete schedules. The 'admin' user is always allowed.")
        String[] admin_groups() default {"administrators"};

        @AttributeDefinition(name = "Archive path",
                description = "Where unused assets are moved. Must be below /content/dam.")
        String archive_path() default DEFAULT_ARCHIVE;

        @AttributeDefinition(name = "Unused scan: assets per request",
                description = "Each asset needs a reference search, so keep this small (requests time out after ~60s on Cloud Service).")
        int scan_batch_size() default 25;

        @AttributeDefinition(name = "Scheduled archive: minimum asset age (days)",
                description = "Safety rail: scheduled runs never archive assets younger than this.")
        int scheduled_min_age_days() default 7;

        @AttributeDefinition(name = "Scheduled archive: max assets archived per run")
        int scheduled_max_assets() default 500;

        @AttributeDefinition(name = "Scheduled archive: max assets examined per run")
        int scheduled_max_scanned() default 20000;

        @AttributeDefinition(name = "Error Scout: max log size (MB)")
        int log_max_size_mb() default 50;

        @AttributeDefinition(name = "Error Scout: max unique errors parsed")
        int log_max_errors() default 1000;

        @AttributeDefinition(name = "Reports: max rows per export")
        int report_max_rows() default 20000;

        @AttributeDefinition(name = "Reports: rows shown in preview")
        int report_preview_rows() default 100;

        @AttributeDefinition(name = "Reports: scheduled outputs kept per schedule")
        int report_retention() default 10;

        @AttributeDefinition(name = "OpenAI: enabled",
                description = "Log excerpts (redacted on a best-effort basis) are sent to OpenAI only when this is on AND the user ticks the AI box.")
        boolean openai_enabled() default false;

        @AttributeDefinition(name = "OpenAI: API key", type = AttributeType.PASSWORD,
                description = "On Cloud Service use a secret environment variable: $[secret:OPENAI_API_KEY]")
        String openai_api_key() default "";

        @AttributeDefinition(name = "OpenAI: model")
        String openai_model() default "gpt-4o-mini";

        @AttributeDefinition(name = "OpenAI: max completion tokens")
        int openai_max_tokens() default 1500;
    }

    private volatile Config config;
    private volatile Set<String> adminGroups = new HashSet<>();

    @Activate
    @Modified
    protected void activate(Config config) {
        this.config = config;
        Set<String> g = new HashSet<>();
        for (String s : config.admin_groups()) {
            if (s != null && !s.trim().isEmpty()) {
                g.add(s.trim());
            }
        }
        this.adminGroups = g;
    }

    /** True for the admin user and members (direct or inherited) of the configured admin groups. */
    public boolean isAdmin(ResourceResolver resolver) {
        String userId = resolver.getUserID();
        if (userId == null) {
            return false;
        }
        if ("admin".equals(userId)) {
            return true;
        }
        try {
            UserManager um = resolver.adaptTo(UserManager.class);
            Authorizable user = um == null ? null : um.getAuthorizable(userId);
            if (user == null) {
                return false;
            }
            Iterator<Group> groups = user.memberOf();
            while (groups.hasNext()) {
                if (adminGroups.contains(groups.next().getID())) {
                    return true;
                }
            }
        } catch (RepositoryException e) {
            LOG.warn("Could not determine group membership for {}", userId, e);
        }
        return false;
    }

    /** Normalised: always below /content/dam, no trailing slash; falls back to the default. */
    public String getArchivePath() {
        String p = config.archive_path() == null ? "" : config.archive_path().trim();
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (!p.startsWith("/content/dam/") || p.contains("..")) {
            return DEFAULT_ARCHIVE;
        }
        return p;
    }

    public int getScanBatchSize() { return clamp(config.scan_batch_size(), 1, 200); }
    public int getScheduledMinAgeDays() { return Math.max(0, config.scheduled_min_age_days()); }
    public int getScheduledMaxAssets() { return Math.max(1, config.scheduled_max_assets()); }
    public int getScheduledMaxScanned() { return Math.max(1, config.scheduled_max_scanned()); }
    public int getLogMaxSizeMb() { return Math.max(1, config.log_max_size_mb()); }
    public int getLogMaxErrors() { return clamp(config.log_max_errors(), 1, 10000); }
    public int getReportMaxRows() { return Math.max(1, config.report_max_rows()); }
    public int getReportPreviewRows() { return clamp(config.report_preview_rows(), 1, 1000); }
    public int getReportRetention() { return clamp(config.report_retention(), 1, 100); }
    public boolean isOpenAiEnabled() { return config.openai_enabled(); }
    public String getOpenAiModel() { return config.openai_model(); }
    public int getOpenAiMaxTokens() { return clamp(config.openai_max_tokens(), 50, 4000); }

    /** The key, or null when unset / still an unresolved "$[secret:...]" placeholder (e.g. local SDK). */
    public String getOpenAiApiKey() {
        String k = config.openai_api_key();
        if (k == null || k.trim().isEmpty() || k.startsWith("$[")) {
            return null;
        }
        return k.trim();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
