package com.aemtoolkit.core.errorscout;

import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.util.Http;
import com.google.gson.JsonElement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
import org.apache.sling.api.resource.ValueMap;
import org.apache.sling.event.jobs.Job;
import org.apache.sling.event.jobs.JobManager;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Persistent, asynchronous, all-or-fail AI analyses for the Error Scout AI page. */
@Component(service = ErrorScoutAiService.class)
public class ErrorScoutAiService {

    static final String ROOT = "/var/toolkit/errorscoutai/jobs";
    static final String TOPIC = "aemtoolkit/jobs/errorscout-ai";
    private static final String SERVICE = "toolkit-service";
    private static final Pattern ID = Pattern.compile("^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$");
    private static final int MAX_ACTIVE_JOBS = 5;
    private static final long STALE_AFTER_MS = 6L * 60 * 60 * 1000;
    private static final long RETAIN_AFTER_MS = 24L * 60 * 60 * 1000;
    private static final Logger LOG = LoggerFactory.getLogger(ErrorScoutAiService.class);

    @Reference
    private ResourceResolverFactory resolverFactory;

    @Reference
    private JobManager jobManager;

    @Reference
    private ToolkitSettings settings;

    @Reference
    private AiAdvisor aiAdvisor;

    private ResourceResolver serviceResolver() throws LoginException {
        return resolverFactory.getServiceResourceResolver(
                Collections.<String, Object>singletonMap(ResourceResolverFactory.SUBSERVICE, SERVICE));
    }

    public boolean isAvailable() {
        return aiAdvisor.isAvailable();
    }

    public String submit(InputStream input, String fileName, long fileSize, String userId)
            throws IOException, LoginException, PersistenceException {
        if (!aiAdvisor.isAvailable()) {
            throw new IllegalStateException("AI recommendations are not configured.");
        }
        LogAnalysisResult result = new LogParser(settings.getLogMaxErrors()).parse(input, fileName);
        result.setFileSize(fileSize);
        result.setOverallSummary(result.defaultSummary());
        result.setAiUsed(false);
        for (ErrorLogEntry error : result.getErrors()) {
            error.setRecommendations(Collections.emptyList());
        }

        try (ResourceResolver resolver = serviceResolver()) {
            Resource root = resolver.getResource(ROOT);
            if (root == null) {
                throw new IllegalStateException("Error Scout AI job store is unavailable.");
            }
            int active = 0;
            for (Resource existing : root.getChildren()) {
                String status = existing.getValueMap().get("status", "");
                if ("QUEUED".equals(status) || "PROCESSING".equals(status)) {
                    active++;
                }
            }
            if (active >= MAX_ACTIVE_JOBS) {
                throw new QueueFullException();
            }

            String id = UUID.randomUUID().toString();
            Map<String, Object> properties = new HashMap<>();
            properties.put("jcr:primaryType", "nt:unstructured");
            properties.put("status", "QUEUED");
            properties.put("createdBy", userId);
            properties.put("createdAt", Calendar.getInstance());
            properties.put("updatedAt", Calendar.getInstance());
            properties.put("totalErrors", result.getTotalErrors());
            properties.put("completedErrors", 0);
            Resource jobNode = resolver.create(root, id, properties);
            writeFile(resolver, jobNode, "input.json", Http.GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
            resolver.commit();

            Map<String, Object> jobProperties = new HashMap<>();
            jobProperties.put("jobId", id);
            Job job = jobManager.addJob(TOPIC, jobProperties);
            if (job == null) {
                resolver.delete(jobNode);
                resolver.commit();
                throw new IllegalStateException("AEM did not accept the Error Scout AI job.");
            }
            return id;
        }
    }

    /** Returns status and includes results only after every AI batch and the AI summary succeed. */
    public Map<String, Object> status(String id, String userId) throws LoginException, IOException {
        requireId(id);
        try (ResourceResolver resolver = serviceResolver()) {
            Resource job = resolver.getResource(ROOT + "/" + id);
            if (job == null || !userId.equals(job.getValueMap().get("createdBy", ""))) {
                throw new IllegalArgumentException("Analysis not found");
            }
            ValueMap values = job.getValueMap();
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("jobId", id);
            response.put("status", values.get("status", ""));
            response.put("totalErrors", values.get("totalErrors", 0));
            response.put("completedErrors", values.get("completedErrors", 0));
            response.put("error", values.get("error", ""));
            if ("COMPLETED".equals(values.get("status", ""))) {
                String json = readFile(resolver, job.getChild("result.json"));
                JsonElement result = Http.GSON.fromJson(json, JsonElement.class);
                response.put("result", result);
            }
            return response;
        }
    }

    /** Invoked by the Sling JobConsumer; failures are persisted and are not retried. */
    public void process(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            return;
        }
        LogAnalysisResult result;
        try (ResourceResolver resolver = serviceResolver()) {
            Resource job = resolver.getResource(ROOT + "/" + id);
            if (job == null || !"QUEUED".equals(job.getValueMap().get("status", ""))) {
                return;
            }
            ModifiableValueMap values = job.adaptTo(ModifiableValueMap.class);
            values.put("status", "PROCESSING");
            values.put("updatedAt", Calendar.getInstance());
            result = Http.GSON.fromJson(readFile(resolver, job.getChild("input.json")), LogAnalysisResult.class);
            resolver.commit();
        } catch (Exception e) {
            LOG.error("Could not start Error Scout AI job {}", id, e);
            markFailed(id);
            return;
        }

        try {
            aiAdvisor.enrichAll(result, (completed, total) -> updateProgress(id, completed, total));
            try (ResourceResolver resolver = serviceResolver()) {
                Resource job = resolver.getResource(ROOT + "/" + id);
                if (job == null) {
                    return;
                }
                ModifiableValueMap values = job.adaptTo(ModifiableValueMap.class);
                writeFile(resolver, job, "result.json", Http.GSON.toJson(result).getBytes(StandardCharsets.UTF_8));
                deleteChild(resolver, job, "input.json");
                values.put("status", "COMPLETED");
                values.put("completedErrors", result.getTotalErrors());
                values.put("updatedAt", Calendar.getInstance());
                resolver.commit();
            }
        } catch (Exception e) {
            String message = e instanceof AiAdvisor.AiGenerationException
                    ? e.getMessage()
                    : "AI could not generate recommendations for every error. No results were returned.";
            LOG.warn("Error Scout AI job {} failed: {}", id, message);
            markFailed(id, message);
        }
    }

