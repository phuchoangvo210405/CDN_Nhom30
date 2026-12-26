package com.nhom30.cdn.node;

import com.google.gson.Gson;
import com.sun.management.OperatingSystemMXBean;

import java.lang.management.ManagementFactory;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Gửi gói tin UDP Heartbeat định kỳ mỗi 2 giây tới Control Server (cổng 9001).
 * Hỗ trợ 2 chế độ:
 *  - REAL (--real): Đọc CPU/RAM thật từ OperatingSystemMXBean, đo Latency thật tới Server và Bandwidth thật.
 *  - SIMULATED (mặc định / --sim): Sinh dữ liệu mô phỏng để test nhiều node trên cùng 1 máy.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 */
public class HeartbeatSender {

    private static final int INTERVAL_SECONDS = 2;

    private final int nodeId;
    private final String serverHost;
    private final int udpPort;
    private final int tcpPort;
    private final boolean realMetricsMode;
    private final LongSupplier receivedBytesSupplier;
    private final Gson gson = new Gson();
    private final Random random = new Random();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final OperatingSystemMXBean osBean;

    private DatagramSocket socket;

    public HeartbeatSender(int nodeId, String serverHost, int udpPort) {
        this(nodeId, serverHost, udpPort, 9002, false, () -> 0L);
    }

    public HeartbeatSender(int nodeId, String serverHost, int udpPort,
                           boolean realMetricsMode, LongSupplier receivedBytesSupplier) {
        this(nodeId, serverHost, udpPort, 9002, realMetricsMode, receivedBytesSupplier);
    }

    public HeartbeatSender(int nodeId, String serverHost, int udpPort, int tcpPort,
                           boolean realMetricsMode, LongSupplier receivedBytesSupplier) {
        this.nodeId = nodeId;
        this.serverHost = serverHost;
        this.udpPort = udpPort;
        this.tcpPort = tcpPort;
        this.realMetricsMode = realMetricsMode;
        this.receivedBytesSupplier = receivedBytesSupplier != null ? receivedBytesSupplier : () -> 0L;
        java.lang.management.OperatingSystemMXBean mxBean = ManagementFactory.getOperatingSystemMXBean();
        this.osBean = (mxBean instanceof OperatingSystemMXBean) ? (OperatingSystemMXBean) mxBean : null;
    }

    public void start() {
        try {
            socket = new DatagramSocket();
            InetAddress address = InetAddress.getByName(serverHost);
            scheduler.scheduleAtFixedRate(() -> sendOnce(address), 0, INTERVAL_SECONDS, TimeUnit.SECONDS);
            System.out.println("[HeartbeatSender] Đã bắt đầu gửi UDP Heartbeat mỗi " + INTERVAL_SECONDS
                    + " giây (Chế độ: " + (realMetricsMode ? "DỮ LIỆU THẬT" : "MÔ PHỎNG") + ").");
        } catch (Exception e) {
            System.err.println("[HeartbeatSender] Lỗi khởi tạo: " + e.getMessage());
        }
    }

    private void sendOnce(InetAddress address) {
        try {
            double cpu;
            double ram;
            double bandwidth;
            int latency;

            if (realMetricsMode) {
                cpu = readRealCpuPercent();
                ram = readRealRamPercent();
                bandwidth = readRealBandwidthMbps();
                latency = measureRealLatencyMs(address);
            } else {
                cpu = round2(15 + random.nextDouble() * 55);
                ram = round2(30 + random.nextDouble() * 45);
                bandwidth = round2(50 + random.nextDouble() * 150);
                latency = 10 + random.nextInt(35);
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("nodeId", nodeId);
            payload.put("ipAddress", NetworkUtil.detectLocalLanIp());
            payload.put("cpu", cpu);
            payload.put("ram", ram);
            payload.put("bandwidth", bandwidth);
            payload.put("latency", latency);
            payload.put("timestamp", System.currentTimeMillis());

            byte[] data = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(data, data.length, address, udpPort);
            socket.send(packet);
        } catch (Exception e) {
            System.err.println("[HeartbeatSender] Gửi UDP thất bại: " + e.getMessage());
        }
    }

    private double readRealCpuPercent() {
        if (osBean == null) {
            return 0.0;
        }
        double load = osBean.getCpuLoad();
        if (load < 0) {
            load = osBean.getProcessCpuLoad();
        }
        if (load < 0) {
            return 0.0;
        }
        return round2(Math.min(100.0, load * 100.0));
    }

    private double readRealRamPercent() {
        if (osBean == null) {
            return 0.0;
        }
        long total = osBean.getTotalMemorySize();
        long free = osBean.getFreeMemorySize();
        if (total <= 0) {
            return 0.0;
        }
        double usedPercent = ((double) (total - free) / total) * 100.0;
        return round2(Math.max(0.0, Math.min(100.0, usedPercent)));
    }

    private double readRealBandwidthMbps() {
        long bytesInWindow = receivedBytesSupplier.getAsLong();
        // Đổi byte nhận được trong 2 giây sang Mbps (1 byte = 8 bit, 1 Mbps = 1,000,000 bit/s)
        double mbps = (bytesInWindow * 8.0) / (INTERVAL_SECONDS * 1_000_000.0);
        return round2(mbps);
    }

    /**
     * Đo độ trễ thật bằng thời gian bắt tay TCP (3-way handshake) tới cổng TCP của Server.
     * Tránh lỗi isReachable(1000) bị Windows Firewall chặn ICMP dẫn đến báo ảo ~1000 ms.
     */
    private int measureRealLatencyMs(InetAddress address) {
        long startNs = System.nanoTime();
        try (Socket probe = new Socket()) {
            probe.connect(new InetSocketAddress(address, tcpPort), 1000);
            probe.getOutputStream().write("PING\n".getBytes(StandardCharsets.UTF_8));
            probe.getOutputStream().flush();
        } catch (Exception ignored) {
            try {
                address.isReachable(500);
            } catch (Exception ignored2) {
            }
        }
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        return (int) Math.max(1L, elapsedMs);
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
