package com.aemtoolkit.core.errorscout;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Streams an AEM / generic log and folds it into unique {@link ErrorLogEntry}s.
 * Pure Java: no AEM dependencies.
 */
public final class LogParser {

    /** 23.11.2026 10:15:30.123 [pod-name] *ERROR* [thread] logger message  (AEM as a Cloud Service) */
    private static final Pattern CLOUD = Pattern.compile(
            "(\\d{2}\\.\\d{2}\\.\\d{4} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+\\[.+?\\]\\s+\\*?(ERROR|WARN|FATAL|CRITICAL)\\*?\\s+\\[(.+?)\\]\\s+(.+)");
    /** 23.11.2026 10:15:30.123 *ERROR* [thread] logger message  (AEM 6.x) */
    private static final Pattern AEM = Pattern.compile(
            "(\\d{2}\\.\\d{2}\\.\\d{4} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+\\*?(ERROR|WARN|FATAL|CRITICAL)\\*?\\s+\\[(.+?)\\]\\s+(.+)");
    /** 2026-11-23 10:15:30,123 ERROR message  (generic log4j-style) */
    private static final Pattern GENERIC = Pattern.compile(
            "(\\d{4}-\\d{2}-\\d{2}[T\\s]\\d{2}:\\d{2}:\\d{2}[,\\.]\\d{3})\\s+(ERROR|WARN|FATAL|CRITICAL)\\s+(.+)");
    private static final Pattern FRAME = Pattern.compile("^\\s*at\\s+([\\w.$]+)\\(([\\w.]+:\\d+)\\)");

    static final int MAX_STACK_LINES = 100;
    static final int MAX_MESSAGE_CHARS = 2000;

    private final int maxUniqueErrors;

    public LogParser(int maxUniqueErrors) {
        this.maxUniqueErrors = Math.max(1, maxUniqueErrors);
    }

    public LogAnalysisResult parse(InputStream in, String fileName) throws IOException {
        long start = System.currentTimeMillis();
        LogAnalysisResult result = new LogAnalysisResult();
        result.setFileName(fileName);

        Map<String, ErrorLogEntry> unique = new LinkedHashMap<>();
        boolean truncated = false;

        ErrorLogEntry current = null;
        StringBuilder stack = new StringBuilder();
        int stackLines = 0;
        int lineNo = 0;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                String[] head = matchHeader(line);
                if (head != null) {
                    truncated |= flush(unique, current, stack);
                    current = new ErrorLogEntry();
                    current.setTimestamp(head[0]);
                    current.setLogLevel(head[1]);
                    String msg = head[2];
                    current.setErrorMessage(msg.length() > MAX_MESSAGE_CHARS ? msg.substring(0, MAX_MESSAGE_CHARS) : msg);
                    current.setLineNumber(lineNo);
                    current.setErrorCategory(categorize(msg));
                    stack.setLength(0);
                    stackLines = 0;
                } else if (current != null && stackLines < MAX_STACK_LINES) {
                    Matcher frame = FRAME.matcher(line);
                    String trimmed = line.trim();
                    if (frame.find()) {
                        stack.append(line).append('\n');
                        stackLines++;
                        if (current.getSourceFile() == null) {
                            String[] parts = frame.group(2).split(":");
                            if (parts.length == 2) {
                                current.setSourceFile(parts[0]);
                            }
                        }
                    } else if (trimmed.startsWith("Caused by:") || trimmed.startsWith("Exception")
                            || trimmed.contains("Error:")) {
                        stack.append(line).append('\n');
                        stackLines++;
                    }
                }
            }
            truncated |= flush(unique, current, stack);
        }

        List<ErrorLogEntry> errors = new ArrayList<>(unique.values());
        for (ErrorLogEntry e : errors) {
            e.calculatePriority();
            e.setRecommendations(new ArrayList<>(Recommendations.forCategory(e.getErrorCategory())));
        }
        errors.sort((a, b) -> {
            int byPriority = Integer.compare(priorityOrder(a.getPriority()), priorityOrder(b.getPriority()));
            return byPriority != 0 ? byPriority : Integer.compare(b.getFrequency(), a.getFrequency());
        });

        result.setTotalLines(lineNo);
        result.setErrors(errors);
        result.setTruncated(truncated);
        result.calculateStatistics();
        result.setAnalysisTime(System.currentTimeMillis() - start);
        return result;
    }

    /** @return true if a brand-new error had to be dropped because the unique-error cap was reached. */
    private boolean flush(Map<String, ErrorLogEntry> unique, ErrorLogEntry entry, StringBuilder stack) {
        if (entry == null) {
            return false;
        }
        if (stack.length() > 0) {
            entry.setStackTrace(stack.toString().trim());
        }
        String sig = entry.signature();
        ErrorLogEntry existing = unique.get(sig);
        if (existing != null) {
            existing.incrementFrequency();
            existing.setTimestamp(entry.getTimestamp());
            if (existing.getStackTrace() == null && entry.getStackTrace() != null) {
                existing.setStackTrace(entry.getStackTrace());
                existing.setSourceFile(entry.getSourceFile());
            }
            return false;
        }
        if (unique.size() >= maxUniqueErrors) {
            return true;
        }
        unique.put(sig, entry);
        return false;
    }

    /** @return {timestamp, level, message} or null when the line is not a log header. */
    private static String[] matchHeader(String line) {
        Matcher m = CLOUD.matcher(line);
        if (m.find()) {
            return new String[] {m.group(1), m.group(2), m.group(4)};
        }
        m = AEM.matcher(line);
        if (m.find()) {
            return new String[] {m.group(1), m.group(2), m.group(4)};
        }
        m = GENERIC.matcher(line);
        if (m.find()) {
            return new String[] {m.group(1), m.group(2), m.group(3)};
        }
        return null;
    }

    static String categorize(String message) {
        if (message == null) {
            return "UNCATEGORIZED";
        }
        String m = message.toLowerCase();
        if (m.contains("nullpointer") || m.contains("null pointer")) return "NULL_POINTER";
        if (m.contains("outofmemory") || m.contains("heap")) return "MEMORY";
        if (m.contains("timeout") || m.contains("timed out")) return "TIMEOUT";
        if (m.contains("connection") || m.contains("socket")) return "CONNECTION";
        if (m.contains("authentication") || m.contains("authorization")) return "SECURITY";
        if (m.contains("sql") || m.contains("database")) return "DATABASE";
        if (m.contains("file") || m.contains("path")) return "FILE_SYSTEM";
        if (m.contains("xml") || m.contains("json") || m.contains("parse")) return "PARSING";
        if (m.contains("servlet") || m.contains("sling")) return "AEM_SERVLET";
        if (m.contains("osgi") || m.contains("bundle")) return "OSGI";
        if (m.contains("workflow")) return "WORKFLOW";
        if (m.contains("replication")) return "REPLICATION";
        return "GENERAL";
    }

    /** Accepts error.log, error.log.2026-11-22, *.txt (case-insensitive). */
    public static boolean isValidLogFileName(String name) {
        return name != null && name.toLowerCase().matches(".+\\.(log|txt)(\\.[\\w.-]+)?");
    }

    private static int priorityOrder(String p) {
        switch (p) {
            case "CRITICAL": return 0;
            case "HIGH": return 1;
            case "MEDIUM": return 2;
            default: return 3;
        }
    }
}
