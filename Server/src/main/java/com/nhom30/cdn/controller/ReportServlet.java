package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.AccessLogDAO;
import com.nhom30.cdn.dao.MetricDAO;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * API thống kê & phân tích lưu lượng truy cập (Cache HIT/MISS, Latency, Top Content,
 * lưu lượng theo khu vực và lịch sử thông số hiệu suất cho Chart.js).
 * Endpoints:
 *   GET /api/reports/summary
 *   GET /api/reports/traffic-by-region
 *   GET /api/reports/metrics?nodeId=1&limit=30
 */
@WebServlet("/api/reports/*")
public class ReportServlet extends HttpServlet {

    private final AccessLogDAO accessLogDAO = new AccessLogDAO();
    private final MetricDAO metricDAO = new MetricDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String pathInfo = req.getPathInfo();
        try {
            if (pathInfo == null || "/".equals(pathInfo) || "/summary".equals(pathInfo)) {
                JsonUtil.sendOk(resp, accessLogDAO.getSummaryReport());
                return;
            }
            if ("/traffic-by-region".equals(pathInfo)) {
                JsonUtil.sendOk(resp, accessLogDAO.getTrafficByRegion());
                return;
            }
            if ("/metrics".equals(pathInfo)) {
                String nodeIdParam = req.getParameter("nodeId");
                if (nodeIdParam == null || nodeIdParam.isBlank()) {
                    JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu tham số nodeId");
                    return;
                }
                int nodeId = Integer.parseInt(nodeIdParam.trim());
                int limit = 30;
                String limitParam = req.getParameter("limit");
                if (limitParam != null && !limitParam.isBlank()) {
                    limit = Math.min(200, Math.max(1, Integer.parseInt(limitParam.trim())));
                }
                JsonUtil.sendOk(resp, metricDAO.findChronologicalByNode(nodeId, limit));
                return;
            }
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
        } catch (NumberFormatException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tham số số không hợp lệ");
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi tải báo cáo: " + e.getMessage());
        }
    }
}
