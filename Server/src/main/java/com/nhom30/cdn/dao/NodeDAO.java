package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.CdnNode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class NodeDAO {

    public List<CdnNode> findAllWithLatestMetric() throws SQLException {
        String sql = "SELECT n.node_id, n.node_name, n.ip_address, n.port, n.region_id, "
                   + "       r.region_code, r.region_name, n.status, n.last_heartbeat, n.created_at, "
                   + "       m.cpu_usage, m.ram_usage, m.bandwidth_mbps, m.latency_ms "
                   + "FROM nodes n "
                   + "JOIN regions r ON n.region_id = r.region_id "
                   + "LEFT JOIN metrics m ON m.metric_id = ("
                   + "    SELECT m2.metric_id FROM metrics m2 "
                   + "    WHERE m2.node_id = n.node_id "
                   + "    ORDER BY m2.recorded_at DESC, m2.metric_id DESC LIMIT 1"
                   + ") "
                   + "ORDER BY n.node_id ASC";

        List<CdnNode> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapNode(rs, true));
            }
        }
        return list;
    }

    public CdnNode findById(int nodeId) throws SQLException {
        String sql = "SELECT n.node_id, n.node_name, n.ip_address, n.port, n.region_id, "
                   + "       r.region_code, r.region_name, n.status, n.last_heartbeat, n.created_at "
                   + "FROM nodes n "
                   + "JOIN regions r ON n.region_id = r.region_id "
                   + "WHERE n.node_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapNode(rs, false);
                }
            }
        }
        return null;
    }

    public List<CdnNode> findOnlineNodes() throws SQLException {
        String sql = "SELECT n.node_id, n.node_name, n.ip_address, n.port, n.region_id, "
                   + "       r.region_code, r.region_name, n.status, n.last_heartbeat, n.created_at "
                   + "FROM nodes n "
                   + "JOIN regions r ON n.region_id = r.region_id "
                   + "WHERE n.status = 'ONLINE' "
                   + "ORDER BY n.node_id ASC";
        List<CdnNode> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapNode(rs, false));
            }
        }
        return list;
    }

    public int insert(CdnNode node) throws SQLException {
        String sql = "INSERT INTO nodes (node_name, ip_address, port, region_id, status) VALUES (?, ?, ?, ?, 'OFFLINE')";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, node.getNodeName());
            ps.setString(2, node.getIpAddress());
            ps.setInt(3, node.getPort());
            ps.setInt(4, node.getRegionId());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    int id = keys.getInt(1);
                    node.setNodeId(id);
                    return id;
                }
            }
        }
        return -1;
    }

    public boolean delete(int nodeId) throws SQLException {
        String sql = "DELETE FROM nodes WHERE node_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            return ps.executeUpdate() > 0;
        }
    }

    public void updateHeartbeat(int nodeId) throws SQLException {
        String sql = "UPDATE nodes SET status = 'ONLINE', last_heartbeat = NOW() WHERE node_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            ps.executeUpdate();
        }
    }

    public void updateHeartbeat(int nodeId, String ipAddress) throws SQLException {
        String sql = "UPDATE nodes SET status = 'ONLINE', ip_address = ?, last_heartbeat = NOW() WHERE node_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ipAddress);
            ps.setInt(2, nodeId);
            ps.executeUpdate();
        } catch (SQLException e) {
            // Nếu trùng cặp unique (ip_address, port) với node khác, vẫn cập nhật heartbeat bình thường
            updateHeartbeat(nodeId);
        }
    }

    public void updateStatus(int nodeId, String status) throws SQLException {
        String sql = "UPDATE nodes SET status = ? WHERE node_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setInt(2, nodeId);
            ps.executeUpdate();
        }
    }

    public List<CdnNode> findTimedOutOnlineNodes(int timeoutSeconds) throws SQLException {
        String sql = "SELECT n.node_id, n.node_name, n.ip_address, n.port, n.region_id, "
                   + "       r.region_code, r.region_name, n.status, n.last_heartbeat, n.created_at "
                   + "FROM nodes n "
                   + "JOIN regions r ON n.region_id = r.region_id "
                   + "WHERE n.status = 'ONLINE' "
                   + "  AND (n.last_heartbeat IS NULL OR n.last_heartbeat < (NOW() - INTERVAL ? SECOND))";
        List<CdnNode> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, timeoutSeconds);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapNode(rs, false));
                }
            }
        }
        return list;
    }

    private CdnNode mapNode(ResultSet rs, boolean includeMetrics) throws SQLException {
        CdnNode n = new CdnNode();
        n.setNodeId(rs.getInt("node_id"));
        n.setNodeName(rs.getString("node_name"));
        n.setIpAddress(rs.getString("ip_address"));
        n.setPort(rs.getInt("port"));
        n.setRegionId(rs.getInt("region_id"));
        n.setRegionCode(rs.getString("region_code"));
        n.setRegionName(rs.getString("region_name"));
        n.setStatus(rs.getString("status"));
        n.setLastHeartbeat(rs.getTimestamp("last_heartbeat"));
        n.setCreatedAt(rs.getTimestamp("created_at"));
        if (includeMetrics) {
            Object cpu = rs.getObject("cpu_usage");
            if (cpu != null) {
                n.setCpuUsage(rs.getDouble("cpu_usage"));
                n.setRamUsage(rs.getDouble("ram_usage"));
                n.setBandwidthMbps(rs.getDouble("bandwidth_mbps"));
                n.setLatencyMs(rs.getInt("latency_ms"));
            }
        }
        return n;
    }
}
