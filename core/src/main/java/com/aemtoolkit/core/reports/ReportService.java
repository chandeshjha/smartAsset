package com.aemtoolkit.core.reports;

import com.aemtoolkit.core.ToolkitSettings;
import com.aemtoolkit.core.util.CsvWriter;
import com.day.cq.search.PredicateGroup;
import com.day.cq.search.QueryBuilder;
import com.day.cq.search.result.SearchResult;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.jcr.Session;
import org.apache.sling.api.resource.Resource;
import org.apache.sling.api.resource.ResourceResolver;
import org.apache.sling.api.resource.ValueMap;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

/**
 * Runs asset reports: filters (including custom metadata values), chosen standard + custom metadata columns,
 * a small preview for the UI and a streaming CSV export. Everything runs with the caller's permissions
 * (interactive) or the toolkit service user (scheduled).
 */
@Component(service = ReportService.class)
public class ReportService {

    private static final int PAGE = 500;
    private static final int FIELD_SAMPLE = 200;
    private static final List<String> HIDDEN_FIELDS = Arrays.asList("jcr:primaryType", "jcr:mixinTypes", "jcr:uuid");

    @Reference
    private QueryBuilder queryBuilder;

    @Reference
    private ToolkitSettings settings;

    public static class Preview {
        public List<String> headers = new ArrayList<>();
        public List<List<String>> rows = new ArrayList<>();
        public long total;
        public boolean truncated;
    }

    public static class FieldInfo {
        public String name;
        public int count;
    }

    // ---- preview ----

    public Preview preview(ResourceResolver rr, ReportDefinition def) {
        def.validate();
        int limit = settings.getReportPreviewRows();
        SearchResult sr = search(rr, def, 0, limit);
        Preview p = new Preview();
        p.headers = headers(def);
        Iterator<Resource> it = sr.getResources();
        while (it.hasNext()) {
            p.rows.add(row(it.next(), def));
        }
        p.total = Math.max(sr.getTotalMatches(), p.rows.size());
        p.truncated = p.total > p.rows.size();
        return p;
    }

    // ---- export ----

    /** Streams the full report as CSV (header + rows). @return number of data rows written */
    public int writeCsv(ResourceResolver rr, ReportDefinition def, Appendable out) throws IOException {
        def.validate();
        CsvWriter.writeRow(out, headers(def));
        int max = settings.getReportMaxRows();
        int written = 0;
        int offset = 0;
        while (written < max) {
            int want = Math.min(PAGE, max - written);
            SearchResult sr = search(rr, def, offset, want);
            int got = 0;
            Iterator<Resource> it = sr.getResources();
            while (it.hasNext()) {
                CsvWriter.writeRow(out, row(it.next(), def));
                got++;
            }
            written += got;
            offset += got;
            if (got < want) {
                break;
            }
        }
        return written;
    }

    // ---- custom metadata discovery ----

    /** Property names found under jcr:content/metadata of a sample of assets, most common first. */
    public List<FieldInfo> metadataFields(ResourceResolver rr, String path) {
        ReportDefinition def = new ReportDefinition();
        def.setPath(path);
        def.setIncludeContentFragments(true);
        def.validate();
        SearchResult sr = search(rr, def, 0, FIELD_SAMPLE);
        Map<String, Integer> counts = new HashMap<>();
        Iterator<Resource> it = sr.getResources();
        while (it.hasNext()) {
            Resource meta = it.next().getChild("jcr:content/metadata");
            if (meta == null) {
                continue;
            }
            for (String key : meta.getValueMap().keySet()) {
                if (!HIDDEN_FIELDS.contains(key)) {
                    counts.merge(key, 1, Integer::sum);
                }
            }
        }
        List<FieldInfo> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            FieldInfo f = new FieldInfo();
            f.name = e.getKey();
            f.count = e.getValue();
            out.add(f);
        }
        out.sort((a, b) -> b.count != a.count ? Integer.compare(b.count, a.count) : a.name.compareTo(b.name));
        return out.size() > 150 ? new ArrayList<>(out.subList(0, 150)) : out;
    }

    // ---- internals ----

    private SearchResult search(ResourceResolver rr, ReportDefinition def, int offset, int limit) {
        Map<String, String> predicates = PredicateBuilder.build(def, offset, limit);
        return queryBuilder.createQuery(PredicateGroup.create(predicates), rr.adaptTo(Session.class)).getResult();
    }

    private static List<String> headers(ReportDefinition def) {
        List<String> h = new ArrayList<>();
        for (String c : def.getColumns()) {
            h.add(ReportDefinition.STANDARD_COLUMNS.get(c));
        }
        for (String m : def.getMetadataColumns()) {
            h.add(m.trim());
        }
        return h;
    }

    private static List<String> row(Resource asset, ReportDefinition def) {
        ValueMap vm = asset.getValueMap();
        Resource content = asset.getChild("jcr:content");
        ValueMap cvm = content == null ? ValueMap.EMPTY : content.getValueMap();
        Resource metaRes = asset.getChild("jcr:content/metadata");
        ValueMap meta = metaRes == null ? ValueMap.EMPTY : metaRes.getValueMap();

        List<String> row = new ArrayList<>();
        for (String c : def.getColumns()) {
            row.add(standard(c, asset, vm, cvm, meta));
        }
        for (String m : def.getMetadataColumns()) {
            row.add(readProperty(asset, ReportDefinition.resolveProperty(m)));
        }
        return row;
    }

    private static String standard(String column, Resource asset, ValueMap vm, ValueMap cvm, ValueMap meta) {
        switch (column) {
            case "path": return asset.getPath();
            case "name": return asset.getName();
            case "title": {
                String t = meta.get("dc:title", String.class);
                return t == null || t.isEmpty() ? asset.getName() : t;
            }
            case "mimeType": return text(meta.get("dc:format"));
            case "size": return text(meta.get("dam:size"));
            case "created": return text(vm.get("jcr:created"));
            case "createdBy": return text(vm.get("jcr:createdBy"));
            case "modified": return text(cvm.get("jcr:lastModified"));
            case "modifiedBy": return text(cvm.get("jcr:lastModifiedBy"));
            case "published":
                return "Activate".equals(cvm.get("cq:lastReplicationAction", String.class))
                        ? text(cvm.get("cq:lastReplicated")) : "";
            case "expires": return text(meta.get("prism:expirationDate"));
            case "tags": return text(meta.get("cq:tags"));
            default: return "";
        }
    }

    /** relPath is relative to the asset node, e.g. jcr:content/metadata/brand */
    private static String readProperty(Resource asset, String relPath) {
        int idx = relPath.lastIndexOf('/');
        Resource holder = idx < 0 ? asset : asset.getChild(relPath.substring(0, idx));
        if (holder == null) {
            return "";
        }
        return text(holder.getValueMap().get(relPath.substring(idx + 1)));
    }

    /** Dates become ISO-8601 (UTC), multi-values are joined with "; ", binaries are not dumped. */
    static String text(Object v) {
        if (v == null) {
            return "";
        }
        if (v instanceof Calendar) {
            return ((Calendar) v).toInstant().toString();
        }
        if (v instanceof InputStream) {
            return "[binary]";
        }
        if (v instanceof Object[]) {
            List<String> parts = new ArrayList<>();
            for (Object o : (Object[]) v) {
                parts.add(text(o));
            }
            return String.join("; ", parts);
        }
        return v.toString();
    }

    /** For tests / callers needing the column catalogue. */
    public static Map<String, String> standardColumns() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(ReportDefinition.STANDARD_COLUMNS));
    }
}
