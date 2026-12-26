package com.nhom30.cdn.node;

import com.google.gson.Gson;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;

/**
 * Kết nối TCP tới Control Server (cổng 9002), nhận file nén GZIP, giải nén vào thư mục cache
 * và kiểm tra toàn vẹn bằng mã băm SHA-256 trước khi gửi ACK.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 */
public class ContentReceiver {

    private final int nodeId;
    private final String serverHost;
    private final int tcpPort;
    private final Path cacheDir;
    private final Gson gson = new Gson();
    private final AtomicLong receivedBytesCounter = new AtomicLong(0);

    private volatile boolean running;
    private Socket socket;
    private Thread workerThread;

    public ContentReceiver(int nodeId, String serverHost, int tcpPort, Path cacheDir) {
        this.nodeId = nodeId;
        this.serverHost = serverHost;
        this.tcpPort = tcpPort;
        this.cacheDir = cacheDir;
    }

    public void start() {
        running = true;
        workerThread = new Thread(this::connectionLoop, "tcp-content-receiver");
        workerThread.start();
    }

    private void connectionLoop() {
        while (running) {
            try {
                Files.createDirectories(cacheDir);
                try (Socket conn = new Socket(serverHost, tcpPort)) {
                    this.socket = conn;
                    OutputStream os = conn.getOutputStream();
                    os.write(("REGISTER " + nodeId + "\n").getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    System.out.println("[ContentReceiver] Đã kết nối TCP tới Server " + serverHost + ":" + tcpPort);

                    DataInputStream dis = new DataInputStream(conn.getInputStream());
                    while (running && !conn.isClosed()) {
                        String headerLine = readLineUtf8(dis);
                        if (headerLine == null) {
                            break;
                        }
                        FileHeader header = gson.fromJson(headerLine, FileHeader.class);
                        if (header == null) {
                            continue;
                        }
                        if ("PURGE".equalsIgnoreCase(header.action)) {
                            boolean purged = purgeCachedFile(header.fileName);
                            String ack = "ACK " + header.contentId + " " + (purged ? "PURGED" : "FAILED") + "\n";
                            os.write(ack.getBytes(StandardCharsets.UTF_8));
                            os.flush();
                            System.out.println("[ContentReceiver] PURGE cache file " + header.fileName
                                    + " (contentId=" + header.contentId + ") -> " + (purged ? "PURGED (đã xóa file & .meta)" : "FAILED"));
                            continue;
                        }

                        byte[] compressed = new byte[header.compressedLength];
                        dis.readFully(compressed);
                        receivedBytesCounter.addAndGet(compressed.length);

                        boolean valid = decompressAndVerify(header, compressed);
                        String ack = "ACK " + header.contentId + " " + (valid ? "SYNCED" : "FAILED") + "\n";
                        os.write(ack.getBytes(StandardCharsets.UTF_8));
                        os.flush();

                        String gzipInfo = header.originalLength > 0
                                ? (" | GZIP: " + header.compressedLength + "/" + header.originalLength
                                + " bytes, tiết kiệm " + header.compressionSavedPercent + "%")
                                : "";
                        System.out.println("[ContentReceiver] File " + header.fileName
                                + " (v" + header.version + ") -> "
                                + (valid ? "SYNCED (SHA-256 khớp" + gzipInfo + ")" : "FAILED (Sai SHA-256)"));
                    }
                } finally {
                    this.socket = null;
                }

                // Server đã đóng kết nối (VD: restart Server hoặc có 2 EdgeNode cùng nodeId) -> chờ 3s trước khi thử lại
                if (running) {
                    System.err.println("[ContentReceiver] Server đã đóng kênh TCP, thử kết nối lại sau 3s...");
                    Thread.sleep(3000);
                }
            } catch (Exception e) {
                if (running) {
                    System.err.println("[ContentReceiver] Mất kết nối TCP (" + e.getMessage() + "), thử lại sau 3s...");
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }
    }

    private boolean purgeCachedFile(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return false;
        }
        try {
            String safeFileName = Path.of(fileName).getFileName().toString();
            Files.deleteIfExists(cacheDir.resolve(safeFileName));
            Files.deleteIfExists(cacheDir.resolve(safeFileName + ".meta"));
            return true;
        } catch (IOException e) {
            System.err.println("[ContentReceiver] Lỗi xóa cache file " + fileName + ": " + e.getMessage());
            return false;
        }
    }

    private boolean decompressAndVerify(FileHeader header, byte[] compressed) throws Exception {
        String safeFileName = Path.of(header.fileName).getFileName().toString();
        Path safeTarget = cacheDir.resolve(safeFileName);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long totalBytes = 0;

        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed));
             OutputStream fos = Files.newOutputStream(safeTarget)) {
            byte[] buffer = new byte[16384];
            int len;
            while ((len = gzip.read(buffer)) != -1) {
                fos.write(buffer, 0, len);
                digest.update(buffer, 0, len);
                totalBytes += len;
            }
        }

        StringBuilder actualHex = new StringBuilder();
        for (byte b : digest.digest()) {
            actualHex.append(String.format("%02x", b));
        }
        boolean valid = actualHex.toString().equalsIgnoreCase(header.checksumSha256);
        if (valid) {
            saveCacheMetadata(safeFileName, header, totalBytes);
        }
        return valid;
    }

    private void saveCacheMetadata(String safeFileName, FileHeader header, long fileSize) throws IOException {
        long now = System.currentTimeMillis();
        long expiresAt = (header.isDynamic && header.ttlSeconds > 0)
                ? now + header.ttlSeconds * 1000L
                : 0L;

        CacheMetadata meta = new CacheMetadata();
        meta.contentId = header.contentId;
        meta.fileName = safeFileName;
        meta.isDynamic = header.isDynamic;
        meta.ttlSeconds = header.ttlSeconds;
        meta.version = header.version;
        meta.fileSize = fileSize;
        meta.syncedAt = now;
        meta.expiresAt = expiresAt;

        Path metaFile = cacheDir.resolve(safeFileName + ".meta");
        Files.writeString(metaFile, gson.toJson(meta), StandardCharsets.UTF_8);
    }

    private String readLineUtf8(DataInputStream dis) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = dis.read()) != -1) {
            if (b == '\n') {
                return baos.toString(StandardCharsets.UTF_8).trim();
            }
            if (b != '\r') {
                baos.write(b);
            }
        }
        return baos.size() > 0 ? baos.toString(StandardCharsets.UTF_8).trim() : null;
    }

    public long getAndResetReceivedBytes() {
        return receivedBytesCounter.getAndSet(0);
    }

    public void stop() {
        running = false;
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static class FileHeader {
        String action;
        int contentId;
        String fileName;
        String checksumSha256;
        boolean isDynamic;
        int ttlSeconds;
        int version;
        long originalLength;
        int compressedLength;
        double compressionSavedPercent;
    }

    public static class CacheMetadata {
        public int contentId;
        public String fileName;
        public boolean isDynamic;
        public int ttlSeconds;
        public int version;
        public long fileSize;
        public long syncedAt;
        public long expiresAt;
    }
}
