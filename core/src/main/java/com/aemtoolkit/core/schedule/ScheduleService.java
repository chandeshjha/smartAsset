package com.aemtoolkit.core.schedule;

import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.assets.UnusedAssetService;
import com.aemtoolkit.core.reports.OotbReportService;
import com.aemtoolkit.core.reports.ReportDefinition;
import com.aemtoolkit.core.reports.ReportService;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.apache.sling.api.resource.LoginException;
import org.apache.sling.api.resource.ModifiableValueMap;
import org.apache.sling.api.resource.PersistenceException;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ResourceResolverFactory;
import org.apache.sling.api.resource.ResourceUtil;
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.event.jobs.JobManager;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stores recurring schedules as nodes under /var/toolkit/schedules and executes them as Sling Jobs.
 * <pre>
 *   ScheduleTicker (every minute, one instance in the cluster)
 *     -&gt; triggerDue()   marks the occurrence as triggered, then enqueues a Sling Job
 *   ScheduleJobConsumer -&gt; execute()  runs the archive / report as the toolkit service user
 *                                    and stores a CSV under /var/toolkit/reports/&lt;scheduleId&gt;/
 * </pre>
 */
@Component(service = ScheduleService.class, immediate = true)
public class ScheduleService {

    public static final String TYPE_ARCHIVE = "unused-archive";
    public static final String TYPE_REPORT = "asset-report";
    public static final String TYPE_OOTB_REPORT = "aem-asset-report";
    public static final String TOPIC = "aemtoolkit/jobs/schedule";

    static final String SCHEDULES = "/var/toolkit/schedules";
    static final String OUTPUTS = "/var/toolkit/reports";
    private static final String SERVICE = "toolkit-service";
    private static final int MAX_SCHEDULES = 25;
    private static final Pattern ID = Pattern.compile("^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$");
    private static final Pattern FILE = Pattern.compile("^[A-Za-z0-9_.-]+\\.csv$");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Logger LOG = LoggerFactory.getLogger(ScheduleService.class);

    @Reference
    private ResourceResolverFactory factory;

    @Reference
    private JobManager jobManager;

    @Reference
    private UnusedAssetService unused;

    @Reference
    private ReportService reports;

    @Reference
    private OotbReportService ootbReports;

    @Reference
    private ToolkitSettings settings;

    private ResourceResolver serviceResolver() throws LoginException {
        return factory.getServiceResourceResolver(
                Collections.<String, Object>singletonMap(ResourceResolverFactory.SUBSERVICE, SERVICE));
    }

    // ---- CRUD ----

    public String create(String type, String title, ScheduleSpec spec, String paramsJson, String userId)
            throws LoginException, PersistenceException {
        try (ResourceResolver rr = serviceResolver()) {
            Resource root = rr.getResource(SCHEDULES);
            if (root == null) {
                throw new IllegalStateException("Schedule store " + SCHEDULES + " is missing (was the repoinit config applied?)");
            }
            int count = 0;
            for (Resource ignored : root.getChildren()) {
                count++;
            }
            if (count >= MAX_SCHEDULES) {
                throw new IllegalArgumentException("Too many schedules (max " + MAX_SCHEDULES + "). Delete one first.");
            }
            String id = UUID.randomUUID().toString();
            Map<String, Object> props = new HashMap<>();
            props.put("jcr:primaryType", "nt:unstructured");
            props.put("type", type);
            props.put("title", title);
            props.put("frequency", spec.getFrequency());
            props.put("time", spec.getTime());
            props.put("dayOfWeek", spec.getDayOfWeek());
            props.put("dayOfMonth", spec.getDayOfMonth());
            props.put("label", spec.label());
            props.put("params", paramsJson);
            props.put("createdBy", userId);
            props.put("created", Calendar.getInstance());
            rr.create(root, id, props);
            rr.commit();
            return id;
        }
    }

