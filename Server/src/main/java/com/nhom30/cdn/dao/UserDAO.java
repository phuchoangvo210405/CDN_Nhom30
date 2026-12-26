package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.User;
import com.nhom30.cdn.util.HashUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class UserDAO {

    public List<User> findAll() throws SQLException {
        String sql = "SELECT u.user_id, u.username, u.password_hash, u.full_name, u.role_id, r.role_name, u.created_at "
                   + "FROM users u "
                   + "JOIN roles r ON u.role_id = r.role_id "
                   + "ORDER BY u.user_id ASC";
        List<User> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                list.add(mapUser(rs));
            }
        }
        return list;
    }

    public User findById(int userId) throws SQLException {
        String sql = "SELECT u.user_id, u.username, u.password_hash, u.full_name, u.role_id, r.role_name, u.created_at "
                   + "FROM users u "
                   + "JOIN roles r ON u.role_id = r.role_id "
                   + "WHERE u.user_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapUser(rs);
                }
            }
        }
        return null;
    }

    public User findByUsername(String username) throws SQLException {
        String sql = "SELECT u.user_id, u.username, u.password_hash, u.full_name, u.role_id, r.role_name, u.created_at "
                   + "FROM users u "
                   + "JOIN roles r ON u.role_id = r.role_id "
                   + "WHERE u.username = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapUser(rs);
                }
            }
        }
        return null;
    }

    public Integer findRoleIdByName(String roleName) throws SQLException {
        String sql = "SELECT role_id FROM roles WHERE UPPER(role_name) = UPPER(?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, roleName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt("role_id");
                }
            }
        }
        return null;
    }

    public int insert(User user) throws SQLException {
        String sql = "INSERT INTO users (username, password_hash, full_name, role_id) VALUES (?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, user.getUsername());
            ps.setString(2, user.getPasswordHash());
            ps.setString(3, user.getFullName());
            ps.setInt(4, user.getRoleId());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    int id = keys.getInt(1);
                    user.setUserId(id);
                    return id;
                }
            }
        }
        return -1;
    }

    public boolean delete(int userId) throws SQLException {
        String sql = "DELETE FROM users WHERE user_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, userId);
            return ps.executeUpdate() > 0;
        }
    }

    private User mapUser(ResultSet rs) throws SQLException {
        User u = new User();
        u.setUserId(rs.getInt("user_id"));
        u.setUsername(rs.getString("username"));
        u.setPasswordHash(rs.getString("password_hash"));
        u.setFullName(rs.getString("full_name"));
        u.setRoleId(rs.getInt("role_id"));
        u.setRoleName(rs.getString("role_name"));
        u.setCreatedAt(rs.getTimestamp("created_at"));
        return u;
    }

    /**
     * Chuyển đổi các mật khẩu khởi tạo dạng 'INIT:<plain>' từ file QuanLyCDN.sql
     * sang mã băm BCrypt thật trong CSDL ngay khi Server khởi động lần đầu.
     */
    public int migrateInitPasswords() throws SQLException {
        String selectSql = "SELECT user_id, password_hash FROM users WHERE password_hash LIKE 'INIT:%'";
        String updateSql = "UPDATE users SET password_hash = ? WHERE user_id = ?";

        List<Object[]> pending = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(selectSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                int userId = rs.getInt("user_id");
                String raw = rs.getString("password_hash").substring("INIT:".length());
                pending.add(new Object[]{userId, HashUtil.hashPassword(raw)});
            }
        }

        if (pending.isEmpty()) {
            return 0;
        }

        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(updateSql)) {
            for (Object[] item : pending) {
                ps.setString(1, (String) item[1]);
                ps.setInt(2, (Integer) item[0]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return pending.size();
    }
}
