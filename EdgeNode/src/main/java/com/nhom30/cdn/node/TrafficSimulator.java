package com.nhom30.cdn.node;

import com.google.gson.Gson;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Mô phỏng lưu lượng truy cập người dùng (Cache HIT / MISS) phục vụ thống kê Dashboard.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi (Ngày 8–10).
 *
 * Cách chạy:
 *   args = <nodeId> [serverHost] [udpPort] [requestCount] [intervalMs]
 *   Ví dụ: 1 127.0.0.1 9001 30 400
 */
public class TrafficSimulator {

    private static final Gson GSON = new Gson();
    private static final Random RANDOM = new Random();

    public static void main(String[] args) throws Exception {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));

        int nodeId = args.length > 0 ? Integer.parseInt(args[0]) : 1;
        int udpPort = args.length > 2 ? Integer.parseInt(args[2]) : 9001;
        String rawHost = args.length > 1 ? args[1].trim() : "";
        String serverHost = (rawHost.isEmpty() || "auto".equalsIgnoreCase(rawHost))
                ? NetworkUtil.discoverServerIp(udpPort)
                : rawHost;
        int requestCount = args.length > 3 ? Integer.parseInt(args[3]) : 30;
        int intervalMs = args.length > 4 ? Integer.parseInt(args[4]) : 400;

        Path cacheDir = Paths.get("edge_cache", "node_" + nodeId).toAbsolutePath();
        List<ContentReceiver.CacheMetadata> cachedItems = loadCachedMetadata(cacheDir);

        System.out.println("====================================================");
        System.out.println(" TrafficSimulator — Mô phỏng truy cập EdgeNode #" + nodeId);
        System.out.println(" Server UDP     : " + serverHost + ":" + udpPort);
        System.out.println(" Thư mục Cache  : " + cacheDir);
        System.out.println(" File trong cache: " + cachedItems.size());
        System.out.println(" Số request     : " + requestCount + " (mỗi " + intervalMs + "ms)");
        System.out.println("====================================================");

        if (cachedItems.isEmpty()) {
            System.out.println("[TrafficSimulator] Chưa có file nào trong cache của Node #" + nodeId
                    + ". Hãy Upload & Phân phối ít nhất 1 file từ Dashboard trước khi chạy mô phỏng!");
            return;
        }

        int hitCount = 0;
        int missCount = 0;

        try (DatagramSocket socket = new DatagramSocket()) {
            InetAddress address = InetAddress.getByName(serverHost);

            for (int i = 1; i <= requestCount; i++) {
                ContentReceiver.CacheMetadata item = cachedItems.get(RANDOM.nextInt(cachedItems.size()));
                Path cachedFile = cacheDir.resolve(item.fileName);

                boolean fileExists = Files.exists(cachedFile);
                boolean ttlValid = !item.isDynamic || item.expiresAt == 0 || System.currentTimeMillis() <= item.expiresAt;
                // Giả lập thêm 20% trường hợp miss ngẫu nhiên (client yêu cầu tài nguyên chưa cache/hết hạn)
                boolean cacheHit = fileExists && ttlValid && (RANDOM.nextInt(100) < 80);

                int responseTimeMs = cacheHit
                        ? (10 + RANDOM.nextInt(16))   // 10 - 25 ms
                        : (70 + RANDOM.nextInt(81));  // 70 - 150 ms
                long bytesSent = item.fileSize > 0 ? item.fileSize : (51200L + RANDOM.nextInt(204800));
                String clientIp = "192.168." + (1 + RANDOM.nextInt(5)) + "." + (10 + RANDOM.nextInt(200));

                if (cacheHit) {
                    hitCount++;
                } else {
                    missCount++;
                }

                sendAccessLog(socket, address, udpPort, nodeId, item.contentId, clientIp, cacheHit, responseTimeMs, bytesSent);

                System.out.printf("[#%02d] %s -> %-20s | %-4s | %3d ms | %d bytes%n",
                        i, clientIp, item.fileName, cacheHit ? "HIT" : "MISS", responseTimeMs, bytesSent);

                if (i < requestCount && intervalMs > 0) {
                    Thread.sleep(intervalMs);
                }
            }
        }

        double hitRate = Math.round((hitCount * 10000.0) / requestCount) / 100.0;
        System.out.println("====================================================");
        System.out.println(" Hoàn tất mô phỏng: Tổng=" + requestCount
                + " | HIT=" + hitCount
                + " | MISS=" + missCount
                + " | Tỷ lệ HIT=" + hitRate + "%");
        System.out.println("====================================================");
    }

    private static List<ContentReceiver.CacheMetadata> loadCachedMetadata(Path cacheDir) {
        List<ContentReceiver.CacheMetadata> list = new ArrayList<>();
        if (!Files.isDirectory(cacheDir)) {
            return list;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(cacheDir, "*.meta")) {
            for (Path metaPath : stream) {
                try {
                    String json = Files.readString(metaPath, StandardCharsets.UTF_8);
                    ContentReceiver.CacheMetadata meta = GSON.fromJson(json, ContentReceiver.CacheMetadata.class);
                    if (meta != null && meta.contentId > 0 && meta.fileName != null) {
                        list.add(meta);
                    }
                } catch (Exception e) {
                    System.err.println("[TrafficSimulator] Bỏ qua file meta lỗi " + metaPath.getFileName() + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("[TrafficSimulator] Không đọc được thư mục cache: " + e.getMessage());
        }
        return list;
    }

    private static void sendAccessLog(DatagramSocket socket, InetAddress address, int udpPort,
                                      int nodeId, int contentId, String clientIp,
                                      boolean cacheHit, int responseTimeMs, long bytesSent) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "ACCESS_LOG");
        payload.put("nodeId", nodeId);
        payload.put("contentId", contentId);
        payload.put("clientIp", clientIp);
        payload.put("cacheHit", cacheHit);
        payload.put("responseTimeMs", responseTimeMs);
        payload.put("bytesSent", bytesSent);

        byte[] data = GSON.toJson(payload).getBytes(StandardCharsets.UTF_8);
        DatagramPacket packet = new DatagramPacket(data, data.length, address, udpPort);
        socket.send(packet);
    }
}
