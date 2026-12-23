package com.nhom30.cdn.websocket;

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
 */
@ServerEndpoint("/ws/cdn")
public class CdnWebSocketEndpoint {

    private static final Set<Session> SESSIONS = new CopyOnWriteArraySet<>();

    @OnOpen
    public void onOpen(Session session) {
        SESSIONS.add(session);
        System.out.println("[WebSocket] Client kết nối: " + session.getId() + " (Tổng: " + SESSIONS.size() + ")");
    }

    @OnMessage
    public void onMessage(String message, Session session) {
        // TODO (Khánh): Xử lý tin nhắn ping/lọc dữ liệu từ Dashboard nếu cần
        if ("PING".equalsIgnoreCase(message)) {
            session.getAsyncRemote().sendText("{\"type\":\"PONG\",\"timestamp\":" + System.currentTimeMillis() + "}");
        }
    }

    @OnClose
    public void onClose(Session session) {
        SESSIONS.remove(session);
        System.out.println("[WebSocket] Client ngắt kết nối: " + session.getId());
    }

    @OnError
    public void onError(Session session, Throwable error) {
        SESSIONS.remove(session);
        System.err.println("[WebSocket] Lỗi phiên " + (session != null ? session.getId() : "?") + ": " + error.getMessage());
    }

    /**
     * Đẩy sự kiện realtime (METRIC_UPDATE, SYNC_STATUS, ALERT, NODE_STATUS) tới tất cả Dashboard đang mở.
     */
    public static void broadcast(String type, Object data) {
        if (SESSIONS.isEmpty()) {
            return;
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", type);
        envelope.put("timestamp", System.currentTimeMillis());
        envelope.put("data", data);
        String json = JsonUtil.toJson(envelope);

        for (Session session : SESSIONS) {
            if (session.isOpen()) {
                try {
                    session.getAsyncRemote().sendText(json);
                } catch (Exception e) {
                    System.err.println("[WebSocket] Gửi thất bại tới " + session.getId() + ": " + e.getMessage());
                }
            }
        }
    }
}
