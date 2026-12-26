# Hợp đồng giao tiếp hệ thống (CDN_Nhom30)

Tài liệu này chốt chung toàn bộ **REST API**, **WebSocket Event**, và **Giao thức UDP/TCP** để Phúc, Khôi và Khánh làm song song không bị lệch định dạng dữ liệu.

---

## 1. Cấu hình Cổng (Ports)
| Dịch vụ | Giao thức | Cổng mặc định | Mô tả |
| --- | --- | :---: | --- |
| Tomcat Web / REST / WebSocket | HTTP / WS | `8080` | Context path: `/Server` |
| Heartbeat & Access Log Server | UDP | `9001` | Nhận nhịp tim + thông số CPU/RAM/BW/Latency (mỗi 2s) và gói `ACCESS_LOG` từ EdgeNode |
| Content Distribution Server | TCP | `9002` | Kết nối đồng bộ file (GZIP + SHA-256) từ Server xuống EdgeNode |

---

## 2. REST API (Phúc xây dựng — Khánh gọi từ Dashboard)
Mọi API dưới `/api/*` (trừ `/api/auth/login`) đều yêu cầu đã đăng nhập (`HttpSession`).
- Chưa đăng nhập → HTTP `401` `{"success": false, "message": "Chưa đăng nhập"}`
- Không đủ quyền → HTTP `403` `{"success": false, "message": "Không có quyền thực hiện"}`

### 2.1. Xác thực & Phân quyền (`AuthServlet`)
- `POST /api/auth/login`
  - Request JSON: `{"username": "admin", "password": "123456"}`
  - Response `200`: `{"success": true, "data": {"userId": 1, "username": "admin", "fullName": "Võ Hoàng Phúc", "role": "ADMIN"}}`
- `POST /api/auth/logout` → Hủy session
- `GET /api/auth/me` → Lấy thông tin người dùng đang đăng nhập

### 2.2. Quản lý Khu vực & Edge Node (`RegionServlet`, `NodeServlet`)
- `GET /api/regions` (`ADMIN`, `OPERATOR`, `VIEWER`) → Danh sách khu vực (`regionId`, `regionCode`, `regionName`, `country`) dùng cho form Thêm Node.
- `GET /api/nodes` (`ADMIN`, `OPERATOR`, `VIEWER`) → Danh sách tất cả Edge Node kèm `regionCode`, `status`, `lastHeartbeat`, và thông số metric mới nhất.
- `POST /api/nodes` (`ADMIN`) → Thêm Edge Node mới:
  - Request JSON: `{"nodeName": "Edge-DN-01", "ipAddress": "127.0.0.1", "port": 9104, "regionId": 1}`
- `DELETE /api/nodes?id=4` (`ADMIN`) → Xóa Edge Node

### 2.2b. Quản lý Tài khoản & Vai trò (`RoleServlet`, `UserServlet`)
- `GET /api/roles` (`ADMIN`, `OPERATOR`, `VIEWER`) → Danh sách 3 vai trò (`roleId`, `roleName`, `description`) phục vụ dropdown Tạo tài khoản.
- `GET /api/users` (`ADMIN`) → Danh sách tài khoản (ẩn `passwordHash`, kèm `roleName`).
- `POST /api/users` (`ADMIN`) → Tạo tài khoản mới (tự băm BCrypt):
  - Request JSON: `{"username": "op2", "password": "123456", "fullName": "Nguyễn Văn A", "role": "OPERATOR"}` (hỗ trợ truyền `roleId` hoặc `role`: `ADMIN`/`OPERATOR`/`VIEWER`).
- `DELETE /api/users?id=4` (`ADMIN`) → Xóa tài khoản (chặn tự xóa tài khoản đang đăng nhập).

### 2.3. Quản lý & Phân phối nội dung (`ContentServlet`)
- `GET /api/contents` (`ADMIN`, `OPERATOR`, `VIEWER`) → Danh sách nội dung trên Origin + trạng thái đồng bộ ở các node.
- `POST /api/contents/upload` (`ADMIN`, `OPERATOR`) — `multipart/form-data`
  - Fields: `file` (File), `isDynamic` (`true`/`false`), `ttlSeconds` (int, mặc định `300`)
  - Tự động lưu file vào `origin_storage/`, tính `checksumSha256`, tăng `version` nếu trùng tên file.
