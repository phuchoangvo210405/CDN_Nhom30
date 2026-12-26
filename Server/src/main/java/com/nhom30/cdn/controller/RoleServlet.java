package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.RoleDAO;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * REST API lấy danh sách vai trò phân quyền (ADMIN, OPERATOR, VIEWER) cho form Tạo tài khoản.
 * Endpoint: GET /api/roles
 */
@WebServlet("/api/roles")
public class RoleServlet extends HttpServlet {

    private final RoleDAO roleDAO = new RoleDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            JsonUtil.sendOk(resp, roleDAO.findAll());
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Lỗi tải danh sách vai trò: " + e.getMessage());
        }
    }
}
