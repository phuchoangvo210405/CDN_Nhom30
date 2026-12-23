package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.NodeCache;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class NodeCacheDAO {

    public void upsertStatus(int nodeId, int contentId, String cacheStatus) throws SQLException {
        String sql = "INSERT INTO node_cache (node_id, content_id, cache_status, synced_at) "
                   + "VALUES (?, ?, ?, IF(? = 'SYNCED', NOW(), NULL)) "
                   + "ON DUPLICATE KEY UPDATE "
                   + "  cache_status = VALUES(cache_status), "
                   + "  synced_at = IF(VALUES(cache_status) = 'SYNCED', NOW(), synced_at)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, nodeId);
            ps.setInt(2, contentId);
            ps.setString(3, cacheStatus);
            ps.setString(4, cacheStatus);
            ps.executeUpdate();
        }
    }

    public void markOutdatedByContent(int contentId) throws SQLException {
        String sql = "UPDATE node_cache SET cache_status = 'OUTDATED' WHERE content_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, contentId);
            ps.executeUpdate();
        }
    }

    public List<NodeCache> findByContentId(int contentId) throws SQLException {
        String sql = "SELECT nc.node_id, n.node_name, nc.content_id, nc.cache_status, nc.synced_at "
                   + "FROM node_cache nc "
                   + "JOIN nodes n ON nc.node_id = n.node_id "
                   + "WHERE nc.content_id = ? "
                   + "ORDER BY nc.node_id ASC";
        List<NodeCache> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, contentId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    NodeCache nc = new NodeCache();
                    nc.setNodeId(rs.getInt("node_id"));
                    nc.setNodeName(rs.getString("node_name"));
                    nc.setContentId(rs.getInt("content_id"));
                    nc.setCacheStatus(rs.getString("cache_status"));
                    nc.setSyncedAt(rs.getTimestamp("synced_at"));
                    list.add(nc);
                }
            }
        }
        return list;
    }
}
