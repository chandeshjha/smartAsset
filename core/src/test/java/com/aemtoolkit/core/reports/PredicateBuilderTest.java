package com.aemtoolkit.core.reports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PredicateBuilderTest {

    private static ReportDefinition def() {
        ReportDefinition d = new ReportDefinition();
        d.setPath("/content/dam/brand");
        return d;
    }

    @Test
    void basicQueryExcludesContentFragmentsByDefault() {
        Map<String, String> p = PredicateBuilder.build(def(), 0, 100);
        assertEquals("/content/dam/brand", p.get("path"));
        assertEquals("dam:Asset", p.get("type"));
        assertEquals("100", p.get("p.limit"));
        assertEquals("jcr:content/contentFragment", p.get("1_property"));
        assertEquals("false", p.get("1_property.value"));
    }

    @Test
    void customMetadataFiltersMapToPropertyPredicates() {
        ReportDefinition d = def();
        d.setFilters(Arrays.asList(
                new ReportDefinition.Filter("brand", "equals", "Acme"),
                new ReportDefinition.Filter("dc:title", "contains", "logo"),
                new ReportDefinition.Filter("jcr:content/metadata/region", "notexists", null)));
        d.validate();
        Map<String, String> p = PredicateBuilder.build(d, 0, 10);
        // 1_property is the content-fragment exclusion; filters follow
        assertEquals("jcr:content/metadata/brand", p.get("2_property"));
        assertEquals("Acme", p.get("2_property.value"));
        assertEquals("jcr:content/metadata/dc:title", p.get("3_property"));
        assertEquals("like", p.get("3_property.operation"));
        assertEquals("%logo%", p.get("3_property.value"));
        assertEquals("jcr:content/metadata/region", p.get("4_property"));
        assertEquals("exists", p.get("4_property.operation"));
        assertEquals("false", p.get("4_property.value"));
    }

    @Test
    void dateRangeUsesChosenBasis() {
        ReportDefinition d = def();
        d.setDateBasis("modified");
        d.setDateFrom("2026-01-01");
        d.setDateTo("2026-01-31");
        d.validate();
        Map<String, String> p = PredicateBuilder.build(d, 0, 10);
        assertEquals("jcr:content/jcr:lastModified", p.get("daterange.property"));
        assertEquals("2026-01-01T00:00:00.000Z", p.get("daterange.lowerBound"));
        assertEquals("2026-01-31T23:59:59.999Z", p.get("daterange.upperBound"));
        assertFalse(PredicateBuilder.build(def(), 0, 10).containsKey("daterange.property"));
    }

    @Test
    void validationRejectsUnsafeInput() {
        ReportDefinition outside = def();
        outside.setPath("/content/other");
        assertThrows(IllegalArgumentException.class, outside::validate);

        ReportDefinition traversal = def();
        traversal.setPath("/content/dam/../../etc");
        assertThrows(IllegalArgumentException.class, traversal::validate);

        ReportDefinition badProp = def();
        badProp.setFilters(Arrays.asList(new ReportDefinition.Filter("a b'; DROP", "equals", "x")));
        assertThrows(IllegalArgumentException.class, badProp::validate);

        ReportDefinition badOp = def();
        badOp.setFilters(Arrays.asList(new ReportDefinition.Filter("brand", "regex", "x")));
        assertThrows(IllegalArgumentException.class, badOp::validate);

        ReportDefinition noValue = def();
        noValue.setFilters(Arrays.asList(new ReportDefinition.Filter("brand", "equals", "")));
        assertThrows(IllegalArgumentException.class, noValue::validate);

        ReportDefinition badCol = def();
        badCol.setColumns(Arrays.asList("path", "password"));
        assertThrows(IllegalArgumentException.class, badCol::validate);
    }

    @Test
    void mimeGroupAndKeyword() {
        ReportDefinition d = def();
        d.setMimePrefix("image/");
        d.setKeyword("summer");
        d.validate();
        Map<String, String> p = PredicateBuilder.build(d, 20, 10);
        assertEquals("summer", p.get("fulltext"));
        assertEquals("image/%", p.get("1_property.value"));
        assertEquals("20", p.get("p.offset"));
        assertTrue(ReportDefinition.STANDARD_COLUMNS.containsKey("size"));
    }
}
