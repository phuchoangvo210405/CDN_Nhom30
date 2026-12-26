package com.nhom30.cdn.websocket;

import com.nhom30.cdn.network.UdpHeartbeatServer;
import com.nhom30.cdn.util.JsonUtil;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnMessage;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * WebSocket Endpoint realtime cho Dashboard (Phụ trách chính: Nguyễn Trọng Khánh).
 * URL kết nối: ws://localhost:8080/Server/ws/cdn
 *
 * Hỗ trợ:
 * - Broadcast thread-safe các sự kiện theo CONTRACT.md:
 *   METRIC_UPDATE, SYNC_STATUS, ALERT, NODE_STATUS, ACCESS_LOG
 * - Xử lý lệnh từ client: PING (plain text hoặc JSON), SUBSCRIBE (lọc theo nodeId), STATUS
 */
@ServerEndpoint("/ws/cdn")
public class CdnWebSocketEndpoint {

    private static final String PROP_FILTER_NODE_ID = "filterNodeId";
    private static final Set<Session> SESSIONS = new CopyOnWriteArraySet<>();

    @OnOpen
    public void onOpen(Session session) {
        SESSIONS.add(session);
        System.out.println("[WebSocket] Client kết nối: " + session.getId() + " (Tổng: " + SESSIONS.size() + ")");

        Map<String, Object> welcome = new LinkedHashMap<>();
        welcome.put("sessionId", session.getId());
        welcome.put("onlineClients", SESSIONS.size());
        welcome.put("serverIp", UdpHeartbeatServer.detectLocalLanIp());
        sendToSession(session, buildEnvelope("CONNECTED", welcome));
    }

    @OnMessage
    public void onMessage(String message, Session session) {
        if (message == null) {
            return;
        }
        String trimmed = message.trim();
        if (trimmed.isEmpty()) {
            return;
        }

        if ("PING".equalsIgnoreCase(trimmed)) {
            sendPong(session);
            return;
        }

        if (trimmed.startsWith("{")) {
            try {
                ClientCommand cmd = JsonUtil.fromJson(trimmed, ClientCommand.class);
                if (cmd == null || cmd.action == null) {
                    return;
                }
                String action = cmd.action.trim().toUpperCase();
                switch (action) {
                    case "PING":
                        sendPong(session);
                        break;
                    case "SUBSCRIBE":
                        if (cmd.nodeId != null && cmd.nodeId > 0) {
                            session.getUserProperties().put(PROP_FILTER_NODE_ID, cmd.nodeId);
                        } else {
                            session.getUserProperties().remove(PROP_FILTER_NODE_ID);
                        }
                        Map<String, Object> subAck = new LinkedHashMap<>();
                        subAck.put("filterNodeId", session.getUserProperties().get(PROP_FILTER_NODE_ID));
                        sendToSession(session, buildEnvelope("SUBSCRIBED", subAck));
                        break;
                    case "STATUS":
                        Map<String, Object> status = new LinkedHashMap<>();
                        status.put("sessionId", session.getId());
                        status.put("onlineClients", SESSIONS.size());
                        status.put("filterNodeId", session.getUserProperties().get(PROP_FILTER_NODE_ID));
                        sendToSession(session, buildEnvelope("WS_STATUS", status));
                        break;
                    default:
                        break;
                }
            } catch (Exception e) {
                System.err.println("[WebSocket] Không parse được lệnh từ client " + session.getId() + ": " + e.getMessage());
            }
        }
    }

    @OnClose
    public void onClose(Session session) {
        SESSIONS.remove(session);
        System.out.println("[WebSocket] Client ngắt kết nối: " + session.getId() + " (Còn lại: " + SESSIONS.size() + ")");
    }

    @OnError
    public void onError(Session session, Throwable error) {
        if (session != null) {
            SESSIONS.remove(session);
        }
        System.err.println("[WebSocket] Lỗi phiên " + (session != null ? session.getId() : "?") + ": "
                + (error != null ? error.getMessage() : "unknown"));
    }

    /**
     * Số lượng Dashboard client đang mở kết nối WebSocket.
     */
    public static int getActiveSessionCount() {
        return SESSIONS.size();
    }

    /**
     * Đẩy sự kiện realtime (METRIC_UPDATE, SYNC_STATUS, ALERT, NODE_STATUS, ACCESS_LOG)
     * tới tất cả Dashboard đang mở. Đảm bảo thread-safe khi nhiều luồng UDP/TCP cùng gửi.
     */
    public static void broadcast(String type, Object data) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        String json = buildEnvelope(type, data);
        Integer eventNodeId = extractNodeId(data);
        boolean filterable = "METRIC_UPDATE".equals(type) || "ACCESS_LOG".equals(type);

        for (Session session : SESSIONS) {
            if (!session.isOpen()) {
                SESSIONS.remove(session);
                continue;
            }
            if (filterable && eventNodeId != null) {
                Object filterObj = session.getUserProperties().get(PROP_FILTER_NODE_ID);
                if (filterObj instanceof Integer && !filterObj.equals(eventNodeId)) {
                    continue;
                }
            }
            sendToSession(session, json);
        }
    }

    private static void sendPong(Session session) {
        Map<String, Object> pongData = new LinkedHashMap<>();
        pongData.put("onlineClients", SESSIONS.size());
        sendToSession(session, buildEnvelope("PONG", pongData));
    }

    private static String buildEnvelope(String type, Object data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", type);
        envelope.put("timestamp", System.currentTimeMillis());
        envelope.put("data", data);
        return JsonUtil.toJson(envelope);
    }

    private static Integer extractNodeId(Object data) {
        if (data instanceof Map<?, ?> map) {
            Object raw = map.get("nodeId");
            if (raw instanceof Number num) {
                return num.intValue();
            }
        }
        return null;
    }

    /**
     * Đồng bộ theo từng Session để tránh lỗi Tomcat TEXT_FULL_WRITING khi nhiều luồng gửi song song.
     */
    private static void sendToSession(Session session, String json) {
        synchronized (session) {
            if (!session.isOpen()) {
                SESSIONS.remove(session);
                return;
            }
            try {
                session.getBasicRemote().sendText(json);
            } catch (Exception e) {
                System.err.println("[WebSocket] Gửi thất bại tới " + session.getId() + ": " + e.getMessage());
                SESSIONS.remove(session);
            }
        }
    }

    private static class ClientCommand {
        String action;
        Integer nodeId;
    }
}
