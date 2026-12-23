package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.User;
import com.nhom30.cdn.util.HashUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class UserDAO {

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
            }
        }
        return null;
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
