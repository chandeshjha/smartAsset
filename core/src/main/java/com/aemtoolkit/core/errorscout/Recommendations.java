package com.aemtoolkit.core.errorscout;

import java.util.Arrays;
import java.util.List;

/** Rule-based recommendations per error category. Always available, no external calls. */
public final class Recommendations {

    private Recommendations() {
    }

    public static List<String> forCategory(String category) {
        if (category == null) {
            return generic();
        }
        switch (category) {
            case "NULL_POINTER":
                return Arrays.asList(
                        "Add null checks before accessing object properties",
                        "Review the code path leading to this error",
                        "Consider using Optional<T> for nullable values");
            case "MEMORY":
                return Arrays.asList(
                        "Look for unbounded queries, large result sets or caches that grow without limit",
                        "Check custom code for memory leaks (unclosed ResourceResolvers, static collections)",
                        "On self-hosted AEM increase the heap (-Xmx); on AEM as a Cloud Service reduce the load instead");
            case "TIMEOUT":
                return Arrays.asList(
                        "Increase the relevant timeout configuration if the operation is legitimately slow",
                        "Review network connectivity and latency to the remote system",
                        "Optimize slow operations causing the timeout");
            case "CONNECTION":
                return Arrays.asList(
                        "Verify network connectivity, firewall rules and (on Cloud Service) egress configuration",
                        "Check connection pool configuration",
                        "Review service endpoint availability");
            case "SECURITY":
                return Arrays.asList(
                        "Verify user permissions and ACLs",
                        "Check authentication token validity",
                        "Review security configuration");
            case "DATABASE":
                return Arrays.asList(
                        "Check Oak queries for missing indexes (look for traversal warnings)",
                        "Review repository consistency and recent content changes",
                        "Verify any external database connectivity and credentials");
            case "FILE_SYSTEM":
                return Arrays.asList(
                        "Verify the referenced path or resource exists and is readable by the service user",
                        "Check service-user ACLs on the path",
                        "Check for permission or disk-space problems");
            case "PARSING":
                return Arrays.asList(
                        "Validate the input (XML/JSON) at its source",
                        "Check character encoding and unexpected content",
                        "Handle malformed input defensively in custom code");
            case "AEM_SERVLET":
                return Arrays.asList(
                        "Check the servlet / Sling script resolution for this resource type",
                        "Review request parameters and selectors being passed",
                        "Inspect the full stack trace for the failing component script");
            case "WORKFLOW":
                return Arrays.asList(
                        "Check the failed workflow instance in the Workflow console and retry or terminate it",
                        "Review custom workflow process steps for unhandled exceptions",
                        "Verify the workflow service user's permissions");
            case "REPLICATION":
                return Arrays.asList(
                        "Check the publish / distribution queues for blocked items",
                        "Verify the content being published exists and is valid",
                        "Review replication agent or distribution configuration");
            case "OSGI":
                return Arrays.asList(
                        "Check OSGi bundle dependencies",
                        "Verify the bundle is in Active state",
                        "Review OSGi configuration");
            default:
                return generic();
        }
    }

    private static List<String> generic() {
        return Arrays.asList(
                "Review the stack trace in the log for the root cause",
                "Check the AEM documentation for this error",
                "Consider enabling debug logging for the affected package");
    }
}
