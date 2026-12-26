package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.NodeMetric;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class MetricDAO {

    public void insert(NodeMetric metric) throws SQLException {
        String sql = "INSERT INTO metrics (node_id, cpu_usage, ram_usage, bandwidth_mbps, latency_ms) "
                   + "VALUES (?, ?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, metric.getNodeId());
            ps.setDouble(2, metric.getCpuUsage());
            ps.setDouble(3, metric.getRamUsage());
            ps.setDouble(4, metric.getBandwidthMbps());
            ps.setInt(5, metric.getLatencyMs());
            ps.executeUpdate();
        }
    }

    public List<NodeMetric> findRecentByNode(int nodeId, int limit) throws SQLException {
        String sql = "SELECT metric_id, node_id, cpu_usage, ram_usage, bandwidth_mbps, latency_ms, recorded_at "
                   + "FROM metrics WHERE node_id = ? ORDER BY recorded_at DESC, metric_id DESC LIMIT ?";
        List<NodeMetric> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapMetric(rs));
                }
            }
        }
        return list;
    }

    /**
     * Lấy N mẫu thông số gần nhất theo thứ tự thời gian tăng dần (từ cũ -> mới) để vẽ biểu đồ Chart.js.
     */
    public List<NodeMetric> findChronologicalByNode(int nodeId, int limit) throws SQLException {
        String sql = "SELECT metric_id, node_id, cpu_usage, ram_usage, bandwidth_mbps, latency_ms, recorded_at "
                   + "FROM ("
                   + "    SELECT metric_id, node_id, cpu_usage, ram_usage, bandwidth_mbps, latency_ms, recorded_at "
                   + "    FROM metrics "
                   + "    WHERE node_id = ? "
                   + "    ORDER BY recorded_at DESC, metric_id DESC "
                   + "    LIMIT ?"
                   + ") recent "
                   + "ORDER BY recorded_at ASC, metric_id ASC";
        List<NodeMetric> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapMetric(rs));
                }
            }
        }
        return list;
    }

    private NodeMetric mapMetric(ResultSet rs) throws SQLException {
        NodeMetric m = new NodeMetric();
        m.setMetricId(rs.getLong("metric_id"));
        m.setNodeId(rs.getInt("node_id"));
        m.setCpuUsage(rs.getDouble("cpu_usage"));
        m.setRamUsage(rs.getDouble("ram_usage"));
        m.setBandwidthMbps(rs.getDouble("bandwidth_mbps"));
        m.setLatencyMs(rs.getInt("latency_ms"));
        m.setRecordedAt(rs.getTimestamp("recorded_at"));
        return m;
    }
}
