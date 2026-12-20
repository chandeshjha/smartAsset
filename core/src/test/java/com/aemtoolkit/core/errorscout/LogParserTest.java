package com.aemtoolkit.core.errorscout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class LogParserTest {

    private static LogAnalysisResult parse(String log, int max) throws Exception {
        return new LogParser(max).parse(new ByteArrayInputStream(log.getBytes(StandardCharsets.UTF_8)), "error.log");
    }

    private static final String CLOUD_LOG =
            "23.11.2026 10:00:01.100 [cm-p1-e2-aem-author-abc] *ERROR* [sling-1] com.foo.Bar Request 123 failed: java.lang.NullPointerException\n"
          + "java.lang.NullPointerException: x\n"
          + "\tat com.foo.Bar.run(Bar.java:42)\n"
          + "\tat com.foo.Baz.call(Baz.java:7)\n"
          + "Caused by: java.io.IOException: boom\n"
          + "23.11.2026 10:00:02.200 [cm-p1-e2-aem-author-abc] *INFO* [sling-1] com.foo.Bar just info\n"
          + "23.11.2026 10:00:03.300 [cm-p1-e2-aem-author-abc] *ERROR* [sling-2] com.foo.Bar Request 456 failed: java.lang.NullPointerException\n"
          + "23.11.2026 10:00:04.400 [cm-p1-e2-aem-author-abc] *WARN* [sling-2] com.foo.Slow connection timed out after 30000 ms\n";

    @Test
    void foldsDuplicatesAndKeepsStackTrace() throws Exception {
        LogAnalysisResult r = parse(CLOUD_LOG, 1000);
        assertEquals(2, r.getTotalErrors());           // NPE (x2) + timeout warn; INFO ignored
        assertEquals(3, r.getTotalOccurrences());
        assertEquals(8, r.getTotalLines());
        ErrorLogEntry npe = r.getErrors().stream().filter(e -> e.getFrequency() == 2).findFirst().orElse(null);
        assertNotNull(npe);
        assertEquals("NULL_POINTER", npe.getErrorCategory());
        assertEquals("Bar.java", npe.getSourceFile());
        assertTrue(npe.getStackTrace().contains("Caused by: java.io.IOException"));
        assertEquals("23.11.2026 10:00:03.300", npe.getTimestamp()); // last occurrence
        assertFalse(npe.getRecommendations().isEmpty());
    }

    @Test
    void warnTimeoutIsLowOrMediumNotCritical() throws Exception {
        LogAnalysisResult r = parse(CLOUD_LOG, 1000);
        ErrorLogEntry warn = r.getErrors().stream().filter(e -> "WARN".equals(e.getLogLevel())).findFirst().get();
        assertEquals("TIMEOUT", warn.getErrorCategory());
        assertEquals("LOW", warn.getPriority());        // WARN(15), frequency 1
    }

    @Test
    void parsesLegacyAemAndGenericFormats() throws Exception {
        String log = "23.11.2026 10:00:01.100 *ERROR* [qtp-1] org.apache.sling.Foo OutOfMemoryError: Java heap space\n"
                   + "2026-11-23 10:00:01,100 ERROR Database connection lost\n";
        LogAnalysisResult r = parse(log, 1000);
        assertEquals(2, r.getTotalErrors());
        assertTrue(r.getErrors().stream().anyMatch(e -> e.getErrorCategory().equals("MEMORY")));
    }

    @Test
    void capsUniqueErrorsButKeepsCountingKnownOnes() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5; i++) {
            sb.append("2026-11-23 10:00:0").append(i).append(",000 ERROR distinct-").append((char) ('a' + i)).append(" problem\n");
        }
        sb.append("2026-11-23 10:00:09,000 ERROR distinct-a problem\n");
        LogAnalysisResult r = parse(sb.toString(), 3);
        assertEquals(3, r.getTotalErrors());
        assertTrue(r.isTruncated());
        assertEquals(4, r.getTotalOccurrences());       // a(2)+b+c
    }

    @Test
    void priorityScoring() {
        ErrorLogEntry e = new ErrorLogEntry();
        e.setLogLevel("ERROR");
        e.calculatePriority();
        assertEquals("MEDIUM", e.getPriority());        // 30
        e.setFrequency(11);
        e.calculatePriority();
        assertEquals("HIGH", e.getPriority());          // 40
        e.setFrequency(101);
        e.calculatePriority();
        assertEquals("CRITICAL", e.getPriority());      // 60
        e.setLogLevel("FATAL");
        e.setFrequency(1);
        e.calculatePriority();
        assertEquals("HIGH", e.getPriority());          // 50
    }

    @Test
    void signatureMasksVolatileParts() {
        ErrorLogEntry a = new ErrorLogEntry();
        a.setLogLevel("ERROR");
        a.setErrorMessage("Job 123 failed at 10:00:01 id 550e8400-e29b-41d4-a716-446655440000");
        ErrorLogEntry b = new ErrorLogEntry();
        b.setLogLevel("ERROR");
        b.setErrorMessage("Job 999 failed at 23:59:59 id 123e4567-e89b-12d3-a456-426614174000");
        assertEquals(a.signature(), b.signature());
    }

    @Test
    void fileNameValidation() {
        assertTrue(LogParser.isValidLogFileName("error.log"));
        assertTrue(LogParser.isValidLogFileName("ERROR.LOG"));
        assertTrue(LogParser.isValidLogFileName("error.log.2026-11-22"));
        assertTrue(LogParser.isValidLogFileName("notes.txt"));
        assertFalse(LogParser.isValidLogFileName("evil.exe"));
        assertFalse(LogParser.isValidLogFileName("log"));
        assertFalse(LogParser.isValidLogFileName(null));
    }

    @Test
    void emptyInputIsFine() throws Exception {
        LogAnalysisResult r = parse("", 10);
        assertEquals(0, r.getTotalErrors());
        assertEquals(0, r.getTotalLines());
    }
}
