package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.Alert;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class AlertDAO {

    public long insert(int nodeId, String severity, String message) throws SQLException {
        String sql = "INSERT INTO alerts (node_id, severity, message, is_resolved) VALUES (?, ?, ?, 0)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, nodeId);
            ps.setString(2, severity);
            ps.setString(3, message);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        return -1L;
    }

    public List<Alert> findRecent(int limit) throws SQLException {
        String sql = "SELECT a.alert_id, a.node_id, n.node_name, a.severity, a.message, a.is_resolved, a.created_at "
                   + "FROM alerts a "
                   + "JOIN nodes n ON a.node_id = n.node_id "
                   + "ORDER BY a.created_at DESC, a.alert_id DESC LIMIT ?";
        List<Alert> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Alert a = new Alert();
                    a.setAlertId(rs.getLong("alert_id"));
                    a.setNodeId(rs.getInt("node_id"));
                    a.setNodeName(rs.getString("node_name"));
                    a.setSeverity(rs.getString("severity"));
                    a.setMessage(rs.getString("message"));
                    a.setResolved(rs.getBoolean("is_resolved"));
                    a.setCreatedAt(rs.getTimestamp("created_at"));
                    list.add(a);
                }
            }
        }
        return list;
    }

    public boolean resolve(long alertId) throws SQLException {
        String sql = "UPDATE alerts SET is_resolved = 1 WHERE alert_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, alertId);
            return ps.executeUpdate() > 0;
        }
    }
}