    public List<Map<String, Object>> list(String type) throws LoginException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (ResourceResolver rr = serviceResolver()) {
            Resource root = rr.getResource(SCHEDULES);
            if (root == null) {
                return out;
            }
            for (Resource s : root.getChildren()) {
                ValueMap vm = s.getValueMap();
                String scheduleType = vm.get("type", String.class);
                if (!type.equals(scheduleType)
                        && !(TYPE_REPORT.equals(type) && TYPE_OOTB_REPORT.equals(scheduleType))) {
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.getName());
                m.put("title", vm.get("title", ""));
                m.put("label", vm.get("label", ""));
                m.put("createdBy", vm.get("createdBy", ""));
                m.put("created", iso(vm.get("created", Calendar.class)));
                m.put("lastRun", iso(vm.get("lastRun", Calendar.class)));
                m.put("lastStatus", vm.get("lastStatus", ""));
                m.put("lastMessage", vm.get("lastMessage", ""));
                m.put("lastReportPath", vm.get("lastReportPath", ""));
                m.put("params", parse(vm.get("params", "{}")));
                out.add(m);
            }
        }
        out.sort((a, b) -> String.valueOf(b.get("created")).compareTo(String.valueOf(a.get("created"))));
        return out;
    }

    public void delete(String id) throws LoginException, PersistenceException {
        requireId(id);
        try (ResourceResolver rr = serviceResolver()) {
            Resource s = rr.getResource(SCHEDULES + "/" + id);
            if (s == null) {
                throw new IllegalArgumentException("Schedule not found");
            }
            rr.delete(s);
            Resource outputs = rr.getResource(OUTPUTS + "/" + id);
            if (outputs != null) {
                rr.delete(outputs);
            }
            rr.commit();
        }
    }

    public void runNow(String id) throws LoginException {
        requireId(id);
        try (ResourceResolver rr = serviceResolver()) {
            if (rr.getResource(SCHEDULES + "/" + id) == null) {
                throw new IllegalArgumentException("Schedule not found");
            }
        }
        enqueue(id);
    }

    // ---- triggering ----

    /** Called every minute by the ticker. Marks due occurrences as triggered, then enqueues one job each. */
    public void triggerDue(LocalDateTime nowUtc) {
        try (ResourceResolver rr = serviceResolver()) {
            Resource root = rr.getResource(SCHEDULES);
            if (root == null) {
                return;
            }
            for (Resource s : root.getChildren()) {
                try {
                    ValueMap vm = s.getValueMap();
                    ScheduleSpec spec = ScheduleSpec.of(vm.get("frequency", ""), vm.get("time", ""),
                            vm.get("dayOfWeek", ""), vm.get("dayOfMonth", 1));
                    String lastStr = vm.get("lastTriggered", String.class);
                    LocalDateTime last = lastStr == null ? null : LocalDateTime.parse(lastStr);
                    LocalDateTime due = spec.dueOccurrence(nowUtc, last);
                    if (due == null) {
                        continue;
                    }
                    ModifiableValueMap m = s.adaptTo(ModifiableValueMap.class);
                    if (m == null) {
                        continue;
                    }
                    m.put("lastTriggered", due.toString());
                    rr.commit();                       // persist first: at most one trigger per occurrence
                    enqueue(s.getName());
                } catch (Exception e) {
                    LOG.warn("Could not evaluate schedule {}: {}", s.getName(), e.toString());
                    rr.revert();
                }
            }
        } catch (LoginException e) {
            LOG.debug("Toolkit service user not available (expected on tiers without the repoinit config): {}", e.toString());
        }
    }

    private void enqueue(String id) {
        if (jobManager.addJob(TOPIC, Collections.<String, Object>singletonMap("scheduleId", id)) == null) {
            LOG.warn("Could not enqueue job for schedule {}", id);
        }
    }

    // ---- execution (Sling Job) ----

    /** @return true when the run succeeded (or the schedule no longer exists) */
    public boolean execute(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            return true;
        }
        try (ResourceResolver rr = serviceResolver()) {
            Resource s = rr.getResource(SCHEDULES + "/" + id);
            if (s == null) {
                return true;                           // deleted since it was queued
            }
            ValueMap vm = s.getValueMap();
            String type = vm.get("type", "");
            String params = vm.get("params", "{}");
            try {
                String message;
                String csv;
                String prefix;
                if (TYPE_ARCHIVE.equals(type)) {
                    JsonObject p = Http.GSON.fromJson(params, JsonObject.class);
                    UnusedAssetService.RunResult r = unused.runScheduled(rr,
                            Http.str(p, "path", "/content/dam"), Http.integer(p, "olderThanDays", 0));
                    message = r.message();
                    csv = r.csv;
                    prefix = "archive";
                } else if (TYPE_OOTB_REPORT.equals(type)) {
                    JsonObject p = Http.GSON.fromJson(params, JsonObject.class);
                    String reportPath = ootbReports.submit(rr, Http.str(p, "reportId", ""),
                            vm.get("createdBy", ""));
                    recordRun(rr, id, "SUBMITTED", "Submitted native AEM report " + reportPath, reportPath);
                    return true;
                } else if (TYPE_REPORT.equals(type)) {
                    ReportDefinition def = Http.GSON.fromJson(params, ReportDefinition.class);
                    StringBuilder sb = new StringBuilder();
                    int rows = reports.writeCsv(rr, def, sb);
                    message = rows + " rows";
                    csv = sb.toString();
                    prefix = "report";
                } else {
                    throw new IllegalStateException("Unknown schedule type: " + type);
                }
                storeOutput(rr, id, prefix, csv);
                recordRun(rr, id, "OK", message);
                return true;
            } catch (Exception e) {
                LOG.error("Scheduled run {} failed", id, e);
                rr.revert();
                recordRun(rr, id, "FAILED", "Run failed - see the AEM error log");
                return false;
            }
        } catch (LoginException e) {
            LOG.error("Toolkit service user mapping is missing", e);
            return false;
        }
    }

    private void recordRun(ResourceResolver rr, String id, String status, String message) {
        recordRun(rr, id, status, message, null);
    }

    private void recordRun(ResourceResolver rr, String id, String status, String message, String reportPath) {
        try {
            Resource s = rr.getResource(SCHEDULES + "/" + id);
            ModifiableValueMap m = s == null ? null : s.adaptTo(ModifiableValueMap.class);
            if (m != null) {
                m.put("lastRun", Calendar.getInstance());
                m.put("lastStatus", status);
                m.put("lastMessage", message.length() > 500 ? message.substring(0, 500) : message);
                if (reportPath != null) {
                    m.put("lastReportPath", reportPath);
                }
                rr.commit();
            }
        } catch (PersistenceException e) {
            LOG.warn("Could not record run result for {}", id, e);
        }
    }

    private void storeOutput(ResourceResolver rr, String id, String prefix, String csv) throws PersistenceException {
        String name = prefix + "-" + STAMP.format(LocalDateTime.now(ZoneOffset.UTC)) + ".csv";
        Map<String, Object> folder = new HashMap<>();
        folder.put("jcr:primaryType", "sling:Folder");
        Resource dir = ResourceUtil.getOrCreateResource(rr, OUTPUTS + "/" + id, folder, "sling:Folder", false);

        Map<String, Object> fileProps = new HashMap<>();
        fileProps.put("jcr:primaryType", "nt:file");
        Resource file = rr.create(dir, name, fileProps);
        Map<String, Object> content = new HashMap<>();
        content.put("jcr:primaryType", "nt:resource");
        content.put("jcr:data", new java.io.ByteArrayInputStream(("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8)));
        content.put("jcr:mimeType", "text/csv");
        content.put("jcr:lastModified", Calendar.getInstance());
        rr.create(file, "jcr:content", content);
        rr.commit();

        List<Resource> files = new ArrayList<>();
        for (Resource c : dir.getChildren()) {
            files.add(c);
        }
        files.sort((a, b) -> b.getName().compareTo(a.getName()));       // names start with a timestamp
        for (int i = settings.getReportRetention(); i < files.size(); i++) {
            rr.delete(files.get(i));
        }
        rr.commit();
    }

    // ---- outputs ----

    public List<Map<String, Object>> outputs(String id) throws LoginException {
        requireId(id);
        List<Map<String, Object>> out = new ArrayList<>();
        try (ResourceResolver rr = serviceResolver()) {
            Resource schedule = rr.getResource(SCHEDULES + "/" + id);
            if (schedule == null) {
                throw new IllegalArgumentException("Schedule not found");
            }
            if (TYPE_OOTB_REPORT.equals(schedule.getValueMap().get("type", String.class))) {
                String reportPath = schedule.getValueMap().get("lastReportPath", "");
                if (!reportPath.isEmpty()) {
                    Map<String, Object> output = new LinkedHashMap<>();
                    output.put("name", reportPath);
                    output.put("modified", iso(schedule.getValueMap().get("lastRun", Calendar.class)));
                    output.put("url", "/mnt/overlay/dam/gui/content/reports/reportlist.html");
                    out.add(output);
                }
                return out;
            }
            Resource dir = rr.getResource(OUTPUTS + "/" + id);
            if (dir == null) {
                return out;
            }
            for (Resource f : dir.getChildren()) {
                Resource c = f.getChild("jcr:content");
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", f.getName());
                m.put("modified", c == null ? "" : iso(c.getValueMap().get("jcr:lastModified", Calendar.class)));
                out.add(m);
            }
        }
        out.sort((a, b) -> String.valueOf(b.get("name")).compareTo(String.valueOf(a.get("name"))));
        return out;
    }

    /** @return the CSV bytes, or null if no such output */
    public byte[] readOutput(String id, String file) throws LoginException, IOException {
        requireId(id);
        if (file == null || !FILE.matcher(file).matches()) {
            throw new IllegalArgumentException("Invalid file name");
        }
        try (ResourceResolver rr = serviceResolver()) {
            Resource c = rr.getResource(OUTPUTS + "/" + id + "/" + file + "/jcr:content");
            if (c == null) {
                return null;
            }
            try (InputStream in = c.getValueMap().get("jcr:data", InputStream.class)) {
                if (in == null) {
                    return null;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                return bos.toByteArray();
            }
        }
    }

    // ---- helpers ----

    private static void requireId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid schedule id");
        }
    }

    private static String iso(Calendar c) {
        return c == null ? "" : c.toInstant().toString();
    }

    private static JsonElement parse(String json) {
        try {
            return Http.GSON.fromJson(json, JsonElement.class);
        } catch (RuntimeException e) {
            return new JsonObject();
        }
    }
}
