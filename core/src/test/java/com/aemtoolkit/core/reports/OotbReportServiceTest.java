package com.aemtoolkit.core.reports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OotbReportServiceTest {

    @Test
    void acceptsOnlyDirectReportIds() {
        String path = "/var/dam/reports/123e4567-e89b-12d3-a456-426614174000";
        assertEquals(path, OotbReportService.validateReportPath(path));
        assertThrows(IllegalArgumentException.class, () -> OotbReportService.validateReportPath("/var/dam/reports"));
        assertThrows(IllegalArgumentException.class, () -> OotbReportService.validateReportPath(
                "/var/dam/reports/123e4567-e89b-12d3-a456-426614174000/child"));
        assertThrows(IllegalArgumentException.class, () -> OotbReportService.validateReportPath(
                "/content/dam/123e4567-e89b-12d3-a456-426614174000"));
    }

    @Test
    void normalizesNativeOverlayWizardPaths() {
        assertEquals("/libs/dam/gui/content/reports/steps/assetreport",
                OotbReportService.normalizeWizardPath(
                        "/mnt/overlay/dam/gui/content/reports/steps/assetreport.html"));
        assertThrows(IllegalArgumentException.class,
                () -> OotbReportService.normalizeWizardPath("/apps/example/report.html"));
    }

    @Test
    void restoresSavedScopeAndDateBoundsOverTemplateDefaults() {
        Map<String, String> defaults = new LinkedHashMap<>();
        defaults.put("path", "/content/dam");
        defaults.put("type", "dam:Asset");
        defaults.put("0_daterange.property", "jcr:created");
        defaults.put("0_daterange.lowerOperation", ">=");
        defaults.put("0_daterange.upperOperation", "<=");

        Map<String, String> params = OotbReportService.buildReportParameters(defaults,
                "/content/dam/brand", "2026-01-01T00:00:00.000Z", "2026-01-31T23:59:59.999Z");

        assertEquals("/content/dam/brand", params.get("path"));
        assertEquals("dam:Asset", params.get("type"));
        assertEquals("jcr:created", params.get("0_daterange.property"));
        assertEquals("2026-01-01T00:00:00.000Z", params.get("0_daterange.lowerBound"));
        assertEquals("2026-01-31T23:59:59.999Z", params.get("0_daterange.upperBound"));
    }
}
