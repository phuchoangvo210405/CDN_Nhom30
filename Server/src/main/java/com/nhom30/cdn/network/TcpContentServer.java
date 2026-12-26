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
     * Nén GZIP 1 lần duy nhất rồi đẩy song song tới tất cả node để tiết kiệm CPU.
     */
    public void distributeContentAsync(Content content, Path originFile, List<CdnNode> targetNodes) {
        distributionPool.submit(() -> {
            byte[] gzipBytes;
            try {
                gzipBytes = compressFileToGzip(originFile);
            } catch (IOException e) {
                System.err.println("[TCP] Lỗi nén GZIP file " + content.getFileName() + ": " + e.getMessage());
                for (CdnNode node : targetNodes) {
                    updateAndBroadcastStatus(node.getNodeId(), content, "FAILED");
                }
                return;
            }
            for (CdnNode node : targetNodes) {
                distributionPool.submit(() -> pushToNode(node, content, gzipBytes));
            }
        });
    }

    private void pushToNode(CdnNode node, Content content, byte[] gzipBytes) {
        Socket socket = connectedNodes.get(node.getNodeId());
        if (socket == null || socket.isClosed() || !socket.isConnected()) {
            updateAndBroadcastStatus(node.getNodeId(), content, "FAILED");
            return;
        }

        // Đồng bộ theo từng socket để không ghi chồng byte khi đẩy 2 file cùng lúc
        synchronized (socket) {
            try {
                Map<String, Object> header = new LinkedHashMap<>();
                header.put("contentId", content.getContentId());
                header.put("fileName", content.getFileName());
                header.put("checksumSha256", content.getChecksumSha256());
                header.put("isDynamic", content.isDynamic());
                header.put("ttlSeconds", content.getTtlSeconds());
                header.put("version", content.getVersion());
                header.put("compressedLength", gzipBytes.length);

                DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
                dos.write((JsonUtil.toJson(header) + "\n").getBytes(StandardCharsets.UTF_8));
                dos.write(gzipBytes);
                dos.flush();

                // Đọc phản hồi ACK từ EdgeNode: "ACK <contentId> SYNCED" hoặc "ACK <contentId> FAILED"
                String ack = readLineUtf8(socket.getInputStream());
                String status = (ack != null && ack.contains("SYNCED")) ? "SYNCED" : "FAILED";
                updateAndBroadcastStatus(node.getNodeId(), content, status);
            } catch (Exception e) {
                System.err.println("[TCP] Lỗi đẩy file tới Node #" + node.getNodeId() + ": " + e.getMessage());
                connectedNodes.remove(node.getNodeId());
                updateAndBroadcastStatus(node.getNodeId(), content, "FAILED");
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

    private void updateAndBroadcastStatus(int nodeId, Content content, String status) {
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
