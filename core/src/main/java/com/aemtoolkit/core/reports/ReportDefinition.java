package com.aemtoolkit.core.reports;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What to report on. Deserialised from the UI's JSON and stored (as JSON) on report schedules.
 * Pure Java: {@link PredicateBuilder} turns it into QueryBuilder predicates.
 */
public class ReportDefinition {

    public static final List<String> OPERATORS =
            Arrays.asList("equals", "notequals", "contains", "startswith", "exists", "notexists");

    /** Standard column id -&gt; header label, in display order. */
    public static final Map<String, String> STANDARD_COLUMNS = new LinkedHashMap<>();
    static {
        STANDARD_COLUMNS.put("path", "Path");
        STANDARD_COLUMNS.put("name", "Name");
        STANDARD_COLUMNS.put("title", "Title");
        STANDARD_COLUMNS.put("mimeType", "MIME type");
        STANDARD_COLUMNS.put("size", "Size (bytes)");
        STANDARD_COLUMNS.put("created", "Created");
        STANDARD_COLUMNS.put("createdBy", "Created by");
        STANDARD_COLUMNS.put("modified", "Modified");
        STANDARD_COLUMNS.put("modifiedBy", "Modified by");
        STANDARD_COLUMNS.put("published", "Published");
        STANDARD_COLUMNS.put("expires", "Expires");
        STANDARD_COLUMNS.put("tags", "Tags");
    }

    static final List<String> DEFAULT_COLUMNS =
            Arrays.asList("path", "title", "mimeType", "size", "created", "modified", "published");
    static final List<String> DATE_BASES = Arrays.asList("created", "modified", "published", "expires");
    private static final Pattern PROPERTY = Pattern.compile("^[A-Za-z0-9_:\\-./]+$");
    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    static final int MAX_FILTERS = 10;
    static final int MAX_METADATA_COLUMNS = 30;

    public static class Filter {
        private String property;
        private String op;
        private String value;

        public Filter() {
        }

        public Filter(String property, String op, String value) {
            this.property = property;
            this.op = op;
            this.value = value;
        }

        public String getProperty() { return property; }
        public String getOp() { return op; }
        public String getValue() { return value; }
    }

    private String path = "/content/dam";
    private String keyword;
    private String mimePrefix;
    private String dateBasis;
    private String dateFrom;
    private String dateTo;
    private boolean includeContentFragments;
    private List<Filter> filters;
    private List<String> columns;
    private List<String> metadataColumns;

    public String getPath() { return path == null || path.trim().isEmpty() ? "/content/dam" : path.trim(); }
    public void setPath(String path) { this.path = path; }
    public String getKeyword() { return keyword == null ? "" : keyword.trim(); }
    public void setKeyword(String keyword) { this.keyword = keyword; }
    public String getMimePrefix() { return mimePrefix == null ? "" : mimePrefix.trim(); }
    public void setMimePrefix(String mimePrefix) { this.mimePrefix = mimePrefix; }
    public String getDateBasis() { return dateBasis == null ? "" : dateBasis.trim(); }
    public void setDateBasis(String dateBasis) { this.dateBasis = dateBasis; }
    public String getDateFrom() { return dateFrom == null ? "" : dateFrom.trim(); }
    public void setDateFrom(String dateFrom) { this.dateFrom = dateFrom; }
    public String getDateTo() { return dateTo == null ? "" : dateTo.trim(); }
    public void setDateTo(String dateTo) { this.dateTo = dateTo; }
    public boolean isIncludeContentFragments() { return includeContentFragments; }
    public void setIncludeContentFragments(boolean v) { this.includeContentFragments = v; }
    public List<Filter> getFilters() { return filters == null ? new ArrayList<>() : filters; }
    public void setFilters(List<Filter> filters) { this.filters = filters; }
    public List<String> getColumns() {
        return columns == null || columns.isEmpty() ? DEFAULT_COLUMNS : columns;
    }
    public void setColumns(List<String> columns) { this.columns = columns; }
    public List<String> getMetadataColumns() { return metadataColumns == null ? new ArrayList<>() : metadataColumns; }
    public void setMetadataColumns(List<String> metadataColumns) { this.metadataColumns = metadataColumns; }

    /** Property name as typed by the user -&gt; path relative to the asset node. Bare names live under metadata. */
    public static String resolveProperty(String name) {
        String n = name.trim();
        return n.indexOf('/') >= 0 ? n : "jcr:content/metadata/" + n;
    }

    /** @throws IllegalArgumentException with a user-presentable message */
    public void validate() {
        String p = getPath();
        if (!(p.equals("/content/dam") || p.startsWith("/content/dam/")) || p.contains("..")) {
            throw new IllegalArgumentException("Path must be inside /content/dam");
        }
        if (!getMimePrefix().isEmpty() && !getMimePrefix().matches("^[a-z]+/$")) {
            throw new IllegalArgumentException("Invalid MIME type group");
        }
        if (!getDateBasis().isEmpty()) {
            if (!DATE_BASES.contains(getDateBasis())) {
                throw new IllegalArgumentException("Unknown date basis: " + getDateBasis());
            }
            if (!getDateFrom().isEmpty() && !DATE.matcher(getDateFrom()).matches()
                    || !getDateTo().isEmpty() && !DATE.matcher(getDateTo()).matches()) {
                throw new IllegalArgumentException("Dates must be yyyy-MM-dd");
            }
        }
        if (getFilters().size() > MAX_FILTERS) {
            throw new IllegalArgumentException("At most " + MAX_FILTERS + " metadata filters");
        }
        for (Filter f : getFilters()) {
            if (f.getProperty() == null || !PROPERTY.matcher(f.getProperty().trim()).matches()
                    || f.getProperty().contains("..")) {
                throw new IllegalArgumentException("Invalid metadata property name: " + f.getProperty());
            }
            if (f.getOp() == null || !OPERATORS.contains(f.getOp())) {
                throw new IllegalArgumentException("Unknown operator: " + f.getOp());
            }
            boolean needsValue = !f.getOp().equals("exists") && !f.getOp().equals("notexists");
            if (needsValue && (f.getValue() == null || f.getValue().isEmpty())) {
                throw new IllegalArgumentException("A value is required for '" + f.getProperty() + "'");
            }
        }
        for (String c : getColumns()) {
            if (!STANDARD_COLUMNS.containsKey(c)) {
                throw new IllegalArgumentException("Unknown column: " + c);
            }
        }
        if (getMetadataColumns().size() > MAX_METADATA_COLUMNS) {
            throw new IllegalArgumentException("At most " + MAX_METADATA_COLUMNS + " metadata columns");
        }
        for (String m : getMetadataColumns()) {
            if (m == null || !PROPERTY.matcher(m.trim()).matches() || m.contains("..")) {
                throw new IllegalArgumentException("Invalid metadata column: " + m);
            }
        }
    }
}
