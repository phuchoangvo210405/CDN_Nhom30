package com.nhom30.cdn.node;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Chương trình mô phỏng 1 máy chủ biên CDN (Edge Node).
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 *
 * Cách chạy nhiều node cùng lúc:
 *   Node 1: args = 1 Edge-HCM-01 127.0.0.1
 *   Node 2: args = 2 Edge-HN-01  127.0.0.1
 *   Node 3: args = 3 Edge-SG-01  127.0.0.1
 */
public class EdgeNodeApp {

    public static void main(String[] args) {
        // Đảm bảo console in đúng tiếng Việt UTF-8 trên Windows (JDK 19+)
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));

        int nodeId = args.length > 0 ? Integer.parseInt(args[0]) : 1;
        String nodeName = args.length > 1 ? args[1] : ("Edge-Node-" + nodeId);
        String serverHost = args.length > 2 ? args[2] : "127.0.0.1";
        int udpPort = args.length > 3 ? Integer.parseInt(args[3]) : 9001;
        int tcpPort = args.length > 4 ? Integer.parseInt(args[4]) : 9002;

        Path cacheDir = Paths.get("edge_cache", "node_" + nodeId).toAbsolutePath();

        System.out.println("====================================================");
        System.out.println(" Khởi chạy EdgeNode #" + nodeId + " (" + nodeName + ")");
        System.out.println(" Control Server : " + serverHost + " (UDP:" + udpPort + ", TCP:" + tcpPort + ")");
        System.out.println(" Thư mục Cache  : " + cacheDir);
        System.out.println("====================================================");

        HeartbeatSender heartbeatSender = new HeartbeatSender(nodeId, serverHost, udpPort);
        ContentReceiver contentReceiver = new ContentReceiver(nodeId, serverHost, tcpPort, cacheDir);

        heartbeatSender.start();
        contentReceiver.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("[EdgeNode #" + nodeId + "] Đang tắt...");
            heartbeatSender.stop();
            contentReceiver.stop();
        }));
    }
}
