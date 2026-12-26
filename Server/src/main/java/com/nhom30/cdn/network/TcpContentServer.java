package com.nhom30.cdn.network;

import com.nhom30.cdn.dao.NodeCacheDAO;
import com.nhom30.cdn.model.CdnNode;
import com.nhom30.cdn.model.Content;
import com.nhom30.cdn.util.JsonUtil;
import com.nhom30.cdn.websocket.CdnWebSocketEndpoint;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/**
 * TCP Server phân phối nội dung (nén GZIP + kiểm tra SHA-256) từ Origin xuống EdgeNode.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi. Cổng mặc định: 9002.
 */
public class TcpContentServer {

    private static volatile TcpContentServer instance;

    private final int port;
    private final NodeCacheDAO nodeCacheDAO = new NodeCacheDAO();
    private final Map<Integer, Socket> connectedNodes = new ConcurrentHashMap<>();
    private final ExecutorService distributionPool = Executors.newFixedThreadPool(8);

    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread acceptThread;

    public TcpContentServer(int port) {
        this.port = port;
        instance = this;
    }

    public static TcpContentServer getInstance() {
        return instance;
    }

    public void start() {
        if (running) {
            return;
        }
        try {
            serverSocket = new ServerSocket(port);
            running = true;
            acceptThread = new Thread(this::acceptLoop, "tcp-content-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
            System.out.println("[TCP] Content Distribution Server đang lắng nghe tại cổng " + port);
        } catch (IOException e) {
            System.err.println("[TCP] Không thể mở cổng " + port + ": " + e.getMessage());
        }
    }

    private void acceptLoop() {
        while (running && serverSocket != null && !serverSocket.isClosed()) {
            try {
                Socket client = serverSocket.accept();
                distributionPool.submit(() -> registerEdgeNode(client));
            } catch (IOException e) {
                if (running) {
                    System.err.println("[TCP] Lỗi accept kết nối: " + e.getMessage());
                }
            }
        }
    }

    private void registerEdgeNode(Socket socket) {
        try {
            socket.setSoTimeout(3000);
            String line = readLineUtf8(socket.getInputStream());
            if (line == null || line.isEmpty() || "PING".equalsIgnoreCase(line)) {
                // Kết nối probe đo độ trễ TCP (chế độ --real) -> đóng êm, không báo lỗi
                socket.close();
                return;
            }
            if (line.startsWith("REGISTER ")) {
                socket.setSoTimeout(0);
                int nodeId = Integer.parseInt(line.substring("REGISTER ".length()).trim());
                Socket old = connectedNodes.put(nodeId, socket);
                if (old != null && !old.isClosed()) {
                    old.close();
                }
                System.out.println("[TCP] EdgeNode #" + nodeId + " đã đăng ký kênh đồng bộ file.");
            } else {
                socket.close();
            }
        } catch (Exception e) {
            System.err.println("[TCP] Lỗi đăng ký EdgeNode: " + e.getMessage());
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Phân phối file bất đồng bộ tới danh sách các EdgeNode đang ONLINE.
     * Nén GZIP 1 lần duy nhất, tính tỷ lệ nén (dung lượng gốc vs sau nén) rồi đẩy song song tới tất cả node.
     */
    public void distributeContentAsync(Content content, Path originFile, List<CdnNode> targetNodes) {
        distributionPool.submit(() -> {
            long originalLength;
            byte[] gzipBytes;
            try {
                originalLength = Files.size(originFile);
                gzipBytes = compressFileToGzip(originFile);
            } catch (IOException e) {
                System.err.println("[TCP] Lỗi nén GZIP file " + content.getFileName() + ": " + e.getMessage());
                for (CdnNode node : targetNodes) {
                    updateAndBroadcastStatus(node.getNodeId(), content, "FAILED", 0L, 0L, 0.0);
                }
                return;
            }
            long compressedLength = gzipBytes.length;
            double savedPercent = originalLength > 0
                    ? Math.round((1.0 - (double) compressedLength / originalLength) * 10000.0) / 100.0
                    : 0.0;
            System.out.println("[TCP] Nén GZIP " + content.getFileName()
                    + ": gốc=" + originalLength + " bytes -> nén=" + compressedLength
                    + " bytes (tiết kiệm " + savedPercent + "%)");

            for (CdnNode node : targetNodes) {
                distributionPool.submit(() -> pushToNode(node, content, gzipBytes, originalLength, savedPercent));
            }
        });
    }

    /**
     * Gửi lệnh Cache Purge / Invalidate qua TCP tới tất cả Edge Node đang kết nối
     * khi nội dung bị xóa trên Origin Server.
     */
    public void purgeContentAsync(int contentId, String fileName) {
        for (Map.Entry<Integer, Socket> entry : connectedNodes.entrySet()) {
            int nodeId = entry.getKey();
            Socket socket = entry.getValue();
            distributionPool.submit(() -> purgeOnNode(nodeId, socket, contentId, fileName));
        }
    }

    private void purgeOnNode(int nodeId, Socket socket, int contentId, String fileName) {
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            return;
        }
        synchronized (socket) {
            try {
                Map<String, Object> header = new LinkedHashMap<>();
                header.put("action", "PURGE");
                header.put("contentId", contentId);
                header.put("fileName", fileName);
                header.put("compressedLength", 0);

                DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
                dos.write((JsonUtil.toJson(header) + "\n").getBytes(StandardCharsets.UTF_8));
                dos.flush();

                String ack = readLineUtf8(socket.getInputStream());
                String status = (ack != null && ack.contains("PURGED")) ? "PURGED" : "FAILED";
                System.out.println("[TCP] Cache Purge file " + fileName + " trên Node #" + nodeId + " -> " + status);

                Map<String, Object> wsData = new LinkedHashMap<>();
                wsData.put("nodeId", nodeId);
                wsData.put("contentId", contentId);
                wsData.put("fileName", fileName);
                wsData.put("cacheStatus", status);
                CdnWebSocketEndpoint.broadcast("SYNC_STATUS", wsData);
            } catch (Exception e) {
                System.err.println("[TCP] Lỗi gửi lệnh Purge tới Node #" + nodeId + ": " + e.getMessage());
                connectedNodes.remove(nodeId);
            }
        }
    }

    private void pushToNode(CdnNode node, Content content, byte[] gzipBytes, long originalLength, double savedPercent) {
        Socket socket = connectedNodes.get(node.getNodeId());
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            updateAndBroadcastStatus(node.getNodeId(), content, "FAILED", originalLength, gzipBytes.length, savedPercent);
            return;
        }

        // Đồng bộ theo từng socket để không ghi chồng byte khi đẩy 2 file cùng lúc
        synchronized (socket) {
            try {
                Map<String, Object> header = new LinkedHashMap<>();
                header.put("action", "SYNC");
                header.put("contentId", content.getContentId());
                header.put("fileName", content.getFileName());
                header.put("checksumSha256", content.getChecksumSha256());
                header.put("isDynamic", content.isDynamic());
                header.put("ttlSeconds", content.getTtlSeconds());
                header.put("version", content.getVersion());
                header.put("originalLength", originalLength);
                header.put("compressedLength", gzipBytes.length);
                header.put("compressionSavedPercent", savedPercent);

                DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
                dos.write((JsonUtil.toJson(header) + "\n").getBytes(StandardCharsets.UTF_8));
                dos.write(gzipBytes);
                dos.flush();

                // Đọc phản hồi ACK từ EdgeNode: "ACK <contentId> SYNCED" hoặc "ACK <contentId> FAILED"
                String ack = readLineUtf8(socket.getInputStream());
                String status = (ack != null && ack.contains("SYNCED")) ? "SYNCED" : "FAILED";
                updateAndBroadcastStatus(node.getNodeId(), content, status, originalLength, gzipBytes.length, savedPercent);
            } catch (Exception e) {
                System.err.println("[TCP] Lỗi đẩy file tới Node #" + node.getNodeId() + ": " + e.getMessage());
                connectedNodes.remove(node.getNodeId());
                updateAndBroadcastStatus(node.getNodeId(), content, "FAILED", originalLength, gzipBytes.length, savedPercent);
            }
        }
    }

    /**
     * TODO (Khôi): Nếu demo file rất lớn (video > 50MB), có thể tối ưu gửi theo chunk trực tiếp
     * thay vì gom toàn bộ vào ByteArrayOutputStream.
     */
    private byte[] compressFileToGzip(Path file) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (InputStream fis = Files.newInputStream(file);
             GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            byte[] buffer = new byte[16384];
            int len;
            while ((len = fis.read(buffer)) != -1) {
                gzip.write(buffer, 0, len);
            }
        }
        return baos.toByteArray();
    }

