package com.aemtoolkit.core.errorscout;

import java.util.ArrayList;
import java.util.List;

/** Result of analysing one uploaded log file. Serialised as-is to the UI. */
public class LogAnalysisResult {

    private String fileName;
    private long fileSize;
    private int totalLines;
    private int totalErrors;
    private int totalOccurrences;
    private int criticalCount;
    private int highCount;
    private int mediumCount;
    private int lowCount;
    private boolean truncated;
    private List<ErrorLogEntry> errors = new ArrayList<>();
    private String overallSummary;
    private boolean aiUsed;
    private long analysisTime;

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }
    public int getTotalLines() { return totalLines; }
    public void setTotalLines(int totalLines) { this.totalLines = totalLines; }
    public int getTotalErrors() { return totalErrors; }
    public int getTotalOccurrences() { return totalOccurrences; }
    public int getCriticalCount() { return criticalCount; }
    public int getHighCount() { return highCount; }
    public int getMediumCount() { return mediumCount; }
    public int getLowCount() { return lowCount; }
    public boolean isTruncated() { return truncated; }
    public void setTruncated(boolean truncated) { this.truncated = truncated; }
    public List<ErrorLogEntry> getErrors() { return errors; }
    public void setErrors(List<ErrorLogEntry> errors) { this.errors = errors; }
    public String getOverallSummary() { return overallSummary; }
    public void setOverallSummary(String overallSummary) { this.overallSummary = overallSummary; }
    public boolean isAiUsed() { return aiUsed; }
    public void setAiUsed(boolean aiUsed) { this.aiUsed = aiUsed; }
    public long getAnalysisTime() { return analysisTime; }
    public void setAnalysisTime(long analysisTime) { this.analysisTime = analysisTime; }

    public void calculateStatistics() {
        totalErrors = errors.size();
        totalOccurrences = 0;
        criticalCount = 0;
        highCount = 0;
        mediumCount = 0;
        lowCount = 0;
        for (ErrorLogEntry e : errors) {
            totalOccurrences += e.getFrequency();
            switch (e.getPriority()) {
                case "CRITICAL": criticalCount++; break;
                case "HIGH": highCount++; break;
                case "MEDIUM": mediumCount++; break;
                default: lowCount++;
            }
        }
    }

    /** Rule-based summary, used when AI is off or unavailable. */
    public String defaultSummary() {
        return String.format("Found %d unique errors (%d occurrences). Priority breakdown: %d Critical, %d High, "
                        + "%d Medium, %d Low. Immediate attention required for critical and high priority errors.",
                totalErrors, totalOccurrences, criticalCount, highCount, mediumCount, lowCount);
    }
}
