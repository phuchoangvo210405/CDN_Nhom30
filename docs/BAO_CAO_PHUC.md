# TÀI LIỆU BÁO CÁO ĐỒ ÁN MÔN CMP180 — PHẦN CỦA VÕ HOÀNG PHÚC

- **Đề tài số 30:** Hệ thống Quản Lý Phân Phối Nội Dung (CDN) Thời Gian Thực
- **Môn học:** CMP180 – Lập trình mạng máy tính (HUTECH)
- **Thành viên phụ trách:** Võ Hoàng Phúc — MSSV: `2380610118` (Nhóm trưởng / Backend, CSDL 3NF & Phân quyền)

---

## 1. Kiến trúc tổng thể hệ thống

Hệ thống **CDN_Nhom30** áp dụng mô hình **Origin – Edge phân tán** kết hợp giám sát thời gian thực, gồm 2 thành phần chạy độc lập:

1. **Control & Origin Server (`Server` — Maven Web Application trên Apache Tomcat 10.1):**
   - Lưu trữ bản gốc nội dung (`origin_storage/`), tính mã băm toàn vẹn `SHA-256`, quản lý phiên bản (`version`) và thời gian sống cache (`ttl_seconds`) cho nội dung động.
   - Cung cấp hệ thống **REST API (`/api/*`)** có lớp lọc bảo mật RBAC (`AuthFilter`) và kết nối MySQL đa luồng qua **HikariCP**.
   - Vận hành các dịch vụ mạng chạy nền theo vòng đời Tomcat (`AppStartupListener`): `UdpHeartbeatServer` (UDP `9001`), `TcpContentServer` (TCP `9002`), `NodeHealthChecker` (kiểm tra timeout 6 giây) và `CdnWebSocketEndpoint` (`/ws/cdn`).
2. **Edge Node Simulator (`EdgeNode` — Maven Java Application):**
   - Mô phỏng các máy chủ biên đặt tại nhiều khu vực (`VN-HCM`, `VN-HN`, `SG`).
   - Gửi gói UDP Heartbeat định kỳ 2 giây (chế độ `--sim` và `--real`), giữ kênh TCP nhận file nén GZIP + kiểm tra `SHA-256` + lưu cache kèm file `.meta` TTL, và sinh lưu lượng truy cập HIT/MISS (`TrafficSimulator`).

```mermaid
flowchart TD
    Browser["Dashboard Web UI (Bootstrap 5 + Chart.js)"]
    Server["Origin & Control Server (Tomcat 10.1)"]
    DB[("MySQL - QuanLyCDN (3NF - 9 bảng)")]
    Origin[("Origin Storage (origin_storage/)")]
    N1["Edge-HCM-01 (VN-HCM)"]
    N2["Edge-HN-01 (VN-HN)"]
    N3["Edge-SG-01 (SG)"]

    Browser -- "HTTP REST API (/api/*) + Session RBAC" --> Server
    Browser <-- "WebSocket Realtime (/ws/cdn)" --> Server
    Server -- "JDBC + HikariCP Pool" --> DB
    Server -- "Java I/O + SHA-256" --> Origin
    N1 & N2 & N3 -- "UDP 9001: Heartbeat 2s & ACCESS_LOG" --> Server
    Server -- "TCP 9002: Push GZIP + SHA-256 / ACK" --> N1 & N2 & N3
```

---

## 2. Thiết kế Cơ sở dữ liệu đạt chuẩn 3NF (9 bảng)

### 2.1. Sơ đồ quan hệ thực thể (ERD)