- `POST /api/contents/distribute` (`ADMIN`, `OPERATOR`)
  - Request JSON: `{"contentId": 1}`
  - Đánh dấu `PENDING` trong `node_cache` cho các node `ONLINE` và đẩy bất đồng bộ qua `TcpContentServer`.
- `DELETE /api/contents?id=1` (hoặc `DELETE /api/contents/1`) (`ADMIN`, `OPERATOR`)
  - Xóa metadata trong CSDL, xóa file vật lý trên `origin_storage/` và broadcast sự kiện `CONTENT_DELETED`.

### 2.4. Cảnh báo (`AlertServlet`)
- `GET /api/alerts` (`ADMIN`, `OPERATOR`, `VIEWER`) → Danh sách cảnh báo mới nhất (mặc định 50 dòng).
- `POST /api/alerts/resolve` (`ADMIN`, `OPERATOR`)
  - Request JSON: `{"alertId": 5}` → Đánh dấu đã xử lý (`is_resolved = 1`).

### 2.5. Báo cáo & Phân tích lưu lượng (`ReportServlet`)
- `GET /api/reports/summary` (`ADMIN`, `OPERATOR`, `VIEWER`)
  - Response JSON:
    ```json
    {
      "success": true,
      "data": {
        "totalRequests": 120,
        "cacheHits": 96,
        "cacheMisses": 24,
        "hitRatePercent": 80.0,
        "totalBytesSent": 52428800,
        "avgHitLatencyMs": 14.5,
        "avgMissLatencyMs": 88.2,
        "topContents": [
          {"contentId": 1, "fileName": "banner.jpg", "requestCount": 45, "bytesSent": 10485760}
        ]
      }
    }
    ```

- `GET /api/reports/traffic-by-region` (`ADMIN`, `OPERATOR`, `VIEWER`) → Thống kê `totalRequests`, `cacheHits`, `cacheMisses`, `hitRatePercent`, `totalBytesSent`, `avgLatencyMs` theo từng khu vực (`VN-HCM`, `VN-HN`, `SG`).
- `GET /api/reports/metrics?nodeId=1&limit=30` (`ADMIN`, `OPERATOR`, `VIEWER`) → Lịch sử N mẫu metric gần nhất của 1 node theo thứ tự thời gian tăng dần (dùng vẽ biểu đồ đường Chart.js).

---

## 3. WebSocket Realtime (Khánh xây dựng — Khôi & Phúc gọi `broadcast`)
- **URL:** `ws://localhost:8080/Server/ws/cdn`
- **Cấu trúc bản tin JSON thống nhất:**
  ```json
  {
    "type": "METRIC_UPDATE | SYNC_STATUS | ALERT | NODE_STATUS | ACCESS_LOG | CONTENT_DELETED",
    "timestamp": 1734840600000,
    "data": {}
  }
  ```
- **Các loại `type`:**
  1. `METRIC_UPDATE`: `{"nodeId": 1, "nodeName": "Edge-HCM-01", "status": "ONLINE", "cpu": 42.5, "ram": 61.0, "bandwidth": 120.4, "latency": 18}`
  2. `SYNC_STATUS`: `{"nodeId": 1, "contentId": 2, "fileName": "video.mp4", "cacheStatus": "SYNCED"}`
  3. `ALERT`: `{"alertId": 10, "nodeId": 2, "nodeName": "Edge-HN-01", "severity": "CRITICAL | WARNING", "message": "Node mất kết nối quá 6 giây"}`
  4. `NODE_STATUS`: `{"nodeId": 2, "status": "OFFLINE"}`
  5. `ACCESS_LOG`: `{"nodeId": 1, "contentId": 2, "clientIp": "192.168.1.45", "cacheHit": true, "responseTimeMs": 14, "bytesSent": 1048576}` (Dashboard lắng nghe để cập nhật biểu đồ HIT/MISS realtime)
  6. `CONTENT_DELETED`: `{"contentId": 2, "fileName": "video.mp4"}`

---

## 4. Giao thức Mạng (Khôi xây dựng — Tích hợp với DAO của Phúc)

