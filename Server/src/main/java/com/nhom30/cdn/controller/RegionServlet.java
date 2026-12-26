package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.RegionDAO;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * REST API lấy danh sách khu vực địa lý (regions) cho form Thêm Edge Node và bộ lọc Dashboard.
 * Endpoint: GET /api/regions
 */
@WebServlet("/api/regions")
public class RegionServlet extends HttpServlet {

    private final RegionDAO regionDAO = new RegionDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            JsonUtil.sendOk(resp, regionDAO.findAll());
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "Lỗi tải danh sách khu vực: " + e.getMessage());
        }
    }
}
