package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.Content;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class ContentDAO {

    public List<Content> findAll() throws SQLException {
        String sql = "SELECT content_id, file_name, stored_path, content_type, file_size, "
                   + "       checksum_sha256, is_dynamic, ttl_seconds, version, updated_at "
                   + "FROM contents ORDER BY updated_at DESC";
        List<Content> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapContent(rs));
            }
        }
        return list;
    }

    public Content findById(int contentId) throws SQLException {
        String sql = "SELECT content_id, file_name, stored_path, content_type, file_size, "
                   + "       checksum_sha256, is_dynamic, ttl_seconds, version, updated_at "
                   + "FROM contents WHERE content_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, contentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapContent(rs);
                }
            }
        }
        return null;
    }

    public Content findByFileName(String fileName) throws SQLException {
        String sql = "SELECT content_id, file_name, stored_path, content_type, file_size, "
                   + "       checksum_sha256, is_dynamic, ttl_seconds, version, updated_at "
                   + "FROM contents WHERE file_name = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, fileName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapContent(rs);
                }
            }
        }
        return null;
    }

    /**
     * Lưu nội dung mới hoặc tăng version nếu trùng tên file (phục vụ cập nhật nội dung động).
     */
    public Content upsert(Content content) throws SQLException {
        Content existing = findByFileName(content.getFileName());
        if (existing != null) {
            int nextVersion = existing.getVersion() + 1;
            String updateSql = "UPDATE contents SET stored_path = ?, content_type = ?, file_size = ?, "
                             + "checksum_sha256 = ?, is_dynamic = ?, ttl_seconds = ?, version = ? "
                             + "WHERE content_id = ?";
            try (Connection conn = DBConnection.getConnection();
                 PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, content.getStoredPath());
                ps.setString(2, content.getContentType());
                ps.setLong(3, content.getFileSize());
                ps.setString(4, content.getChecksumSha256());
                ps.setBoolean(5, content.isDynamic());
                ps.setInt(6, content.getTtlSeconds());
                ps.setInt(7, nextVersion);
                ps.setInt(8, existing.getContentId());
                ps.executeUpdate();
            }
            content.setContentId(existing.getContentId());
            content.setVersion(nextVersion);
            return content;
        }

        String insertSql = "INSERT INTO contents (file_name, stored_path, content_type, file_size, "
                         + "checksum_sha256, is_dynamic, ttl_seconds, version) "
                         + "VALUES (?, ?, ?, ?, ?, ?, ?, 1)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, content.getFileName());
            ps.setString(2, content.getStoredPath());
            ps.setString(3, content.getContentType());
            ps.setLong(4, content.getFileSize());
            ps.setString(5, content.getChecksumSha256());
            ps.setBoolean(6, content.isDynamic());
            ps.setInt(7, content.getTtlSeconds());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    content.setContentId(keys.getInt(1));
                }
            }
            content.setVersion(1);
        }
        return content;
    }

    public boolean delete(int contentId) throws SQLException {
        String sql = "DELETE FROM contents WHERE content_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, contentId);
            return ps.executeUpdate() > 0;
        }
    }

    private Content mapContent(ResultSet rs) throws SQLException {
        Content c = new Content();
        c.setContentId(rs.getInt("content_id"));
        c.setFileName(rs.getString("file_name"));
        c.setStoredPath(rs.getString("stored_path"));
        c.setContentType(rs.getString("content_type"));
        c.setFileSize(rs.getLong("file_size"));
        c.setChecksumSha256(rs.getString("checksum_sha256"));
        c.setDynamic(rs.getBoolean("is_dynamic"));
        c.setTtlSeconds(rs.getInt("ttl_seconds"));
        c.setVersion(rs.getInt("version"));
        c.setUpdatedAt(rs.getTimestamp("updated_at"));
        return c;
    }
}
