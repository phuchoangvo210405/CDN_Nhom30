package com.nhom30.cdn.controller;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.dao.ContentDAO;
import com.nhom30.cdn.dao.NodeCacheDAO;
import com.nhom30.cdn.dao.NodeDAO;
import com.nhom30.cdn.model.CdnNode;
import com.nhom30.cdn.model.Content;
import com.nhom30.cdn.network.TcpContentServer;
import com.nhom30.cdn.util.HashUtil;
import com.nhom30.cdn.util.JsonUtil;
import com.nhom30.cdn.websocket.CdnWebSocketEndpoint;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Origin Server API: Upload file, tính SHA-256, quản lý version/TTL, xóa và kích hoạt phân phối TCP.
 * Endpoints:
 *   GET    /api/contents
 *   POST   /api/contents/upload      (multipart/form-data)
 *   POST   /api/contents/distribute  (JSON: {"contentId": 1})
 *   DELETE /api/contents?id=X        (hoặc DELETE /api/contents/X)
 */
@WebServlet("/api/contents/*")
@MultipartConfig(
        fileSizeThreshold = 1024 * 1024,      // 1 MB
        maxFileSize = 50 * 1024 * 1024,       // 50 MB
        maxRequestSize = 55 * 1024 * 1024     // 55 MB
)
public class ContentServlet extends HttpServlet {

    private final ContentDAO contentDAO = new ContentDAO();
    private final NodeDAO nodeDAO = new NodeDAO();
    private final NodeCacheDAO nodeCacheDAO = new NodeCacheDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            List<Content> contents = contentDAO.findAll();
            List<Map<String, Object>> result = new ArrayList<>();
            for (Content c : contents) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("content", c);
                item.put("cacheStatuses", nodeCacheDAO.findByContentId(c.getContentId()));
                result.add(item);
            }
            JsonUtil.sendOk(resp, result);
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi tải danh sách nội dung: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String pathInfo = req.getPathInfo();
        if ("/upload".equals(pathInfo)) {
            handleUpload(req, resp);
        } else if ("/distribute".equals(pathInfo)) {
            handleDistribute(req, resp);
        } else {
            JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Endpoint không tồn tại");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            String idParam = req.getParameter("id");
            if ((idParam == null || idParam.isBlank()) && req.getPathInfo() != null && req.getPathInfo().length() > 1) {
                idParam = req.getPathInfo().substring(1);
            }
            if (idParam == null || idParam.isBlank()) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu tham số id");
                return;
            }

            int contentId = Integer.parseInt(idParam.trim());
            Content existing = contentDAO.findById(contentId);
            if (existing == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy nội dung");
                return;
            }

            boolean deleted = contentDAO.delete(contentId);
            if (!deleted) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy nội dung");
                return;
            }

            // Xóa file vật lý trên Origin Storage (nếu còn tồn tại)
            if (existing.getStoredPath() != null && !existing.getStoredPath().isBlank()) {
                try {
                    Files.deleteIfExists(Paths.get(existing.getStoredPath()));
                } catch (IOException ioEx) {
                    System.err.println("[ContentServlet] Không xóa được file vật lý: " + ioEx.getMessage());
                }
            }

            // Gửi lệnh Cache Purge / Invalidate qua TCP tới tất cả Edge Node đang kết nối
            TcpContentServer tcpServer = TcpContentServer.getInstance();
            if (tcpServer != null) {
                tcpServer.purgeContentAsync(contentId, existing.getFileName());
            }

            Map<String, Object> wsData = new LinkedHashMap<>();
            wsData.put("contentId", contentId);
            wsData.put("fileName", existing.getFileName());
            CdnWebSocketEndpoint.broadcast("CONTENT_DELETED", wsData);

            JsonUtil.sendMessage(resp, HttpServletResponse.SC_OK, true, "Đã xóa nội dung khỏi Origin Server và gửi lệnh Purge tới các Edge Node");
        } catch (NumberFormatException e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tham số id không hợp lệ");
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi xóa nội dung: " + e.getMessage());
        }
    }

    private void handleUpload(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            Part filePart = req.getPart("file");
            if (filePart == null || filePart.getSize() == 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Vui lòng chọn file để upload");
                return;
            }

            // Chặn path traversal bằng cách chỉ lấy tên file cuối cùng
            String submitted = filePart.getSubmittedFileName();
            if (submitted == null || submitted.isBlank()) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Tên file không hợp lệ");
                return;
            }
            String safeFileName = Paths.get(submitted).getFileName().toString();

            boolean isDynamic = Boolean.parseBoolean(req.getParameter("isDynamic"));
            int ttlSeconds = 300;
            try {
                if (req.getParameter("ttlSeconds") != null) {
                    ttlSeconds = Math.max(5, Integer.parseInt(req.getParameter("ttlSeconds")));
                }
            } catch (NumberFormatException ignored) {
            }

            Path storageDir = Paths.get(DBConnection.getProperty("origin.storage.dir", "origin_storage")).toAbsolutePath();
            Files.createDirectories(storageDir);
            Path targetFile = storageDir.resolve(safeFileName);

            try (InputStream is = filePart.getInputStream()) {
                Files.copy(is, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }

            String sha256 = HashUtil.sha256(targetFile);
            String contentType = filePart.getContentType() != null ? filePart.getContentType() : "application/octet-stream";

            Content content = new Content();
            content.setFileName(safeFileName);
            content.setStoredPath(targetFile.toString());
            content.setContentType(contentType);
            content.setFileSize(Files.size(targetFile));
            content.setChecksumSha256(sha256);
            content.setDynamic(isDynamic);
            content.setTtlSeconds(ttlSeconds);

            Content saved = contentDAO.upsert(content);
            if (saved.getVersion() > 1) {
                // Nếu upload phiên bản mới -> đánh dấu cache cũ ở các node là OUTDATED
                nodeCacheDAO.markOutdatedByContent(saved.getContentId());
            }

            JsonUtil.sendOk(resp, saved);
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi upload file: " + e.getMessage());
        }
    }

    private void handleDistribute(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            DistributeRequest body = JsonUtil.readBody(req, DistributeRequest.class);
            if (body == null || body.contentId <= 0) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Thiếu contentId");
                return;
            }

            Content content = contentDAO.findById(body.contentId);
            if (content == null) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "Không tìm thấy nội dung");
                return;
            }

            Path originFile = Paths.get(content.getStoredPath());
            if (!Files.exists(originFile)) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_NOT_FOUND, "File gốc không tồn tại trên Origin Server");
                return;
            }

            List<CdnNode> onlineNodes = nodeDAO.findOnlineNodes();
            if (onlineNodes.isEmpty()) {
                JsonUtil.sendError(resp, HttpServletResponse.SC_BAD_REQUEST, "Hiện không có Edge Node nào đang ONLINE");
                return;
            }

            for (CdnNode node : onlineNodes) {
                nodeCacheDAO.upsertStatus(node.getNodeId(), content.getContentId(), "PENDING");
            }

            TcpContentServer tcpServer = TcpContentServer.getInstance();
            if (tcpServer != null) {
                tcpServer.distributeContentAsync(content, originFile, onlineNodes);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("contentId", content.getContentId());
            result.put("fileName", content.getFileName());
            result.put("targetNodeCount", onlineNodes.size());
            JsonUtil.sendOk(resp, result);
        } catch (Exception e) {
            JsonUtil.sendError(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Lỗi phân phối nội dung: " + e.getMessage());
        }
    }

    private static class DistributeRequest {
        int contentId;
    }
}