```mermaid
erDiagram
    roles ||--o{ users : "has"
    regions ||--o{ nodes : "contains"
    nodes ||--o{ node_cache : "caches"
    contents ||--o{ node_cache : "cached_on"
    nodes ||--o{ metrics : "records"
    nodes ||--o{ access_logs : "serves"
    contents ||--o{ access_logs : "requested_in"
    nodes ||--o{ alerts : "triggers"

    roles {
        INT role_id PK
        VARCHAR role_name UK
        VARCHAR description
    }

    users {
        INT user_id PK
        VARCHAR username UK
        VARCHAR password_hash
        VARCHAR full_name
        INT role_id FK
        TIMESTAMP created_at
    }

    regions {
        INT region_id PK
        VARCHAR region_code UK
        VARCHAR region_name
        VARCHAR country
    }

    nodes {
        INT node_id PK
        VARCHAR node_name
        VARCHAR ip_address
        INT port
        INT region_id FK
        ENUM status
        TIMESTAMP last_heartbeat
        TIMESTAMP created_at
    }

    contents {
        INT content_id PK
        VARCHAR file_name UK
        VARCHAR stored_path
        VARCHAR content_type
        BIGINT file_size
        CHAR checksum_sha256
        TINYINT is_dynamic
        INT ttl_seconds
        INT version
        TIMESTAMP updated_at
    }

    node_cache {
        INT node_id PK, FK
        INT content_id PK, FK
        ENUM cache_status
        TIMESTAMP synced_at
    }

    metrics {
        BIGINT metric_id PK
        INT node_id FK
        DECIMAL cpu_usage
        DECIMAL ram_usage
        DECIMAL bandwidth_mbps
        INT latency_ms
        TIMESTAMP recorded_at
    }

    access_logs {
        BIGINT log_id PK
        INT node_id FK
        INT content_id FK
        VARCHAR client_ip
        TINYINT cache_hit
        INT response_time_ms
        BIGINT bytes_sent
        TIMESTAMP accessed_at
    }

    alerts {
        BIGINT alert_id PK
        INT node_id FK
        ENUM severity
        VARCHAR message
        TINYINT is_resolved
        TIMESTAMP created_at
    }
```

### 2.2. Chứng minh CSDL `QuanLyCDN` đạt chuẩn 3NF

1. **Đạt chuẩn 1NF (First Normal Form):**
   - Mọi bảng đều có khóa chính xác định duy nhất từng bản ghi (`PRIMARY KEY`).
   - Tất cả các cột đều lưu giá trị nguyên tố (atomic), không có thuộc tính đa trị hay lặp nhóm (ví dụ: không gộp danh sách file đã cache hay lịch sử CPU thành 1 chuỗi JSON/CSV trong bảng `nodes`).
2. **Đạt chuẩn 2NF (Second Normal Form):**
   - 8/9 bảng có khóa chính đơn 1 cột nên hiển nhiên không tồn tại phụ thuộc bộ phận.
   - Bảng trung gian **`node_cache`** có khóa chính kết hợp `(node_id, content_id)`. Hai thuộc tính không khóa `cache_status` và `synced_at` phụ thuộc **đầy đủ** vào cả `node_id` lẫn `content_id` (trạng thái đồng bộ của đúng nội dung đó trên đúng node đó).
3. **Đạt chuẩn 3NF (Third Normal Form — loại bỏ hoàn toàn phụ thuộc bắc cầu):**
   - **Tách `roles` khỏi `users`:** Thuộc tính `description` phụ thuộc vào `role_name`, không phụ thuộc trực tiếp `user_id`. Nếu để chung trong `users` sẽ lặp dữ liệu và gây dị thường cập nhật.
   - **Tách `regions` khỏi `nodes`:** Các thuộc tính `region_name`, `country` phụ thuộc vào `region_code` (phụ thuộc bắc cầu qua `region_id`). Tách riêng giúp mở rộng hàng trăm Edge Node cùng khu vực mà không dư thừa.
   - **Tách `metrics`, `access_logs`, `alerts` khỏi `nodes` và `contents`:** Dữ liệu chuỗi thời gian và nhật ký phát sinh liên tục chỉ lưu khóa ngoại `node_id` / `content_id`, không lặp lại `node_name`, `file_name` hay `file_size`.

### 2.3. Tối ưu truy vấn & an toàn đa luồng CSDL
- **Chỉ mục (Indexes):** Tạo các chỉ mục ghép `idx_nodes_status_hb(status, last_heartbeat)`, `idx_metrics_node_time(node_id, recorded_at)`, `idx_logs_node_content(node_id, content_id)` và `idx_alerts_resolved_time(is_resolved, created_at)` giúp truy vấn realtime và thống kê `ReportServlet` nhanh ngay cả khi dữ liệu log lớn.
- **Ràng buộc toàn vẹn:** Toàn bộ quan hệ con (`node_cache`, `metrics`, `access_logs`, `alerts`) dùng `ON DELETE CASCADE`; bảng `nodes` có ràng buộc `UNIQUE(ip_address, port)`.
- **Connection Pool (`HikariCP`):** Do đồng thời có nhiều luồng Tomcat HTTP, luồng worker UDP Heartbeat (8 luồng), luồng phân phối TCP (8 luồng) và `NodeHealthChecker` cùng đọc/ghi MySQL, hệ thống sử dụng `HikariDataSource` (tối đa 15 kết nối) kết hợp `PreparedStatement` và `try-with-resources` để tránh rò rỉ kết nối và chống SQL Injection.

