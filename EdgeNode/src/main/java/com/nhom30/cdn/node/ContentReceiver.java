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
                socket = new Socket(serverHost, tcpPort);
                OutputStream os = socket.getOutputStream();
                os.write(("REGISTER " + nodeId + "\n").getBytes(StandardCharsets.UTF_8));
                os.flush();
                System.out.println("[ContentReceiver] Đã kết nối TCP tới Server " + serverHost + ":" + tcpPort);

                DataInputStream dis = new DataInputStream(socket.getInputStream());
                while (running && !socket.isClosed()) {
                    String headerLine = readLineUtf8(dis);
                    if (headerLine == null) {
                        break;
                    }
                    FileHeader header = gson.fromJson(headerLine, FileHeader.class);
                    byte[] compressed = new byte[header.compressedLength];
                    dis.readFully(compressed);

                    boolean valid = decompressAndVerify(header, compressed);
                    String ack = "ACK " + header.contentId + " " + (valid ? "SYNCED" : "FAILED") + "\n";
                    os.write(ack.getBytes(StandardCharsets.UTF_8));
                    os.flush();

                    System.out.println("[ContentReceiver] File " + header.fileName
                            + " (v" + header.version + ") -> " + (valid ? "SYNCED (SHA-256 khớp)" : "FAILED (Sai SHA-256)"));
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

    private boolean decompressAndVerify(FileHeader header, byte[] compressed) throws Exception {
        Path safeTarget = cacheDir.resolve(Path.of(header.fileName).getFileName().toString());
        MessageDigest digest = MessageDigest.getInstance("SHA-256");

        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed));
             OutputStream fos = Files.newOutputStream(safeTarget)) {
            byte[] buffer = new byte[16384];
            int len;
            while ((len = gzip.read(buffer)) != -1) {
                fos.write(buffer, 0, len);
                digest.update(buffer, 0, len);
            }
        }

        StringBuilder actualHex = new StringBuilder();
        for (byte b : digest.digest()) {
            actualHex.append(String.format("%02x", b));
        }
        return actualHex.toString().equalsIgnoreCase(header.checksumSha256);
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
        int contentId;
        String fileName;
        String checksumSha256;
        boolean isDynamic;
        int ttlSeconds;
        int version;
        int compressedLength;
    }
}
