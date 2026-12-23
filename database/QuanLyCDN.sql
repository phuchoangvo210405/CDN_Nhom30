-- ============================================================================
-- Đồ án CMP180 - Lập trình mạng máy tính (HUTECH) - Đề tài 30
-- Hệ thống Quản Lý Phân Phối Nội Dung (CDN) Thời Gian Thực
-- Cơ sở dữ liệu: QuanLyCDN (Thiết kế đạt chuẩn 3NF - 9 bảng)
-- ============================================================================

CREATE DATABASE IF NOT EXISTS QuanLyCDN
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE QuanLyCDN;

-- Xóa bảng theo thứ tự phụ thuộc khóa ngoại (chạy lại script không bị lỗi)
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS alerts;
DROP TABLE IF EXISTS access_logs;
DROP TABLE IF EXISTS metrics;
DROP TABLE IF EXISTS node_cache;
DROP TABLE IF EXISTS contents;
DROP TABLE IF EXISTS nodes;
DROP TABLE IF EXISTS regions;
DROP TABLE IF EXISTS users;
DROP TABLE IF EXISTS roles;
SET FOREIGN_KEY_CHECKS = 1;

-- 1. Bảng phân quyền (tách khỏi users để đạt chuẩn 3NF)
CREATE TABLE roles (
    role_id     INT AUTO_INCREMENT PRIMARY KEY,
    role_name   VARCHAR(30)  NOT NULL UNIQUE,
    description VARCHAR(255) NULL
) ENGINE=InnoDB;

-- 2. Bảng tài khoản người dùng
CREATE TABLE users (
    user_id       INT AUTO_INCREMENT PRIMARY KEY,
    username      VARCHAR(50)  NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    full_name     VARCHAR(100) NOT NULL,
    role_id       INT          NOT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_users_role FOREIGN KEY (role_id) REFERENCES roles(role_id)
) ENGINE=InnoDB;

-- 3. Bảng khu vực địa lý (tách khỏi nodes để đạt chuẩn 3NF)
CREATE TABLE regions (
    region_id   INT AUTO_INCREMENT PRIMARY KEY,
    region_code VARCHAR(20)  NOT NULL UNIQUE,
    region_name VARCHAR(100) NOT NULL,
    country     VARCHAR(60)  NOT NULL
) ENGINE=InnoDB;

-- 4. Bảng các máy chủ biên CDN (Edge Nodes)
CREATE TABLE nodes (
    node_id        INT AUTO_INCREMENT PRIMARY KEY,
    node_name      VARCHAR(100) NOT NULL,
    ip_address     VARCHAR(45)  NOT NULL,
    port           INT          NOT NULL,
    region_id      INT          NOT NULL,
    status         ENUM('ONLINE', 'OFFLINE', 'WARNING') NOT NULL DEFAULT 'OFFLINE',
    last_heartbeat TIMESTAMP    NULL,
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_nodes_endpoint (ip_address, port),
    INDEX idx_nodes_status_hb (status, last_heartbeat),
    CONSTRAINT fk_nodes_region FOREIGN KEY (region_id) REFERENCES regions(region_id)
) ENGINE=InnoDB;