---

## 3. Thiết kế Bảo mật & Phân quyền quản trị (RBAC)

- **Mã hóa mật khẩu:** Sử dụng thuật toán **BCrypt** (`jBCrypt`, cost factor `10`, kèm salt ngẫu nhiên). Khi khởi động lần đầu, `AppStartupListener` tự động chuyển đổi mật khẩu khởi tạo sang hash BCrypt `$2a$10$...`. Trường `passwordHash` trong lớp `User` được đánh dấu `transient` nên không bao giờ bị trả về trong JSON API.
- **Quản lý phiên (`HttpSession`):** Sau khi đăng nhập thành công (`POST /api/auth/login`), đối tượng `User` (kèm `roleName`) được lưu trong `HttpSession` (timeout 60 phút).
- **Lọc tập trung (`AuthFilter` gắn `@WebFilter("/api/*")`):**
  - Mọi request `/api/*` (ngoại trừ `/api/auth/login` và `/api/auth/logout`) chưa có session hợp lệ đều bị chặn với **HTTP `401 Unauthorized`**.
  - Request đã đăng nhập nhưng không đủ vai trò bị chặn ở tầng Server với **HTTP `403 Forbidden`** (bảo vệ độc lập với giao diện Frontend).

### Ma trận phân quyền RBAC

| Nhóm chức năng / Endpoint | `ADMIN` | `OPERATOR` | `VIEWER` |
| --- | :---: | :---: | :---: |
| `POST /api/auth/login`, `/logout`, `GET /api/auth/me` | ✅ | ✅ | ✅ |
| `GET /api/nodes`, `/api/regions`, `/api/roles` | ✅ | ✅ | ✅ |
| `POST /api/nodes`, `DELETE /api/nodes?id=X` | ✅ | ❌ (`403`) | ❌ (`403`) |
| `GET/POST/DELETE /api/users` | ✅ | ❌ (`403`) | ❌ (`403`) |
| `GET /api/contents`, `/api/alerts`, `/api/reports/*` | ✅ | ✅ | ✅ |
| `POST /api/contents/upload`, `/distribute`, `DELETE /api/contents` | ✅ | ✅ | ❌ (`403`) |
| `POST /api/alerts/resolve` | ✅ | ✅ | ❌ (`403`) |

---

## 4. Đặc tả toàn bộ REST API (20 Endpoints)

| STT | Method | Endpoint | Quyền | Mô tả ngắn |
| :-: | :---: | --- | :---: | --- |
| 1 | `POST` | `/api/auth/login` | Public | Xác thực BCrypt, khởi tạo `HttpSession` |
| 2 | `POST` | `/api/auth/logout` | Public | Hủy `HttpSession` hiện tại |
| 3 | `GET` | `/api/auth/me` | All | Trả thông tin người dùng & vai trò đang đăng nhập |
| 4 | `GET` | `/api/regions` | All | Lấy danh sách khu vực địa lý (`VN-HCM`, `VN-HN`, `SG`) |
| 5 | `GET` | `/api/roles` | All | Lấy danh sách vai trò phân quyền |
| 6 | `GET` | `/api/nodes` | All | Danh sách Edge Node kèm khu vực & metric mới nhất |
| 7 | `POST` | `/api/nodes` | `ADMIN` | Thêm Edge Node mới (trả `409` nếu trùng IP:Port) |
| 8 | `DELETE` | `/api/nodes?id=X` | `ADMIN` | Xóa Edge Node theo ID |
| 9 | `GET` | `/api/users` | `ADMIN` | Lấy danh sách tài khoản (ẩn mật khẩu) |
| 10 | `POST` | `/api/users` | `ADMIN` | Tạo tài khoản mới (băm BCrypt, trả `409` nếu trùng username) |
| 11 | `DELETE` | `/api/users?id=X` | `ADMIN` | Xóa tài khoản (chặn tự xóa chính mình — trả `400`) |
| 12 | `GET` | `/api/contents` | All | Danh sách nội dung trên Origin kèm trạng thái `node_cache` |
| 13 | `POST` | `/api/contents/upload` | `ADMIN`, `OPERATOR` | Upload file (`@MultipartConfig`), tính SHA-256, tăng `version` & đánh dấu `OUTDATED` nếu cập nhật bản mới |
| 14 | `POST` | `/api/contents/distribute` | `ADMIN`, `OPERATOR` | Đánh dấu `PENDING` cho node `ONLINE` và đẩy bất đồng bộ qua `TcpContentServer` |
| 15 | `DELETE` | `/api/contents?id=X` | `ADMIN`, `OPERATOR` | Xóa metadata DB, xóa file trên `origin_storage/` và broadcast `CONTENT_DELETED` |
| 16 | `GET` | `/api/alerts?limit=50` | All | Lấy lịch sử cảnh báo gần nhất |
| 17 | `POST` | `/api/alerts/resolve` | `ADMIN`, `OPERATOR` | Đánh dấu đã xử lý cảnh báo (`is_resolved = 1`) |
| 18 | `GET` | `/api/reports/summary` | All | Tổng lượt truy cập, tỷ lệ HIT/MISS, latency TB HIT vs MISS, Top 5 nội dung |
| 19 | `GET` | `/api/reports/traffic-by-region` | All | Thống kê lưu lượng, tỷ lệ HIT/MISS và latency theo từng khu vực |
| 20 | `GET` | `/api/reports/metrics?nodeId=1&limit=30` | All | Lịch sử thông số hiệu suất theo chiều thời gian tăng dần cho Chart.js |

