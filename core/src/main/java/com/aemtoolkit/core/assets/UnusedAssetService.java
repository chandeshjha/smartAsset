package com.aemtoolkit.core.assets;

import com.adobe.granite.asset.api.AssetManager;
import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.util.CsvWriter;
import com.day.cq.replication.ReplicationActionType;
import com.day.cq.replication.Replicator;
import com.day.cq.search.PredicateGroup;
import com.day.cq.search.QueryBuilder;
import com.day.cq.search.result.SearchResult;
import com.day.cq.wcm.commons.ReferenceSearch;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.jcr.Session;
import org.apache.sling.api.resource.ModifiableValueMap;
import org.apache.sling.api.resource.PersistenceException;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ResourceUtil;
import org.apache.sling.api.resource.ValueMap;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.osgi.service.component.annotations.ReferencePolicyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds DAM assets that nothing in /content references, and archives / restores them.
 * <p>
 * "Referenced" means: a path-based reference search (the same one AEM uses to warn before deleting an asset)
 * finds the asset's path in content outside the asset itself and outside the archive. It does NOT see references
 * from outside /content (e.g. /conf), from other systems by URL, or from Dynamic Media / Assets Share links.
 * That is why archiving is a reversible move (see {@link #restore}) and why scheduled runs have an age floor.
 */
@Component(service = UnusedAssetService.class)
public class UnusedAssetService {

    private static final Logger LOG = LoggerFactory.getLogger(UnusedAssetService.class);
    private static final String DAM_ROOT = "/content/dam";
    private static final String ORIGINAL_PATH = "originalPath";
    private static final String ARCHIVED_BY = "archivedBy";
    private static final String ARCHIVED_ON = "archivedOn";
    private static final DateTimeFormatter QB_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

    @Reference
    private ToolkitSettings settings;

    @Reference
    private QueryBuilder queryBuilder;

    @Reference(cardinality = ReferenceCardinality.OPTIONAL, policy = ReferencePolicy.DYNAMIC,
            policyOption = ReferencePolicyOption.GREEDY)
    private volatile Replicator replicator;

    // ---- result types (serialised to JSON as-is) ----

    public static class AssetInfo {
        public String path;
        public String title;
        public long size;
        public String created;
        public String lastModified;
        public boolean published;
    }

    public static class ScanResult {
        public List<AssetInfo> items = new ArrayList<>();
        public int scanned;
        public int nextOffset;
        public boolean done;
        public long total;
    }

    public static class Moved {
        public String from;
        public String to;

        Moved(String from, String to) {
            this.from = from;
            this.to = to;
        }
    }

    public static class Failed {
        public String path;
        public String error;

        Failed(String path, String error) {
            this.path = path;
            this.error = error;
        }
    }

    public static class ArchiveReport {
        public List<Moved> moved = new ArrayList<>();
        public List<Failed> failed = new ArrayList<>();
    }

    public static class ArchivedInfo {
        public String path;
        public String originalPath;
        public String archivedBy;
        public String archivedOn;
    }

    public static class RunResult {
        public int examined;
        public int archived;
        public int failed;
        public String csv;

        public String message() {
            return "Examined " + examined + ", archived " + archived + ", failed " + failed;
        }
    }

    // ---- scanning ----

    /**
     * Examines one page of assets under {@code root}. Call repeatedly with {@code nextOffset} until {@code done}.
     * (Each asset costs one reference search, so a whole-DAM scan cannot fit in one request.)
     */
    public ScanResult scan(ResourceResolver rr, String root, int offset, int batch, int olderThanDays) {
        String base = cleanFolderPath(root);
        Map<String, String> p = new LinkedHashMap<>();
        p.put("path", base);
        p.put("type", "dam:Asset");
        p.put("1_property", "jcr:content/contentFragment");
        p.put("1_property.operation", "exists");
        p.put("1_property.value", "false");
        if (olderThanDays > 0) {
            p.put("daterange.property", "jcr:created");
            p.put("daterange.upperBound", QB_DATE.format(OffsetDateTime.now(ZoneOffset.UTC).minusDays(olderThanDays)));
            p.put("daterange.upperOperation", "<=");
        }
        p.put("orderby", "path");
        p.put("p.offset", String.valueOf(Math.max(0, offset)));
        p.put("p.limit", String.valueOf(batch));
        p.put("p.guessTotal", "true");

        SearchResult sr = queryBuilder.createQuery(PredicateGroup.create(p), rr.adaptTo(Session.class)).getResult();
        String archive = settings.getArchivePath();
        ScanResult out = new ScanResult();
        Iterator<Resource> it = sr.getResources();
        while (it.hasNext()) {
            Resource r = it.next();
            out.scanned++;
            if (isUnder(r.getPath(), archive)) {
                continue;
            }
            if (!isReferenced(rr, r.getPath(), archive)) {
                out.items.add(info(r));
            }
        }
        out.nextOffset = Math.max(0, offset) + out.scanned;
        out.done = out.scanned < batch;
        out.total = sr.getTotalMatches();
        return out;
    }

    private boolean isReferenced(ResourceResolver rr, String assetPath, String archive) {
        Map<String, ?> refs = new ReferenceSearch().search(rr, assetPath);
        for (String referrer : refs.keySet()) {
            if (isUnder(referrer, assetPath) || isUnder(referrer, archive)) {
                continue;               // the asset's own metadata / renditions, or another archived copy
            }
            return true;
        }
        return false;
    }

    private static AssetInfo info(Resource r) {
        ValueMap vm = r.getValueMap();
        Resource content = r.getChild("jcr:content");
        ValueMap cvm = content == null ? ValueMap.EMPTY : content.getValueMap();
        Resource metaRes = r.getChild("jcr:content/metadata");
        ValueMap meta = metaRes == null ? ValueMap.EMPTY : metaRes.getValueMap();
        AssetInfo a = new AssetInfo();
        a.path = r.getPath();
        String title = meta.get("dc:title", String.class);
        a.title = title == null || title.isEmpty() ? r.getName() : title;
        Long size = meta.get("dam:size", Long.class);
        a.size = size == null ? 0L : size;
        a.created = iso(vm.get("jcr:created", Calendar.class));
        a.lastModified = iso(cvm.get("jcr:lastModified", Calendar.class));
        a.published = "Activate".equals(cvm.get("cq:lastReplicationAction", String.class));
        return a;
    }

    // ---- archive / restore ----

    public ArchiveReport archive(ResourceResolver rr, Collection<String> paths) {
        AssetManager am = rr.adaptTo(AssetManager.class);
        if (am == null) {
            throw new IllegalStateException("Asset manager is not available");
        }
        String archive = settings.getArchivePath();
        ArchiveReport report = new ArchiveReport();
        for (String path : paths) {
            try {
                String p = cleanAssetPath(path);
                if (isUnder(p, archive)) {
                    throw new IllegalArgumentException("Already in the archive");
                }
                if (!am.assetExists(p)) {
                    throw new IllegalArgumentException("Asset not found, or you may not access it");
                }
                String dest = uniqueDestination(am, archive + p.substring(DAM_ROOT.length()));
                ensureFolder(rr, parentOf(dest));
                stampBeforeMove(rr, p);
                unpublishIfNeeded(rr, p);
                am.moveAsset(p, dest);
                rr.commit();
                report.moved.add(new Moved(p, dest));
            } catch (Exception e) {
                rr.revert();
                LOG.warn("Archive failed for {}: {}", path, e.toString());
                report.failed.add(new Failed(path, userMessage(e)));
            }
        }
        return report;
    }

    public ArchiveReport restore(ResourceResolver rr, Collection<String> paths) {
        AssetManager am = rr.adaptTo(AssetManager.class);
        if (am == null) {
            throw new IllegalStateException("Asset manager is not available");
        }
        String archive = settings.getArchivePath();
        ArchiveReport report = new ArchiveReport();
        for (String path : paths) {
            try {
                String p = cleanAssetPath(path);
                if (!isUnder(p, archive)) {
                    throw new IllegalArgumentException("Not an archived asset");
                }
                Resource meta = rr.getResource(p + "/jcr:content/metadata");
                String original = meta == null ? null : meta.getValueMap().get(ORIGINAL_PATH, String.class);
                if (original == null) {
                    throw new IllegalArgumentException("No original path recorded for this asset");
                }
                String target = cleanAssetPath(original);
                if (isUnder(target, archive)) {
                    throw new IllegalArgumentException("Recorded original path is invalid");
                }
                String dest = uniqueDestination(am, target);
                ensureFolder(rr, parentOf(dest));
                ModifiableValueMap m = meta.adaptTo(ModifiableValueMap.class);
                if (m != null) {
                    m.remove(ORIGINAL_PATH);
                    m.remove(ARCHIVED_BY);
                    m.remove(ARCHIVED_ON);
                }
                am.moveAsset(p, dest);
                rr.commit();
                report.moved.add(new Moved(p, dest));
            } catch (Exception e) {
                rr.revert();
                LOG.warn("Restore failed for {}: {}", path, e.toString());
                report.failed.add(new Failed(path, userMessage(e)));
            }
        }
        return report;
    }

    public List<ArchivedInfo> listArchived(ResourceResolver rr, int offset, int limit) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("path", settings.getArchivePath());
        p.put("type", "dam:Asset");
        p.put("orderby", "path");
        p.put("p.offset", String.valueOf(Math.max(0, offset)));
        p.put("p.limit", String.valueOf(limit));
        SearchResult sr = queryBuilder.createQuery(PredicateGroup.create(p), rr.adaptTo(Session.class)).getResult();
        List<ArchivedInfo> out = new ArrayList<>();
        Iterator<Resource> it = sr.getResources();
        while (it.hasNext()) {
            Resource r = it.next();
            Resource metaRes = r.getChild("jcr:content/metadata");
            ValueMap meta = metaRes == null ? ValueMap.EMPTY : metaRes.getValueMap();
            ArchivedInfo a = new ArchivedInfo();
            a.path = r.getPath();
            a.originalPath = meta.get(ORIGINAL_PATH, String.class);
            a.archivedBy = meta.get(ARCHIVED_BY, String.class);
            a.archivedOn = iso(meta.get(ARCHIVED_ON, Calendar.class));
            out.add(a);
        }
        return out;
    }

    // ---- scheduled run ----

    /** Scans {@code root} (bounded by the configured caps), archives what it finds and returns a CSV log. */
    public RunResult runScheduled(ResourceResolver rr, String root, int olderThanDays) throws IOException {
        int maxArchive = settings.getScheduledMaxAssets();
        int maxScan = settings.getScheduledMaxScanned();
        int batch = settings.getScanBatchSize();
        int minAge = settings.getScheduledMinAgeDays();
        int age = Math.max(olderThanDays, minAge);

        List<String> found = new ArrayList<>();
        int offset = 0;
        int examined = 0;
        boolean done = false;
        while (!done && found.size() < maxArchive && examined < maxScan) {
            ScanResult sr = scan(rr, root, offset, batch, age);
            for (AssetInfo a : sr.items) {
                if (found.size() < maxArchive) {
                    found.add(a.path);
                }
            }
            examined += sr.scanned;
            offset = sr.nextOffset;
            done = sr.done;
        }
        ArchiveReport rep = archive(rr, found);

        StringBuilder csv = new StringBuilder();
        CsvWriter.writeRow(csv, Arrays.asList("originalPath", "archivedPath", "status", "message"));
        for (Moved m : rep.moved) {
            CsvWriter.writeRow(csv, Arrays.asList(m.from, m.to, "ARCHIVED", ""));
        }
        for (Failed f : rep.failed) {
            CsvWriter.writeRow(csv, Arrays.asList(f.path, "", "FAILED", f.error));
        }
        RunResult result = new RunResult();
        result.examined = examined;
        result.archived = rep.moved.size();
        result.failed = rep.failed.size();
        result.csv = csv.toString();
        return result;
    }

    // ---- helpers ----

    /** Original metadata gets the audit trail BEFORE the move, so it travels with the asset. */
    private void stampBeforeMove(ResourceResolver rr, String path) {
        Resource meta = rr.getResource(path + "/jcr:content/metadata");
        ModifiableValueMap m = meta == null ? null : meta.adaptTo(ModifiableValueMap.class);
        if (m == null) {
            throw new IllegalStateException("Cannot record the original path (no writable metadata)");
        }
        m.put(ORIGINAL_PATH, path);
        m.put(ARCHIVED_BY, rr.getUserID());
        m.put(ARCHIVED_ON, Calendar.getInstance());
    }

    /** A published asset would stay live on Publish after the author-side move, so unpublish it first. */
    private void unpublishIfNeeded(ResourceResolver rr, String path) throws Exception {
        Resource content = rr.getResource(path + "/jcr:content");
        String action = content == null ? null : content.getValueMap().get("cq:lastReplicationAction", String.class);
        if (!"Activate".equals(action)) {
            return;
        }
        Replicator r = replicator;
        if (r == null) {
            throw new IllegalStateException("Asset is published but the replication service is unavailable");
        }
        r.replicate(rr.adaptTo(Session.class), ReplicationActionType.DEACTIVATE, path);
    }

    private static void ensureFolder(ResourceResolver rr, String path) throws PersistenceException {
        Map<String, Object> props = new HashMap<>();
        props.put("jcr:primaryType", "sling:OrderedFolder");
        ResourceUtil.getOrCreateResource(rr, path, props, "sling:OrderedFolder", false);
    }

    private static String uniqueDestination(AssetManager am, String dest) {
        if (!am.assetExists(dest)) {
            return dest;
        }
        int dot = dest.lastIndexOf('.');
        int slash = dest.lastIndexOf('/');
        String stamp = "-" + System.currentTimeMillis();
        return dot > slash ? dest.substring(0, dot) + stamp + dest.substring(dot) : dest + stamp;
    }

    private static String parentOf(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    static boolean isUnder(String path, String base) {
        return path.equals(base) || path.startsWith(base + "/");
    }

    /** Validates a folder path to scan: /content/dam or below, no traversal. */
    public static String cleanFolderPath(String path) {
        String p = path == null ? "" : path.trim();
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (!(p.equals(DAM_ROOT) || p.startsWith(DAM_ROOT + "/")) || p.contains("..")) {
            throw new IllegalArgumentException("Path must be inside " + DAM_ROOT);
        }
        return p;
    }

    /** Validates an asset path: strictly below /content/dam, no traversal. */
    static String cleanAssetPath(String path) {
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("Path is required");
        }
        String p = path.trim();
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (!p.startsWith(DAM_ROOT + "/") || p.contains("..") || p.contains("//")) {
            throw new IllegalArgumentException("Not a valid asset path: " + path);
        }
        return p;
    }

    private static String userMessage(Exception e) {
        return e instanceof IllegalArgumentException ? e.getMessage() : "Operation failed - see the AEM error log";
    }

    private static String iso(Calendar c) {
        return c == null ? null : c.toInstant().toString();
    }
}
