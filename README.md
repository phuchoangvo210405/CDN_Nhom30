# CDN_Nhom30 — Hệ thống Quản Lý Phân Phối Nội Dung (CDN) Thời Gian Thực

Đề tài số 30 — Môn **CMP180: Lập trình mạng máy tính (HUTECH)**

## Thành viên nhóm
| STT | MSSV | Họ và tên | Nhánh Git | Phụ trách chính |
| --- | --- | --- | --- | --- |
| 1 | 2380610118 | Võ Hoàng Phúc | `phuc` | Nhóm trưởng, CSDL 3NF, JDBC/DAO, Phân quyền RBAC, Origin & REST API |
| 2 | 2380601109 | Võ Nguyễn Đăng Khôi | `khoi` | Core Network (UDP Heartbeat, TCP + GZIP + SHA-256, Multithreading, EdgeNode) |
| 3 | 2380601035 | Nguyễn Trọng Khánh | `khanh` | WebSocket realtime (`/ws/cdn`), Dashboard UI, Biểu đồ Chart.js, Báo cáo |

## Cấu trúc thư mục
```text
CDN_Nhom30/
├── database/QuanLyCDN.sql   # Script CSDL chuẩn 3NF (9 bảng + dữ liệu mẫu)
├── scripts/                 # Script test RBAC (test-backend-api.ps1) & mở 3 EdgeNode (run-3-nodes.bat)
├── Server/                  # Maven Web Application (chạy trên Apache Tomcat 10.1+)
└── EdgeNode/                # Maven Java Application (mô phỏng các máy chủ biên CDN)
```

## Hướng dẫn cài đặt & chạy trên Apache NetBeans 32

### 1. Chuẩn bị CSDL (MySQL / WampServer)
1. Bật **WampServer** (chờ icon chuyển **màu xanh lá**) và kiểm tra cổng MySQL (`3306` hoặc `3307`).
2. Mở **phpMyAdmin** (hoặc MySQL Workbench) → tab **Import** → chọn file `database/QuanLyCDN.sql` → bấm **Go** để tạo database `QuanLyCDN`.
3. Kiểm tra file `Server/src/main/resources/db.properties` (nếu chưa có thì copy từ `db.properties.example`) và điền đúng `db.port`, `db.user`, `db.password` của máy mình.

### 2. Gắn Apache Tomcat 10.1+ vào NetBeans
1. Mở NetBeans (`netbeans64.exe`).
2. Vào tab **Services** → chuột phải **Servers** → **Add Server...** → chọn **Apache Tomcat or TomEE**.
3. Trỏ *Server Location* tới thư mục giải nén `apache-tomcat-10.1.63`.

### 3. Mở & chạy 2 Project
1. Trong NetBeans: **File → Open Project...** → mở cả 2 thư mục `Server` và `EdgeNode`.
2. Chuột phải project `Server` → **Properties → Run** → chọn server là **Apache Tomcat 10.1.63**, Context Path là `/Server` (hoặc `/cdn`).
3. Chuột phải `Server` → **Clean and Build**, sau đó bấm **Run**.
   - Truy cập Dashboard: `http://localhost:8080/Server/login.html`
   - Tài khoản mẫu (mật khẩu mặc định `123456`, tự động mã hóa BCrypt khi khởi động lần đầu):
     - `admin` / `123456` (Toàn quyền)
     - `operator` / `123456` (Upload/Phân phối nội dung, xử lý cảnh báo)
     - `viewer` / `123456` (Chỉ xem)
4. Chạy mô phỏng các Edge Node (`EdgeNodeApp` — truyền tham số `<nodeId> <nodeName> [serverHost] [--sim|--real]`):
   - **Test trên 1 máy (dữ liệu mô phỏng, mặc định `--sim`):**
     - Node 1 (HCM): `1 Edge-HCM-01 127.0.0.1`
     - Node 2 (HN): `2 Edge-HN-01 127.0.0.1`
     - Node 3 (SG): `3 Edge-SG-01 127.0.0.1`
   - **Demo nhiều máy trong cùng mạng LAN (đọc CPU/RAM/Latency/Bandwidth thật, thêm `--real`):**
     - Node 1: `1 Edge-HCM-01 <IP_MAY_SERVER> --real`
     - Node 2: `2 Edge-HN-01 <IP_MAY_SERVER> --real`
     - Node 3: `3 Edge-SG-01 <IP_MAY_SERVER> --real`
5. Chạy mô phỏng lưu lượng truy cập Cache HIT/MISS (`TrafficSimulator` — sau khi đã Upload & Phân phối file):
   - Tham số: `<nodeId> [serverHost] [udpPort] [requestCount] [intervalMs]`
   - Ví dụ: `1 127.0.0.1 9001 30 400`

## Quy ước làm việc Git
- Không push trực tiếp lên `main`.
- Mỗi thành viên làm trên nhánh riêng (`phuc`, `khoi`, `khanh`), test chạy ổn rồi tạo Pull Request để Nhóm trưởng merge vào `main`.
