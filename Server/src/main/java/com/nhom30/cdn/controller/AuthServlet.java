package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.UserDAO;
import com.nhom30.cdn.model.User;
import com.nhom30.cdn.util.AuthUtil;
import com.nhom30.cdn.util.HashUtil;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Xử lý đăng nhập, đăng xuất và lấy thông tin phiên hiện tại.
 * Endpoints: POST /api/auth/login | POST /api/auth/logout | GET /api/auth/me
 */
@WebServlet("/api/auth/*")
public class AuthServlet extends HttpServlet {

    private final UserDAO userDAO = new UserDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String pathInfo = req.getPathInfo();
        if ("/me".equals(pathInfo)) {
            User user = AuthUtil.getCurrentUser(req);
            if (user == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Chưa đăng nhập");
                return;
            }
            JsonUtil.sendOk(resp, toUserDto(user));
            return;
        }
        JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String pathInfo = req.getPathInfo();
        if ("/login".equals(pathInfo)) {
            handleLogin(req, resp);
        } else if ("/logout".equals(pathInfo)) {
            HttpSession session = req.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            JsonUtil.sendMessage(resp, HttpServletResponse.SC_OK, true, "Đã đăng xuất");
        } else {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
        }
    }

    private void handleLogin(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            LoginRequest body = JsonUtil.readBody(req, LoginRequest.class);
            if (body == null || body.username == null || body.password == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu tên đăng nhập hoặc mật khẩu");
                return;
            }

            User user = userDAO.findByUsername(body.username.trim());
            if (user == null || !HashUtil.verifyPassword(body.password, user.getPasswordHash())) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_UNAUTHORIZED, "Sai tài khoản hoặc mật khẩu");
                return;
            }

            AuthUtil.setCurrentUser(req, user);
            JsonUtil.sendOk(resp, toUserDto(user));
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi đăng nhập: " + e.getMessage());
        }
    }

    private Map<String, Object> toUserDto(User u) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("userId", u.getUserId());
        dto.put("username", u.getUsername());
        dto.put("fullName", u.getFullName());
        dto.put("role", u.getRoleName());
        return dto;
    }

    private static class LoginRequest {
        String username;
        String password;
    }
}