    /** Periodic repository cleanup. Nonterminal jobs older than six hours become failed; all jobs expire after 24h. */
    public void cleanupExpired() {
        long now = System.currentTimeMillis();
        try (ResourceResolver resolver = serviceResolver()) {
            Resource root = resolver.getResource(ROOT);
            if (root == null) {
                return;
            }
            for (Resource job : root.getChildren()) {
                ValueMap values = job.getValueMap();
                Calendar updated = values.get("updatedAt", Calendar.class);
                long age = updated == null ? Long.MAX_VALUE : now - updated.getTimeInMillis();
                String status = values.get("status", "");
                if (("QUEUED".equals(status) || "PROCESSING".equals(status)) && age > STALE_AFTER_MS) {
                    ModifiableValueMap mutable = job.adaptTo(ModifiableValueMap.class);
                    mutable.put("status", "FAILED");
                    mutable.put("error", "Analysis expired before completion. Submit the log again.");
                    mutable.put("updatedAt", Calendar.getInstance());
                    deleteChild(resolver, job, "input.json");
                    resolver.commit();
                }
                Calendar created = values.get("createdAt", Calendar.class);
                long lifetime = created == null ? Long.MAX_VALUE : now - created.getTimeInMillis();
                if (lifetime > RETAIN_AFTER_MS) {
                    resolver.delete(job);
                    resolver.commit();
                }
            }
        } catch (Exception e) {
            LOG.warn("Error Scout AI job cleanup failed: {}", e.toString());
        }
    }

    private void updateProgress(String id, int completed, int total) {
        try (ResourceResolver resolver = serviceResolver()) {
            Resource job = resolver.getResource(ROOT + "/" + id);
            ModifiableValueMap values = job == null ? null : job.adaptTo(ModifiableValueMap.class);
            if (values != null) {
                values.put("completedErrors", completed);
                values.put("totalErrors", total);
                values.put("updatedAt", Calendar.getInstance());
                resolver.commit();
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not save AI analysis progress.", e);
        }
    }

    private void markFailed(String id) {
        markFailed(id, "AI could not generate recommendations for every error. No results were returned.");
    }

    private void markFailed(String id, String message) {
        try (ResourceResolver resolver = serviceResolver()) {
            Resource job = resolver.getResource(ROOT + "/" + id);
            ModifiableValueMap values = job == null ? null : job.adaptTo(ModifiableValueMap.class);
            if (values != null) {
                values.put("status", "FAILED");
                values.put("error", message);
                values.put("updatedAt", Calendar.getInstance());
                deleteChild(resolver, job, "input.json");
                deleteChild(resolver, job, "result.json");
                resolver.commit();
            }
        } catch (Exception e) {
            LOG.error("Could not record Error Scout AI failure for job {}", id, e);
        }
    }

    private static void writeFile(ResourceResolver resolver, Resource parent, String name, byte[] bytes)
            throws PersistenceException {
        deleteChild(resolver, parent, name);
        Map<String, Object> fileProperties = new HashMap<>();
        fileProperties.put("jcr:primaryType", "nt:file");
        Resource file = resolver.create(parent, name, fileProperties);
        Map<String, Object> contentProperties = new HashMap<>();
        contentProperties.put("jcr:primaryType", "nt:resource");
        contentProperties.put("jcr:data", new java.io.ByteArrayInputStream(bytes));
        contentProperties.put("jcr:mimeType", "application/json");
        contentProperties.put("jcr:lastModified", Calendar.getInstance());
        resolver.create(file, "jcr:content", contentProperties);
    }

    private static String readFile(ResourceResolver resolver, Resource file) throws IOException {
        Resource content = file == null ? null : file.getChild("jcr:content");
        InputStream input = content == null ? null : content.getValueMap().get("jcr:data", InputStream.class);
        if (input == null) {
            throw new IOException("Analysis data is unavailable.");
        }
        try (InputStream in = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int size;
            while ((size = in.read(buffer)) != -1) {
                output.write(buffer, 0, size);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void deleteChild(ResourceResolver resolver, Resource parent, String name)
            throws PersistenceException {
        List<Resource> children = new java.util.ArrayList<>();
        for (Resource child : parent.getChildren()) {
            if (name.equals(child.getName())) {
                children.add(child);
            }
        }
        for (Resource child : children) {
            resolver.delete(child);
        }
    }

    private static void requireId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Invalid analysis ID");
        }
    }

    public static class QueueFullException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
