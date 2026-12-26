package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.AccessLog;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class AccessLogDAO {

    public void insert(AccessLog log) throws SQLException {
        String sql = "INSERT INTO access_logs (node_id, content_id, client_ip, cache_hit, response_time_ms, bytes_sent) "
                   + "VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, log.getNodeId());
            ps.setInt(2, log.getContentId());
            ps.setString(3, log.getClientIp());
            ps.setBoolean(4, log.isCacheHit());
            ps.setInt(5, log.getResponseTimeMs());
            ps.setLong(6, log.getBytesSent());
            ps.executeUpdate();
        }
    }

    public Map<String, Object> getSummaryReport() throws SQLException {
        Map<String, Object> summary = new LinkedHashMap<>();

        String aggSql = "SELECT "
                      + "  COUNT(*) AS total_requests, "
                      + "  COALESCE(SUM(CASE WHEN cache_hit = 1 THEN 1 ELSE 0 END), 0) AS cache_hits, "
                      + "  COALESCE(SUM(CASE WHEN cache_hit = 0 THEN 1 ELSE 0 END), 0) AS cache_misses, "
                      + "  COALESCE(SUM(bytes_sent), 0) AS total_bytes, "
                      + "  COALESCE(AVG(CASE WHEN cache_hit = 1 THEN response_time_ms END), 0) AS avg_hit_ms, "
                      + "  COALESCE(AVG(CASE WHEN cache_hit = 0 THEN response_time_ms END), 0) AS avg_miss_ms "
                      + "FROM access_logs";

        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(aggSql);
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                long total = rs.getLong("total_requests");
                long hits = rs.getLong("cache_hits");
                long misses = rs.getLong("cache_misses");
                double hitRate = total > 0 ? Math.round((hits * 10000.0 / total)) / 100.0 : 0.0;

                summary.put("totalRequests", total);
                summary.put("cacheHits", hits);
                summary.put("cacheMisses", misses);
                summary.put("hitRatePercent", hitRate);
                summary.put("totalBytesSent", rs.getLong("total_bytes"));
                summary.put("avgHitLatencyMs", Math.round(rs.getDouble("avg_hit_ms") * 100.0) / 100.0);
                summary.put("avgMissLatencyMs", Math.round(rs.getDouble("avg_miss_ms") * 100.0) / 100.0);
            }
        }

        String topSql = "SELECT c.content_id, c.file_name, COUNT(a.log_id) AS req_count, "
                      + "       COALESCE(SUM(a.bytes_sent), 0) AS bytes_sent "
                      + "FROM access_logs a "
                      + "JOIN contents c ON a.content_id = c.content_id "
                      + "GROUP BY c.content_id, c.file_name "
                      + "ORDER BY req_count DESC LIMIT 5";
        List<Map<String, Object>> topContents = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(topSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("contentId", rs.getInt("content_id"));
                item.put("fileName", rs.getString("file_name"));
                item.put("requestCount", rs.getLong("req_count"));
                item.put("bytesSent", rs.getLong("bytes_sent"));
                topContents.add(item);
            }
        }
        summary.put("topContents", topContents);
        return summary;
    }

    /**
     * Thống kê lưu lượng, tỷ lệ Cache HIT/MISS và độ trễ trung bình theo từng khu vực (regions).
     */
    public List<Map<String, Object>> getTrafficByRegion() throws SQLException {
        String sql = "SELECT r.region_id, r.region_code, r.region_name, "
                   + "       COUNT(a.log_id) AS total_requests, "
                   + "       COALESCE(SUM(CASE WHEN a.cache_hit = 1 THEN 1 ELSE 0 END), 0) AS cache_hits, "
                   + "       COALESCE(SUM(CASE WHEN a.cache_hit = 0 THEN 1 ELSE 0 END), 0) AS cache_misses, "
                   + "       COALESCE(SUM(a.bytes_sent), 0) AS total_bytes, "
                   + "       COALESCE(AVG(a.response_time_ms), 0) AS avg_latency_ms "
                   + "FROM regions r "
                   + "LEFT JOIN nodes n ON n.region_id = r.region_id "
                   + "LEFT JOIN access_logs a ON a.node_id = n.node_id "
                   + "GROUP BY r.region_id, r.region_code, r.region_name "
                   + "ORDER BY r.region_id ASC";
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                long total = rs.getLong("total_requests");
                long hits = rs.getLong("cache_hits");
                long misses = rs.getLong("cache_misses");
                double hitRate = total > 0 ? Math.round((hits * 10000.0 / total)) / 100.0 : 0.0;

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("regionId", rs.getInt("region_id"));
                item.put("regionCode", rs.getString("region_code"));
                item.put("regionName", rs.getString("region_name"));
                item.put("totalRequests", total);
                item.put("cacheHits", hits);
                item.put("cacheMisses", misses);
                item.put("hitRatePercent", hitRate);
                item.put("totalBytesSent", rs.getLong("total_bytes"));
                item.put("avgLatencyMs", Math.round(rs.getDouble("avg_latency_ms") * 100.0) / 100.0);
                list.add(item);
            }
        }
        return list;
    }
}
