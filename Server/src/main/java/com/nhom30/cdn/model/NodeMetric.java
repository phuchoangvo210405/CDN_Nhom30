package com.nhom30.cdn.model;

import java.sql.Timestamp;

public class NodeMetric {
    private long metricId;
    private int nodeId;
    private double cpuUsage;
    private double ramUsage;
    private double bandwidthMbps;
    private int latencyMs;
    private Timestamp recordedAt;

    public NodeMetric() {
    }

    public NodeMetric(int nodeId, double cpuUsage, double ramUsage, double bandwidthMbps, int latencyMs) {
        this.nodeId = nodeId;
        this.cpuUsage = cpuUsage;
        this.ramUsage = ramUsage;
        this.bandwidthMbps = bandwidthMbps;
        this.latencyMs = latencyMs;
    }

    public long getMetricId() { return metricId; }
    public void setMetricId(long metricId) { this.metricId = metricId; }
    public int getNodeId() { return nodeId; }
    public void setNodeId(int nodeId) { this.nodeId = nodeId; }
    public double getCpuUsage() { return cpuUsage; }
    public void setCpuUsage(double cpuUsage) { this.cpuUsage = cpuUsage; }
    public double getRamUsage() { return ramUsage; }
    public void setRamUsage(double ramUsage) { this.ramUsage = ramUsage; }
    public double getBandwidthMbps() { return bandwidthMbps; }
    public void setBandwidthMbps(double bandwidthMbps) { this.bandwidthMbps = bandwidthMbps; }
    public int getLatencyMs() { return latencyMs; }
    public void setLatencyMs(int latencyMs) { this.latencyMs = latencyMs; }
    public Timestamp getRecordedAt() { return recordedAt; }
    public void setRecordedAt(Timestamp recordedAt) { this.recordedAt = recordedAt; }
}
