package com.nhom30.cdn.network;

import com.nhom30.cdn.dao.MetricDAO;
import com.nhom30.cdn.dao.NodeDAO;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Nhận gói tin UDP Heartbeat từ các EdgeNode (Phụ trách chính: Võ Nguyễn Đăng Khôi).
 * Cổng mặc định: 9001.
 */
public class UdpHeartbeatServer {

    private final int port;
    private final NodeDAO nodeDAO = new NodeDAO();
    private final MetricDAO metricDAO = new MetricDAO();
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
            HeartbeatPayload hb = JsonUtil.fromJson(json, HeartbeatPayload.class);
            if (hb == null || hb.nodeId <= 0) {
                return;
            }
            nodeDAO.updateHeartbeat(hb.nodeId);
            metricDAO.insert(new NodeMetric(hb.nodeId, hb.cpu, hb.ram, hb.bandwidth, hb.latency));

            CdnNode node = nodeDAO.findById(hb.nodeId);
            Map<String, Object> wsData = new LinkedHashMap<>();
            wsData.put("nodeId", hb.nodeId);
            wsData.put("nodeName", node != null ? node.getNodeName() : ("Node-" + hb.nodeId));
            wsData.put("status", "ONLINE");
            wsData.put("cpu", hb.cpu);
            wsData.put("ram", hb.ram);
            wsData.put("bandwidth", hb.bandwidth);
            wsData.put("latency", hb.latency);

            CdnWebSocketEndpoint.broadcast("METRIC_UPDATE", wsData);
            // TODO (Khôi): Có thể bổ sung cảnh báo WARNING nếu latency > 200ms hoặc cpu > 90%
        } catch (Exception e) {
            System.err.println("[UDP] Lỗi xử lý Heartbeat (" + json + "): " + e.getMessage());
        }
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
}
