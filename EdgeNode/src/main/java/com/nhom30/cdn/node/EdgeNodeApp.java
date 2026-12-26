package com.nhom30.cdn.node;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Chương trình mô phỏng 1 máy chủ biên CDN (Edge Node).
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 *
 * Cách chạy:
 *   - Chế độ dữ liệu ảo (test 1 máy, mặc định):
 *       1 Edge-HCM-01 127.0.0.1
 *       2 Edge-HN-01  127.0.0.1
 *       3 Edge-SG-01  127.0.0.1
 *   - Chế độ dữ liệu thật (demo nhiều máy trong LAN, thêm --real):
 *       1 Edge-HCM-01 192.168.1.10 --real
 */
public class EdgeNodeApp {

    public static void main(String[] args) {
        // Đảm bảo console in đúng tiếng Việt UTF-8 trên Windows (JDK 19+)
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));

        boolean realMetricsMode = false;
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if ("--real".equalsIgnoreCase(arg) || "real".equalsIgnoreCase(arg)) {
                realMetricsMode = true;
            } else if ("--sim".equalsIgnoreCase(arg) || "sim".equalsIgnoreCase(arg)) {
                realMetricsMode = false;
            } else {
                positional.add(arg);
            }
        }

        int nodeId = positional.size() > 0 ? Integer.parseInt(positional.get(0)) : 1;
        String nodeName = positional.size() > 1 ? positional.get(1) : ("Edge-Node-" + nodeId);
        int udpPort = positional.size() > 3 ? Integer.parseInt(positional.get(3)) : 9001;
        int tcpPort = positional.size() > 4 ? Integer.parseInt(positional.get(4)) : 9002;

        String rawHost = positional.size() > 2 ? positional.get(2).trim() : "";
        boolean autoDiscovered = rawHost.isEmpty() || "auto".equalsIgnoreCase(rawHost);
        String localLanIp = NetworkUtil.detectLocalLanIp();
        String serverHost = autoDiscovered ? NetworkUtil.discoverServerIp(udpPort) : rawHost;

        Path cacheDir = Paths.get("edge_cache", "node_" + nodeId).toAbsolutePath();

        System.out.println("====================================================");
        System.out.println(" Khởi chạy EdgeNode #" + nodeId + " (" + nodeName + ")");
        System.out.println(" IP máy hiện tại: " + localLanIp);
        System.out.println(" Control Server : " + serverHost + " (UDP:" + udpPort + ", TCP:" + tcpPort + ")"
                + (autoDiscovered ? " [Tự động phát hiện]" : ""));
        System.out.println(" Chế độ Metric  : " + (realMetricsMode ? "REAL (CPU/RAM/Latency/BW thật)" : "SIMULATED (Dữ liệu ảo để test)"));
        System.out.println(" Thư mục Cache  : " + cacheDir);
        System.out.println("====================================================");

        ContentReceiver contentReceiver = new ContentReceiver(nodeId, serverHost, tcpPort, cacheDir);
        HeartbeatSender heartbeatSender = new HeartbeatSender(
                nodeId, serverHost, udpPort, tcpPort, realMetricsMode, contentReceiver::getAndResetReceivedBytes);

        heartbeatSender.start();
        contentReceiver.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("[EdgeNode #" + nodeId + "] Đang tắt...");
            heartbeatSender.stop();
            contentReceiver.stop();
        }));
    }
}
