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

import java.io.IOException;

/**
 * REST API quản lý tài khoản & phân quyền (chỉ dành cho ADMIN, đã chặn qua AuthFilter).
 * Endpoints:
 *   GET    /api/users
 *   POST   /api/users        (JSON: {"username", "password", "fullName", "roleId" hoặc "role"})
 *   DELETE /api/users?id=X
 */
@WebServlet("/api/users")
public class UserServlet extends HttpServlet {

    private final UserDAO userDAO = new UserDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            JsonUtil.sendOk(resp, userDAO.findAll());
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Lỗi tải danh sách tài khoản: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            CreateUserRequest body = JsonUtil.readBody(req, CreateUserRequest.class);
            if (body == null || isBlank(body.username) || isBlank(body.password) || isBlank(body.fullName)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Vui lòng nhập đầy đủ username, password và fullName");
                return;
            }

            String username = body.username.trim();
            if (username.length() < 3 || username.length() > 50) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Tên đăng nhập phải từ 3 đến 50 ký tự");
                return;
            }
            if (body.password.length() < 4) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Mật khẩu phải có ít nhất 4 ký tự");
                return;
            }

            if (userDAO.findByUsername(username) != null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT,
                        "Tên đăng nhập đã tồn tại");
                return;
            }

            Integer roleId = body.roleId;
            if (roleId == null || roleId <= 0) {
                String roleName = !isBlank(body.role) ? body.role.trim() : body.roleName;
                if (!isBlank(roleName)) {
                    roleId = userDAO.findRoleIdByName(roleName.trim());
                }
            }
            if (roleId == null || roleId <= 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Vai trò (roleId / role) không hợp lệ");
                return;
            }

            User user = new User();
            user.setUsername(username);
            user.setPasswordHash(HashUtil.hashPassword(body.password));
            user.setFullName(body.fullName.trim());
            user.setRoleId(roleId);

            int newId = userDAO.insert(user);
            JsonUtil.sendOk(resp, userDAO.findById(newId));
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Lỗi tạo tài khoản: " + e.getMessage());
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String idParam = req.getParameter("id");
            if (isBlank(idParam)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu tham số id");
                return;
            }
            int targetId = Integer.parseInt(idParam.trim());
            User currentUser = AuthUtil.getCurrentUser(req);
            if (currentUser != null && currentUser.getUserId() == targetId) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Không thể tự xóa tài khoản đang đăng nhập");
                return;
            }

            boolean deleted = userDAO.delete(targetId);
            if (deleted) {
                JsonUtil.sendMessage(resp, HttpServletResponse.SC_OK, true, "Đã xóa tài khoản");
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy tài khoản");
            }
        } catch (NumberFormatException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tham số id không hợp lệ");
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Lỗi xóa tài khoản: " + e.getMessage());
        }
    }

    private boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static class CreateUserRequest {
        String username;
        String password;
        String fullName;
        Integer roleId;
        String role;
        String roleName;
    }
}
