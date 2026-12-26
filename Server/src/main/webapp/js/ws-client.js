/**
 * WebSocket Client quản lý kết nối realtime tới /ws/cdn (Phụ trách chính: Nguyễn Trọng Khánh).
 * - Tự động xác định giao thức ws:// / wss:// và context path (/Server/ws/cdn).
 * - Tự reconnect theo backoff khi mất kết nối.
 * - Gửi PING định kỳ đo RTT WebSocket và giữ phiên hoạt động.
 */
(function (global) {
    "use strict";

    class CdnWebSocketClient {
        constructor(options = {}) {
            this.pingIntervalMs = options.pingIntervalMs || 10000;
            this.maxReconnectDelayMs = options.maxReconnectDelayMs || 5000;
            this.ws = null;
            this.reconnectAttempts = 0;
            this.reconnectTimer = null;
            this.pingTimer = null;
            this.lastPingSentAt = 0;
            this.manualClose = false;

            this.listeners = new Map();
            this.statusHandlers = [];
        }

        buildUrl() {
            const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
            const pathname = window.location.pathname;
            const lastSlash = pathname.lastIndexOf("/");
            const basePath = lastSlash > 0 ? pathname.substring(0, lastSlash) : "";
            return `${proto}//${window.location.host}${basePath}/ws/cdn`;
        }

        on(eventType, handler) {
            if (!this.listeners.has(eventType)) {
                this.listeners.set(eventType, []);
            }
            this.listeners.get(eventType).push(handler);
        }

        onStatusChange(handler) {
            this.statusHandlers.push(handler);
        }

        emitStatus(state, meta = {}) {
            this.statusHandlers.forEach((fn) => {
                try {
                    fn(state, meta);
                } catch (err) {
                    console.error("[WS] Status handler error:", err);
                }
            });
        }

        connect() {
            this.manualClose = false;
            if (this.reconnectTimer) {
                clearTimeout(this.reconnectTimer);
                this.reconnectTimer = null;
            }
            if (this.ws && (this.ws.readyState === WebSocket.OPEN || this.ws.readyState === WebSocket.CONNECTING)) {
                return;
            }

            const url = this.buildUrl();
            this.emitStatus("CONNECTING", { url });

            try {
                this.ws = new WebSocket(url);
            } catch (err) {
                console.error("[WS] Không khởi tạo được WebSocket:", err);
                this.scheduleReconnect();
                return;
            }

            this.ws.onopen = () => {
                this.reconnectAttempts = 0;
                this.emitStatus("CONNECTED", { url });
                this.startHeartbeatPing();
                this.sendPing();
            };

            this.ws.onmessage = (event) => {
                let msg;
                try {
                    msg = JSON.parse(event.data);
                } catch (err) {
                    console.warn("[WS] Bản tin không phải JSON hợp lệ:", event.data);
                    return;
                }

                if (msg.type === "PONG") {
                    const rtt = this.lastPingSentAt > 0 ? Math.max(1, Date.now() - this.lastPingSentAt) : null;
                    this.emitStatus("PONG", { rtt, data: msg.data });
                    return;
                }

                const handlers = this.listeners.get(msg.type) || [];
                handlers.forEach((fn) => {
                    try {
                        fn(msg.data, msg);
                    } catch (err) {
                        console.error(`[WS] Lỗi xử lý sự kiện ${msg.type}:`, err);
                    }
                });

                const wildcardHandlers = this.listeners.get("*") || [];
                wildcardHandlers.forEach((fn) => {
                    try {
                        fn(msg);
                    } catch (err) {
                        console.error("[WS] Wildcard handler error:", err);
                    }
                });
            };

            this.ws.onerror = () => {
                this.emitStatus("ERROR", { url });
            };

            this.ws.onclose = () => {
                this.stopHeartbeatPing();
                if (!this.manualClose) {
                    this.scheduleReconnect();
                } else {
                    this.emitStatus("CLOSED", { url });
                }
            };
        }

        send(payload) {
            if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
                return false;
            }
            const text = typeof payload === "string" ? payload : JSON.stringify(payload);
            this.ws.send(text);
            return true;
        }

        sendPing() {
            this.lastPingSentAt = Date.now();
            return this.send({ action: "PING" });
        }

        subscribeNode(nodeId) {
            return this.send({ action: "SUBSCRIBE", nodeId: nodeId || null });
        }

        startHeartbeatPing() {
            this.stopHeartbeatPing();
            this.pingTimer = setInterval(() => {
                this.sendPing();
            }, this.pingIntervalMs);
        }

        stopHeartbeatPing() {
            if (this.pingTimer) {
                clearInterval(this.pingTimer);
                this.pingTimer = null;
            }
        }

        scheduleReconnect() {
            this.reconnectAttempts += 1;
            const delay = Math.min(1500 * this.reconnectAttempts, this.maxReconnectDelayMs);
            this.emitStatus("RECONNECTING", { attempt: this.reconnectAttempts, delayMs: delay });
            this.reconnectTimer = setTimeout(() => this.connect(), delay);
        }

        disconnect() {
            this.manualClose = true;
            this.stopHeartbeatPing();
            if (this.reconnectTimer) {
                clearTimeout(this.reconnectTimer);
                this.reconnectTimer = null;
            }
            if (this.ws) {
                this.ws.close();
            }
        }
    }

    global.CdnWebSocketClient = CdnWebSocketClient;
})(window);
