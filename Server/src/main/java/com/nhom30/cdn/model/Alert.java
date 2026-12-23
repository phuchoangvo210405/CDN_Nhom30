package com.nhom30.cdn.model;

import java.sql.Timestamp;

public class Alert {
    private long alertId;
    private int nodeId;
    private String nodeName;
    private String severity;
    private String message;
    private boolean resolved;
    private Timestamp createdAt;

    public Alert() {
    }

    public long getAlertId() { return alertId; }
    public void setAlertId(long alertId) { this.alertId = alertId; }
    public int getNodeId() { return nodeId; }
    public void setNodeId(int nodeId) { this.nodeId = nodeId; }
    public String getNodeName() { return nodeName; }
    public void setNodeName(String nodeName) { this.nodeName = nodeName; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public boolean isResolved() { return resolved; }
    public void setResolved(boolean resolved) { this.resolved = resolved; }
    public Timestamp getCreatedAt() { return createdAt; }
    public void setCreatedAt(Timestamp createdAt) { this.createdAt = createdAt; }
}
