package com.nhom30.cdn.controller;

import com.nhom30.cdn.dao.NodeDAO;
import com.nhom30.cdn.model.CdnNode;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.List;

/**
 * REST API quản lý danh sách Edge Node.
 * Endpoints: GET /api/nodes | POST /api/nodes (ADMIN) | DELETE /api/nodes?id=X (ADMIN)
 */
@WebServlet("/api/nodes")
public class NodeServlet extends HttpServlet {

    private final NodeDAO nodeDAO = new NodeDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            List<CdnNode> nodes = nodeDAO.findAllWithLatestMetric();
            JsonUtil.sendOk(resp, nodes);
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi tải danh sách node: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            CdnNode node = JsonUtil.readBody(req, CdnNode.class);
            if (node == null
                    || node.getNodeName() == null || node.getNodeName().isBlank()
                    || node.getIpAddress() == null || node.getIpAddress().isBlank()
                    || node.getPort() < 1024 || node.getPort() > 65535
                    || node.getRegionId() <= 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Thông tin Edge Node không hợp lệ (cần nodeName, ipAddress, port 1024-65535, regionId)");
                return;
            }
            node.setNodeName(node.getNodeName().trim());
            node.setIpAddress(node.getIpAddress().trim());
            int id = nodeDAO.insert(node);
            JsonUtil.sendOk(resp, nodeDAO.findById(id));
        } catch (SQLIntegrityConstraintViolationException e) {
            if (e.getErrorCode() == 1062) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_CONFLICT,
                        "Endpoint IP:Port đã tồn tại trên một Edge Node khác");
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST,
                        "Khu vực (regionId) không tồn tại");
            }
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi thêm node: " + e.getMessage());
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String idParam = req.getParameter("id");
            if (idParam == null || idParam.isBlank()) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu tham số id");
                return;
            }
            boolean deleted = nodeDAO.delete(Integer.parseInt(idParam.trim()));
            if (deleted) {
                JsonUtil.sendMessage(resp, HttpServletResponse.SC_OK, true, "Đã xóa Edge Node");
            } else {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy Edge Node");
            }
        } catch (NumberFormatException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tham số id không hợp lệ");
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi xóa node: " + e.getMessage());
        }
    }
}
