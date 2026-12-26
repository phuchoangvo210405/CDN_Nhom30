package com.nhom30.cdn.network;

import com.nhom30.cdn.dao.AccessLogDAO;
import com.nhom30.cdn.dao.AlertDAO;
import com.nhom30.cdn.dao.MetricDAO;
import com.nhom30.cdn.dao.NodeDAO;
import com.nhom30.cdn.model.AccessLog;
import com.nhom30.cdn.model.CdnNode;
import com.nhom30.cdn.model.NodeMetric;
import com.nhom30.cdn.util.JsonUtil;
import com.nhom30.cdn.websocket.CdnWebSocketEndpoint;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Nhận gói tin UDP Heartbeat và Access Log (Cache HIT/MISS) từ các EdgeNode.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi. Cổng mặc định: 9001.
 */
public class UdpHeartbeatServer {

    private static final double CPU_WARNING_THRESHOLD = 90.0;
    private static final int LATENCY_WARNING_THRESHOLD_MS = 200;
    private static final long WARNING_COOLDOWN_MS = 30_000L; // 30 giây mới lặp lại cảnh báo cùng loại cho 1 node

    private final int port;
    private final NodeDAO nodeDAO = new NodeDAO();
    private final MetricDAO metricDAO = new MetricDAO();
    private final AlertDAO alertDAO = new AlertDAO();
    private final AccessLogDAO accessLogDAO = new AccessLogDAO();
    private final Map<String, Long> lastWarningSentAt = new ConcurrentHashMap<>();
    private final ExecutorService workerPool = Executors.newFixedThreadPool(8);

    private volatile boolean running;
    private DatagramSocket socket;
    private Thread listenerThread;

    public UdpHeartbeatServer(int port) {
        this.port = port;
    }

    public void start() {
        if (running) {
            return;
        }
        try {
            socket = new DatagramSocket(port);
            running = true;
            listenerThread = new Thread(this::listenLoop, "udp-heartbeat-listener");
            listenerThread.setDaemon(true);
            listenerThread.start();
            System.out.println("[UDP] Heartbeat Server đang lắng nghe tại cổng " + port);
        } catch (SocketException e) {
            System.err.println("[UDP] Không thể mở cổng " + port + ": " + e.getMessage());
        }
    }

    private void listenLoop() {
        byte[] buffer = new byte[4096];
        while (running && socket != null && !socket.isClosed()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                String json = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8).trim();
                workerPool.submit(() -> handleHeartbeat(json));
            } catch (Exception e) {
                if (running) {
                    System.err.println("[UDP] Lỗi nhận gói tin: " + e.getMessage());
                }
            }
        }
    }

    private void handleHeartbeat(String json) {
        try {
            if (json.contains("\"ACCESS_LOG\"")) {
                handleAccessLog(json);
                return;
            }

            HeartbeatPayload hb = JsonUtil.fromJson(json, HeartbeatPayload.class);
            if (hb == null || hb.nodeId <= 0) {
                return;
            }
            nodeDAO.updateHeartbeat(hb.nodeId);
            metricDAO.insert(new NodeMetric(hb.nodeId, hb.cpu, hb.ram, hb.bandwidth, hb.latency));

            CdnNode node = nodeDAO.findById(hb.nodeId);
            String nodeName = node != null ? node.getNodeName() : ("Node-" + hb.nodeId);
            Map<String, Object> wsData = new LinkedHashMap<>();
            wsData.put("nodeId", hb.nodeId);
            wsData.put("nodeName", nodeName);
            wsData.put("status", "ONLINE");
            wsData.put("cpu", hb.cpu);
            wsData.put("ram", hb.ram);
            wsData.put("bandwidth", hb.bandwidth);
            wsData.put("latency", hb.latency);

            CdnWebSocketEndpoint.broadcast("METRIC_UPDATE", wsData);

            // Cảnh báo WARNING nếu CPU > 90% hoặc Latency > 200ms (có cooldown 30s tránh spam)
            if (hb.cpu > CPU_WARNING_THRESHOLD) {
                emitWarningAlert(hb.nodeId, nodeName, "HIGH_CPU",
                        "CPU quá tải (" + hb.cpu + "%) trên " + nodeName);
            }
            if (hb.latency > LATENCY_WARNING_THRESHOLD_MS) {
                emitWarningAlert(hb.nodeId, nodeName, "HIGH_LATENCY",
                        "Độ trễ cao (" + hb.latency + " ms) trên " + nodeName);
            }
        } catch (Exception e) {
            System.err.println("[UDP] Lỗi xử lý gói tin (" + json + "): " + e.getMessage());
        }
    }

    private void emitWarningAlert(int nodeId, String nodeName, String alertType, String message) {
        long now = System.currentTimeMillis();
        String cooldownKey = nodeId + ":" + alertType;
        boolean[] shouldEmit = {false};
        lastWarningSentAt.compute(cooldownKey, (k, lastTime) -> {
            if (lastTime == null || (now - lastTime) >= WARNING_COOLDOWN_MS) {
                shouldEmit[0] = true;
                return now;
            }
            return lastTime;
        });
        if (!shouldEmit[0]) {
            return;
        }

        try {
            long alertId = alertDAO.insert(nodeId, "WARNING", message);
            Map<String, Object> alertData = new LinkedHashMap<>();
            alertData.put("alertId", alertId);
            alertData.put("nodeId", nodeId);
            alertData.put("nodeName", nodeName);
            alertData.put("severity", "WARNING");
            alertData.put("message", message);
            CdnWebSocketEndpoint.broadcast("ALERT", alertData);
        } catch (Exception e) {
            System.err.println("[UDP] Không ghi được cảnh báo WARNING: " + e.getMessage());
        }
    }

    private void handleAccessLog(String json) throws Exception {
        AccessLogPayload payload = JsonUtil.fromJson(json, AccessLogPayload.class);
        if (payload == null || payload.nodeId <= 0 || payload.contentId <= 0) {
            return;
        }
        String clientIp = payload.clientIp != null ? payload.clientIp : "127.0.0.1";
        AccessLog log = new AccessLog();
        log.setNodeId(payload.nodeId);
        log.setContentId(payload.contentId);
        log.setClientIp(clientIp);
        log.setCacheHit(payload.cacheHit);
        log.setResponseTimeMs(payload.responseTimeMs);
        log.setBytesSent(payload.bytesSent);
        accessLogDAO.insert(log);

        // Đẩy sự kiện ACCESS_LOG qua WebSocket để Dashboard cập nhật biểu đồ HIT/MISS realtime
        Map<String, Object> wsData = new LinkedHashMap<>();
        wsData.put("nodeId", payload.nodeId);
        wsData.put("contentId", payload.contentId);
        wsData.put("clientIp", clientIp);
        wsData.put("cacheHit", payload.cacheHit);
        wsData.put("responseTimeMs", payload.responseTimeMs);
        wsData.put("bytesSent", payload.bytesSent);
        CdnWebSocketEndpoint.broadcast("ACCESS_LOG", wsData);
    }

    public void stop() {
        running = false;
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        workerPool.shutdownNow();
        System.out.println("[UDP] Đã dừng Heartbeat Server.");
    }

    public static class HeartbeatPayload {
        public int nodeId;
        public double cpu;
        public double ram;
        public double bandwidth;
        public int latency;
        public long timestamp;
    }

    public static class AccessLogPayload {
        public String type;
        public int nodeId;
        public int contentId;
        public String clientIp;
        public boolean cacheHit;
        public int responseTimeMs;
        public long bytesSent;
    }
}
