package com.aemtoolkit.core.reports;

import java.util.LinkedHashMap;
import java.util.Map;

/** Turns a {@link ReportDefinition} into QueryBuilder predicates. Pure Java so it can be unit tested. */
public final class PredicateBuilder {

    private PredicateBuilder() {
    }

    /** Relative property path used by each "date basis". */
    static String dateProperty(String basis) {
        switch (basis) {
            case "created": return "jcr:created";
            case "modified": return "jcr:content/jcr:lastModified";
            case "published": return "jcr:content/cq:lastReplicated";
            case "expires": return "jcr:content/metadata/prism:expirationDate";
            default: throw new IllegalArgumentException("Unknown date basis: " + basis);
        }
    }

    /**
     * @param limit  page size; use -1 for "no limit" (callers must page themselves)
     */
    public static Map<String, String> build(ReportDefinition def, int offset, int limit) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("path", def.getPath());
        p.put("type", "dam:Asset");
        if (!def.getKeyword().isEmpty()) {
            p.put("fulltext", def.getKeyword());
        }

        int n = 1;
        if (!def.getMimePrefix().isEmpty()) {
            String key = (n++) + "_property";
            p.put(key, "jcr:content/metadata/dc:format");
            p.put(key + ".operation", "like");
            p.put(key + ".value", def.getMimePrefix() + "%");
        }
        if (!def.isIncludeContentFragments()) {
            String key = (n++) + "_property";
            p.put(key, "jcr:content/contentFragment");
            p.put(key + ".operation", "exists");
            p.put(key + ".value", "false");
        }
        for (ReportDefinition.Filter f : def.getFilters()) {
            String key = (n++) + "_property";
            p.put(key, ReportDefinition.resolveProperty(f.getProperty()));
            String v = f.getValue() == null ? "" : f.getValue();
            switch (f.getOp()) {
                case "equals":
                    p.put(key + ".value", v);
                    break;
                case "notequals":
                    p.put(key + ".operation", "unequals");
                    p.put(key + ".value", v);
                    break;
                case "contains":
                    p.put(key + ".operation", "like");
                    p.put(key + ".value", "%" + v + "%");
                    break;
                case "startswith":
                    p.put(key + ".operation", "like");
                    p.put(key + ".value", v + "%");
                    break;
                case "exists":
                    p.put(key + ".operation", "exists");
                    p.put(key + ".value", "true");
                    break;
                case "notexists":
                    p.put(key + ".operation", "exists");
                    p.put(key + ".value", "false");
                    break;
                default:
                    throw new IllegalArgumentException("Unknown operator: " + f.getOp());
            }
        }

        if (!def.getDateBasis().isEmpty() && (!def.getDateFrom().isEmpty() || !def.getDateTo().isEmpty())) {
            p.put("daterange.property", dateProperty(def.getDateBasis()));
            if (!def.getDateFrom().isEmpty()) {
                p.put("daterange.lowerBound", def.getDateFrom() + "T00:00:00.000Z");
                p.put("daterange.lowerOperation", ">=");
            }
            if (!def.getDateTo().isEmpty()) {
                p.put("daterange.upperBound", def.getDateTo() + "T23:59:59.999Z");
                p.put("daterange.upperOperation", "<=");
            }
        }

        p.put("orderby", "path");
        p.put("p.offset", String.valueOf(Math.max(0, offset)));
        p.put("p.limit", String.valueOf(limit));
        p.put("p.guessTotal", "10000");
        return p;
    }
}