### 4.1. UDP Heartbeat (Port `9001`)
EdgeNode gửi Datagram UTF-8 JSON mỗi **2 giây**:
```json
{
  "nodeId": 1,
  "cpu": 42.5,
  "ram": 61.0,
  "bandwidth": 120.4,
  "latency": 18,
  "timestamp": 1734840600000
}
```
Khi `UdpHeartbeatServer` nhận gói Heartbeat:
1. Gọi `NodeDAO.updateHeartbeat(nodeId)` → đặt `status = 'ONLINE'`, `last_heartbeat = NOW()`.
2. Gọi `MetricDAO.insert(...)` → lưu vào bảng `metrics`.
3. Gọi `CdnWebSocketEndpoint.broadcast("METRIC_UPDATE", payload)`.
4. Nếu `cpu > 90%` hoặc `latency > 200ms` → tạo cảnh báo `WARNING` (có cooldown **30 giây** mỗi node/loại cảnh báo để tránh spam) và broadcast `ALERT`.

Gói UDP `ACCESS_LOG` (do `TrafficSimulator` gửi tới cổng `9001`):
```json
{
  "type": "ACCESS_LOG",
  "nodeId": 1,
  "contentId": 1,
  "clientIp": "192.168.1.45",
  "cacheHit": true,
  "responseTimeMs": 15,
  "bytesSent": 1048576
}
```
Khi nhận gói `ACCESS_LOG`, Server lưu vào bảng `access_logs` và broadcast sự kiện WebSocket `ACCESS_LOG`.

### 4.2. Phát hiện Node lỗi (`NodeHealthChecker`)
- Chạy định kỳ mỗi **3 giây** bằng `ScheduledExecutorService`.
- Gọi `NodeDAO.findTimedOutOnlineNodes(6)` (quá 6 giây không có heartbeat).
- Với mỗi node bị timeout:
  1. `NodeDAO.updateStatus(nodeId, "OFFLINE")`
  2. `AlertDAO.insert(nodeId, "CRITICAL", "Node mất kết nối quá 6 giây")`
  3. `CdnWebSocketEndpoint.broadcast("ALERT", ...)` và `broadcast("NODE_STATUS", ...)`

### 4.3. TCP Phân phối nội dung (Port `9002`)
1. Khi EdgeNode khởi động, mở TCP Socket kết nối tới `Server:9002` và gửi dòng đăng ký: `REGISTER <nodeId>\n`.
2. Khi Server phân phối file (`TcpContentServer.distributeContent(content, file)`):
   - Gửi header JSON (1 dòng kết thúc bằng `\n`):
     `{"contentId": 1, "fileName": "demo.txt", "checksumSha256": "...", "isDynamic": false, "ttlSeconds": 300, "version": 1, "compressedLength": 1234}`
   - Gửi tiếp luồng byte file đã nén bằng `GZIPOutputStream` (buffer 8KB–16KB).
3. EdgeNode giải nén bằng `GZIPInputStream`, lưu vào thư mục `edge_cache/node_<id>/`, tính lại SHA-256:
   - Khớp → gửi phản hồi `ACK <contentId> SYNCED\n`
   - Lỗi → gửi phản hồi `ACK <contentId> FAILED\n`
4. Server cập nhật `NodeCacheDAO.upsertStatus(...)` và gọi `CdnWebSocketEndpoint.broadcast("SYNC_STATUS", ...)`.

### 4.4. Chuẩn gói lệnh Cache Purge qua TCP (để Khôi mở rộng khi xóa nội dung trên Origin)
- Khi Server gửi lệnh xóa cache chủ động xuống EdgeNode qua kênh TCP `9002`:
  - Header JSON (1 dòng kết thúc bằng `\n`):
    `{"action": "PURGE", "contentId": 1, "fileName": "demo.txt", "compressedLength": 0}`
  - *(Lưu ý: gói đẩy file mặc định có `"action": "PUSH"` hoặc bỏ trống `"action"` để tương thích ngược.)*
- Khi EdgeNode nhận `"action": "PURGE"`: xóa file `demo.txt` và `demo.txt.meta` trong `edge_cache/node_<id>/`, sau đó trả về `ACK <contentId> PURGED\n`.
