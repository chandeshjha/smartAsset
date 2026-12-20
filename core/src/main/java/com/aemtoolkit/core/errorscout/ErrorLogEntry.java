package com.aemtoolkit.core.errorscout;

import java.util.ArrayList;
import java.util.List;

/**
 * One unique error found in a log (duplicates are folded into {@link #frequency}).
 * Field names are part of the JSON contract with the UI - do not rename lightly.
 */
public class ErrorLogEntry {

    private String timestamp;
    private String logLevel;
    private String errorMessage;
    private String stackTrace;
    private String errorCategory;
    private String priority = "LOW";
    private int frequency = 1;
    private List<String> recommendations = new ArrayList<>();
    private String aiAnalysis;
    private String sourceFile;
    private int lineNumber;

    public String getTimestamp() { return timestamp; }
    public void setTimestamp(String timestamp) { this.timestamp = timestamp; }
    public String getLogLevel() { return logLevel; }
    public void setLogLevel(String logLevel) { this.logLevel = logLevel; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getStackTrace() { return stackTrace; }
    public void setStackTrace(String stackTrace) { this.stackTrace = stackTrace; }
    public String getErrorCategory() { return errorCategory; }
    public void setErrorCategory(String errorCategory) { this.errorCategory = errorCategory; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public int getFrequency() { return frequency; }
    public void setFrequency(int frequency) { this.frequency = frequency; }
    public void incrementFrequency() { this.frequency++; }
    public List<String> getRecommendations() { return recommendations; }
    public void setRecommendations(List<String> recommendations) { this.recommendations = recommendations; }
    public String getAiAnalysis() { return aiAnalysis; }
    public void setAiAnalysis(String aiAnalysis) { this.aiAnalysis = aiAnalysis; }
    public String getSourceFile() { return sourceFile; }
    public void setSourceFile(String sourceFile) { this.sourceFile = sourceFile; }
    public int getLineNumber() { return lineNumber; }
    public void setLineNumber(int lineNumber) { this.lineNumber = lineNumber; }

    /**
     * Score = severity + frequency bonus.
     * FATAL/CRITICAL 50, ERROR 30, WARN 15, other 5; frequency &gt;100 +30, &gt;50 +20, &gt;10 +10.
     * Score &gt;=60 CRITICAL, &gt;=40 HIGH, &gt;=20 MEDIUM, else LOW.
     */
    public void calculatePriority() {
        if (logLevel == null) {
            priority = "LOW";
            return;
        }
        int score;
        switch (logLevel.toUpperCase()) {
            case "FATAL":
            case "CRITICAL":
                score = 50;
                break;
            case "ERROR":
                score = 30;
                break;
            case "WARN":
            case "WARNING":
                score = 15;
                break;
            default:
                score = 5;
        }
        if (frequency > 100) {
            score += 30;
        } else if (frequency > 50) {
            score += 20;
        } else if (frequency > 10) {
            score += 10;
        }
        if (score >= 60) {
            priority = "CRITICAL";
        } else if (score >= 40) {
            priority = "HIGH";
        } else if (score >= 20) {
            priority = "MEDIUM";
        } else {
            priority = "LOW";
        }
    }

    /** Level + message with dates, times, UUIDs and numbers masked, so repeats of one error collapse. */
    public String signature() {
        StringBuilder sb = new StringBuilder(logLevel != null ? logLevel : "UNKNOWN").append('|');
        if (errorMessage != null) {
            sb.append(errorMessage
                    .replaceAll("\\d{4}-\\d{2}-\\d{2}", "DATE")
                    .replaceAll("\\d{2}:\\d{2}:\\d{2}", "TIME")
                    .replaceAll("\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b", "UUID")
                    .replaceAll("\\d+", "NUM"));
        }
        return sb.toString();
    }
}
