package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.AlertDAO;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * API danh sách cảnh báo và đánh dấu đã xử lý cảnh báo.
 * Endpoints: GET /api/alerts | POST /api/alerts/resolve
 */
@WebServlet("/api/alerts/*")
public class AlertServlet extends HttpServlet {

    private final AlertDAO alertDAO = new AlertDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            int limit = 50;
            String limitParam = req.getParameter("limit");
            if (limitParam != null && !limitParam.isBlank()) {
                limit = Math.min(200, Math.max(1, Integer.parseInt(limitParam.trim())));
            }
            JsonUtil.sendOk(resp, alertDAO.findRecent(limit));
        } catch (NumberFormatException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tham số limit không hợp lệ");
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi tải cảnh báo: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!"/resolve".equals(req.getPathInfo())) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
            return;
        }
        try {
            ResolveRequest body = JsonUtil.readBody(req, ResolveRequest.class);
            if (body == null || body.alertId <= 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu alertId");
                return;
            }
            boolean ok = alertDAO.resolve(body.alertId);
            if (ok) {
                JsonUtil.sendMessage(resp, HttpServletResponse.SC_OK, true, "Đã xử lý cảnh báo");
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy cảnh báo");
            }
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi cập nhật cảnh báo: " + e.getMessage());
        }
    }

    private static class ResolveRequest {
        long alertId;
    }
}
