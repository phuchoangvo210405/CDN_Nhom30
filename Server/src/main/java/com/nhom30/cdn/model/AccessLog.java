package com.nhom30.cdn.model;

import java.sql.Timestamp;

public class AccessLog {
    private long logId;
    private int nodeId;
    private int contentId;
    private String clientIp;
    private boolean cacheHit;
    private int responseTimeMs;
    private long bytesSent;
    private Timestamp accessedAt;

    public AccessLog() {
    }

    public long getLogId() { return logId; }
    public void setLogId(long logId) { this.logId = logId; }
    public int getNodeId() { return nodeId; }
    public void setNodeId(int nodeId) { this.nodeId = nodeId; }
    public int getContentId() { return contentId; }
    public void setContentId(int contentId) { this.contentId = contentId; }
    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }
    public boolean isCacheHit() { return cacheHit; }
    public void setCacheHit(boolean cacheHit) { this.cacheHit = cacheHit; }
    public int getResponseTimeMs() { return responseTimeMs; }
    public void setResponseTimeMs(int responseTimeMs) { this.responseTimeMs = responseTimeMs; }
    public long getBytesSent() { return bytesSent; }
    public void setBytesSent(long bytesSent) { this.bytesSent = bytesSent; }
    public Timestamp getAccessedAt() { return accessedAt; }
    public void setAccessedAt(Timestamp accessedAt) { this.accessedAt = accessedAt; }
}
