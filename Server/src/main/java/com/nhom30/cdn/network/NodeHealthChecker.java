package com.nhom30.cdn.network;

import com.nhom30.cdn.dao.AlertDAO;
import com.nhom30.cdn.dao.NodeDAO;
import com.nhom30.cdn.model.CdnNode;
import com.nhom30.cdn.websocket.CdnWebSocketEndpoint;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Kiểm tra định kỳ mỗi 3 giây: nếu EdgeNode quá 6 giây không gửi UDP Heartbeat
 * sẽ tự động chuyển OFFLINE, ghi bảng alerts và đẩy cảnh báo qua WebSocket.
 * Phụ trách chính: Võ Nguyễn Đăng Khôi.
 */
public class NodeHealthChecker {

    private final int timeoutSeconds;
    private final NodeDAO nodeDAO = new NodeDAO();
    private final AlertDAO alertDAO = new AlertDAO();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "node-health-checker");
        t.setDaemon(true);
        return t;
    });

    public NodeHealthChecker(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    public void start() {
        scheduler.scheduleAtFixedRate(this::checkNodes, 3, 3, TimeUnit.SECONDS);
        System.out.println("[HealthChecker] Đã khởi động (timeout = " + timeoutSeconds + "s).");
    }

    private void checkNodes() {
        try {
            List<CdnNode> timedOutNodes = nodeDAO.findTimedOutOnlineNodes(timeoutSeconds);
            for (CdnNode node : timedOutNodes) {
                nodeDAO.updateStatus(node.getNodeId(), "OFFLINE");
                String msg = "Node " + node.getNodeName() + " mất kết nối quá " + timeoutSeconds + " giây";
                long alertId = alertDAO.insert(node.getNodeId(), "CRITICAL", msg);

                Map<String, Object> alertData = new LinkedHashMap<>();
                alertData.put("alertId", alertId);
                alertData.put("nodeId", node.getNodeId());
                alertData.put("nodeName", node.getNodeName());
                alertData.put("severity", "CRITICAL");
                alertData.put("message", msg);
                CdnWebSocketEndpoint.broadcast("ALERT", alertData);

                Map<String, Object> statusData = new LinkedHashMap<>();
                statusData.put("nodeId", node.getNodeId());
                statusData.put("status", "OFFLINE");
                CdnWebSocketEndpoint.broadcast("NODE_STATUS", statusData);

                System.out.println("[HealthChecker] CRITICAL -> " + msg);
            }
        } catch (Exception e) {
            System.err.println("[HealthChecker] Lỗi kiểm tra sức khỏe node: " + e.getMessage());
        }
    }

    public void stop() {
        scheduler.shutdownNow();
        System.out.println("[HealthChecker] Đã dừng.");
    }
}
