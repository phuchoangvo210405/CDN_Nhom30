package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.AccessLogDAO;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * API thống kê & phân tích lưu lượng truy cập (Cache HIT/MISS, Latency, Top Content).
 * Endpoint: GET /api/reports/summary
 */
@WebServlet("/api/reports/*")
public class ReportServlet extends HttpServlet {

    private final AccessLogDAO accessLogDAO = new AccessLogDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String pathInfo = req.getPathInfo();
        if (pathInfo == null || "/".equals(pathInfo) || "/summary".equals(pathInfo)) {
            try {
                JsonUtil.sendOk(resp, accessLogDAO.getSummaryReport());
            } catch (Exception e) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi tải báo cáo: " + e.getMessage());
            }
            return;
        }
        JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
    }
}
