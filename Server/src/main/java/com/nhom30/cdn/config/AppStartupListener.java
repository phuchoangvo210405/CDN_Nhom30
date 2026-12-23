package com.nhom30.cdn.config;

import com.nhom30.cdn.dao.UserDAO;
import com.nhom30.cdn.network.NodeHealthChecker;
import com.nhom30.cdn.network.TcpContentServer;
import com.nhom30.cdn.network.UdpHeartbeatServer;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

/**
 * Tự động khởi động và giải phóng các dịch vụ nền (UDP, TCP, HealthChecker, HikariCP)
 * theo vòng đời của ứng dụng trên Apache Tomcat.
 */
@WebListener
public class AppStartupListener implements ServletContextListener {

    private UdpHeartbeatServer udpServer;
    private TcpContentServer tcpServer;
    private NodeHealthChecker healthChecker;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        System.out.println("========== [CDN_Nhom30] Đang khởi động Server ==========");

        // 1. Tự động mã hóa BCrypt cho các tài khoản khởi tạo từ QuanLyCDN.sql (nếu có)
        try {
            int migrated = new UserDAO().migrateInitPasswords();
            if (migrated > 0) {
                System.out.println("[Startup] Đã mã hóa BCrypt cho " + migrated + " tài khoản mẫu.");
            }
        } catch (Exception e) {
            System.err.println("[Startup] CẢNH BÁO: Chưa kết nối được MySQL (" + e.getMessage() + "). "
                    + "Hãy kiểm tra WampServer đã bật xanh và file db.properties đúng cổng/mật khẩu chưa.");
        }

        // 2. Khởi chạy các dịch vụ mạng nền (UDP 9001, TCP 9002, HealthChecker)
        int udpPort = DBConnection.getIntProperty("network.udp.port", 9001);
        int tcpPort = DBConnection.getIntProperty("network.tcp.port", 9002);
        int timeoutSec = DBConnection.getIntProperty("network.heartbeat.timeout.seconds", 6);

        udpServer = new UdpHeartbeatServer(udpPort);
        udpServer.start();

        tcpServer = new TcpContentServer(tcpPort);
        tcpServer.start();

        healthChecker = new NodeHealthChecker(timeoutSec);
        healthChecker.start();
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        System.out.println("========== [CDN_Nhom30] Đang dừng Server ==========");
        if (healthChecker != null) {
            healthChecker.stop();
        }
        if (udpServer != null) {
            udpServer.stop();
        }
        if (tcpServer != null) {
            tcpServer.stop();
        }
        DBConnection.close();
    }
}