-- 5. Bảng nội dung trên Origin Server (hỗ trợ nội dung tĩnh & động có TTL/version)
CREATE TABLE contents (
    content_id      INT AUTO_INCREMENT PRIMARY KEY,
    file_name       VARCHAR(255) NOT NULL UNIQUE,
    stored_path     VARCHAR(500) NOT NULL,
    content_type    VARCHAR(100) NOT NULL,
    file_size       BIGINT       NOT NULL,
    checksum_sha256 CHAR(64)     NOT NULL,
    is_dynamic      TINYINT(1)   NOT NULL DEFAULT 0,
    ttl_seconds     INT          NOT NULL DEFAULT 300,
    version         INT          NOT NULL DEFAULT 1,
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB;

-- 6. Bảng trạng thái đồng bộ cache giữa Node và Nội dung (khóa chính kép - chuẩn 2NF/3NF)
CREATE TABLE node_cache (
    node_id      INT NOT NULL,
    content_id   INT NOT NULL,
    cache_status ENUM('PENDING', 'SYNCED', 'OUTDATED', 'FAILED') NOT NULL DEFAULT 'PENDING',
    synced_at    TIMESTAMP NULL,
    PRIMARY KEY (node_id, content_id),
    CONSTRAINT fk_cache_node    FOREIGN KEY (node_id)    REFERENCES nodes(node_id)       ON DELETE CASCADE,
    CONSTRAINT fk_cache_content FOREIGN KEY (content_id) REFERENCES contents(content_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 7. Bảng thông số hiệu suất theo thời gian (nhận qua UDP Heartbeat)
CREATE TABLE metrics (
    metric_id      BIGINT AUTO_INCREMENT PRIMARY KEY,
    node_id        INT           NOT NULL,
    cpu_usage      DECIMAL(5,2)  NOT NULL,
    ram_usage      DECIMAL(5,2)  NOT NULL,
    bandwidth_mbps DECIMAL(10,2) NOT NULL,
    latency_ms     INT           NOT NULL,
    recorded_at    TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_metrics_node_time (node_id, recorded_at),
    CONSTRAINT fk_metrics_node FOREIGN KEY (node_id) REFERENCES nodes(node_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 8. Bảng nhật ký truy cập phục vụ phân tích lưu lượng & tỷ lệ Cache HIT/MISS
CREATE TABLE access_logs (
    log_id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    node_id          INT         NOT NULL,
    content_id       INT         NOT NULL,
    client_ip        VARCHAR(45) NOT NULL,
    cache_hit        TINYINT(1)  NOT NULL,
    response_time_ms INT         NOT NULL,
    bytes_sent       BIGINT      NOT NULL,
    accessed_at      TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_logs_time (accessed_at),
    INDEX idx_logs_node_content (node_id, content_id),
    CONSTRAINT fk_logs_node    FOREIGN KEY (node_id)    REFERENCES nodes(node_id)       ON DELETE CASCADE,
    CONSTRAINT fk_logs_content FOREIGN KEY (content_id) REFERENCES contents(content_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 9. Bảng cảnh báo sự cố realtime
CREATE TABLE alerts (
    alert_id    BIGINT AUTO_INCREMENT PRIMARY KEY,
    node_id     INT          NOT NULL,
    severity    ENUM('WARNING', 'CRITICAL') NOT NULL,
    message     VARCHAR(255) NOT NULL,
    is_resolved TINYINT(1)   NOT NULL DEFAULT 0,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_alerts_resolved_time (is_resolved, created_at),
    CONSTRAINT fk_alerts_node FOREIGN KEY (node_id) REFERENCES nodes(node_id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- ============================================================================
-- DỮ LIỆU MẪU KHỞI TẠO (SEED DATA)
-- Lưu ý: Mật khẩu đánh dấu 'INIT:123456' sẽ được Server tự động chuyển sang
-- mã băm BCrypt ($2a$10$...) ngay khi Tomcat khởi động lần đầu tiên.
-- ============================================================================

INSERT INTO roles (role_id, role_name, description) VALUES
    (1, 'ADMIN',    'Toàn quyền quản trị hệ thống, người dùng, Edge Node và nội dung'),
    (2, 'OPERATOR', 'Upload, phân phối nội dung và xử lý cảnh báo sự cố'),
    (3, 'VIEWER',   'Chỉ xem Dashboard giám sát, thống kê và lịch sử cảnh báo');

INSERT INTO users (username, password_hash, full_name, role_id) VALUES
    ('admin',    'INIT:123456', 'Võ Hoàng Phúc',       1),
    ('operator', 'INIT:123456', 'Võ Nguyễn Đăng Khôi', 2),
    ('viewer',   'INIT:123456', 'Nguyễn Trọng Khánh',  3);

INSERT INTO regions (region_id, region_code, region_name, country) VALUES
    (1, 'VN-HCM', 'TP. Hồ Chí Minh', 'Vietnam'),
    (2, 'VN-HN',  'Hà Nội',          'Vietnam'),
    (3, 'SG',     'Singapore',       'Singapore');

INSERT INTO nodes (node_id, node_name, ip_address, port, region_id, status) VALUES
    (1, 'Edge-HCM-01', '127.0.0.1', 9101, 1, 'OFFLINE'),
    (2, 'Edge-HN-01',  '127.0.0.1', 9102, 2, 'OFFLINE'),
    (3, 'Edge-SG-01',  '127.0.0.1', 9103, 3, 'OFFLINE');