---

## 5. Bộ câu hỏi vấn đáp & gợi ý trả lời (cho Võ Hoàng Phúc)

1. **Hỏi: Tại sao thiết kế CSDL của nhóm đạt chuẩn 3NF?**
   - *Đáp:* Nhóm tách `roles` khỏi `users` và `regions` khỏi `nodes` để loại bỏ phụ thuộc bắc cầu; bảng trung gian `node_cache` dùng khóa chính kép `(node_id, content_id)` đảm bảo đạt 2NF; các dữ liệu phát sinh theo thời gian (`metrics`, `access_logs`, `alerts`) được tách thành bảng riêng chỉ tham chiếu bằng khóa ngoại.
2. **Hỏi: Nhiều Edge Node gửi Heartbeat liên tục cùng lúc, làm sao JDBC không bị lỗi đụng độ hoặc treo kết nối?**
   - *Đáp:* Server không dùng 1 `Connection` tĩnh dùng chung mà dùng **HikariCP Connection Pool** (15 kết nối); mỗi truy vấn DAO đều mượn và tự trả kết nối qua `try-with-resources`, đồng thời dùng `PreparedStatement` chống SQL Injection.
3. **Hỏi: Nếu tài khoản `VIEWER` dùng Postman gọi thẳng API `POST /api/nodes` hoặc `POST /api/contents/upload` thì có vượt qua được không?**
   - *Đáp:* Không. Việc ẩn nút trên Dashboard chỉ để tiện giao diện; toàn bộ quyền truy cập được kiểm tra bắt buộc tại tầng Backend trong `AuthFilter` (`@WebFilter("/api/*")`), trả về `401` nếu chưa đăng nhập và `403 Forbidden` nếu sai vai trò.
4. **Hỏi: Hệ thống xử lý nội dung động khác nội dung tĩnh như thế nào ở phía Origin Server?**
   - *Đáp:* Bảng `contents` lưu cờ `is_dynamic`, thời gian sống `ttl_seconds` và `version`. Khi upload lại cùng tên file (nội dung động thay đổi), Server tự tăng `version`, tính lại `checksum_sha256`, cập nhật toàn bộ bản ghi cũ trong `node_cache` sang trạng thái `OUTDATED` để đồng bộ bản mới xuống các Edge Node.
5. **Hỏi: Vì sao khi upload và bấm Phân phối, trình duyệt không bị đơ dù có nhiều Edge Node?**
   - *Đáp:* `ContentServlet` chỉ cập nhật trạng thái `PENDING` vào CSDL rồi giao việc nén GZIP và gửi TCP cho `TcpContentServer.distributeContentAsync(...)` chạy bất đồng bộ trên `ExecutorService`, trả HTTP `200` ngay cho người dùng; kết quả `SYNCED`/`FAILED` của từng node sẽ tự cập nhật ngược lên màn hình qua WebSocket `SYNC_STATUS`.
