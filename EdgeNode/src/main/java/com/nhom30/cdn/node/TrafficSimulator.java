package com.nhom30.cdn.node;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Mô phỏng lưu lượng truy cập người dùng (Cache HIT / MISS) phục vụ thống kê Dashboard.
 * TODO (Khôi - Ngày 8–10):
 *  - Giả lập yêu cầu truy cập file vào EdgeNode, kiểm tra file có trong cache và còn hạn TTL hay không.
 *  - Nếu còn hạn -> HIT (responseTime ~ 10-25ms); ngược lại -> MISS (responseTime ~ 70-150ms).
 *  - Gửi log truy cập về Server (qua HTTP API hoặc UDP) để ghi vào bảng access_logs.
 */
public class TrafficSimulator {

    public static void main(String[] args) {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
        System.out.println("[TrafficSimulator] Khung chờ triển khai mô phỏng Cache HIT/MISS (Ngày 8-10).");
    }
}
