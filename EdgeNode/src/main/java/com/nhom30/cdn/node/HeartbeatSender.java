package com.nhom30.cdn.node;

import com.google.gson.Gson;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Gửi gói tin UDP Heartbeat định kỳ mỗi 2 giây tới Control Server (cổng 9001).
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 */
public class HeartbeatSender {

    private final int nodeId;
    private final String serverHost;
    private final int udpPort;
    private final Gson gson = new Gson();
    private final Random random = new Random();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    private DatagramSocket socket;

    public HeartbeatSender(int nodeId, String serverHost, int udpPort) {
        this.nodeId = nodeId;
        this.serverHost = serverHost;
        this.udpPort = udpPort;
    }

    public void start() {
        try {
            socket = new DatagramSocket();
            InetAddress address = InetAddress.getByName(serverHost);
            scheduler.scheduleAtFixedRate(() -> sendOnce(address), 0, 2, TimeUnit.SECONDS);
            System.out.println("[HeartbeatSender] Đã bắt đầu gửi UDP Heartbeat mỗi 2 giây.");
        } catch (Exception e) {
            System.err.println("[HeartbeatSender] Lỗi khởi tạo: " + e.getMessage());
        }
    }

    private void sendOnce(InetAddress address) {
        try {
            // TODO (Khôi): Có thể lấy thông số CPU/RAM thật từ OperatingSystemMXBean nếu muốn
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("nodeId", nodeId);
            payload.put("cpu", round2(15 + random.nextDouble() * 55));
            payload.put("ram", round2(30 + random.nextDouble() * 45));
            payload.put("bandwidth", round2(50 + random.nextDouble() * 150));
            payload.put("latency", 10 + random.nextInt(35));
            payload.put("timestamp", System.currentTimeMillis());

            byte[] data = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(data, data.length, address, udpPort);
            socket.send(packet);
        } catch (Exception e) {
            System.err.println("[HeartbeatSender] Gửi UDP thất bại: " + e.getMessage());
        }
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    public void stop() {
        scheduler.shutdownNow();
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
    }
}