    private void updateAndBroadcastStatus(int nodeId, Content content, String status,
                                          long originalLength, long compressedLength, double savedPercent) {
        try {
            nodeCacheDAO.upsertStatus(nodeId, content.getContentId(), status);
        } catch (Exception e) {
            System.err.println("[TCP] Không lưu được trạng thái node_cache: " + e.getMessage());
        }
        Map<String, Object> wsData = new LinkedHashMap<>();
        wsData.put("nodeId", nodeId);
        wsData.put("contentId", content.getContentId());
        wsData.put("fileName", content.getFileName());
        wsData.put("cacheStatus", status);
        wsData.put("originalLength", originalLength);
        wsData.put("compressedLength", compressedLength);
        wsData.put("compressionSavedPercent", savedPercent);
        CdnWebSocketEndpoint.broadcast("SYNC_STATUS", wsData);
    }

    private String readLineUtf8(InputStream is) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = is.read()) != -1) {
            if (b == '\n') {
                return baos.toString(StandardCharsets.UTF_8).trim();
            }
            if (b != '\r') {
                baos.write(b);
            }
        }
        return baos.size() > 0 ? baos.toString(StandardCharsets.UTF_8).trim() : null;
    }

    public void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        for (Socket s : connectedNodes.values()) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        connectedNodes.clear();
        distributionPool.shutdownNow();
        System.out.println("[TCP] Đã dừng Content Distribution Server.");
    }
}
