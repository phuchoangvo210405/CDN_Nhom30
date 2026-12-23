package com.nhom30.cdn.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Quản lý kết nối MySQL bằng HikariCP (an toàn cho môi trường đa luồng:
 * Tomcat Servlet + UDP Heartbeat + NodeHealthChecker).
 */
public final class DBConnection {

    private static volatile HikariDataSource dataSource;
    private static final Properties PROPERTIES = loadProperties();

    private DBConnection() {
    }

    private static Properties loadProperties() {
        Properties props = new Properties();
        ClassLoader cl = DBConnection.class.getClassLoader();
        InputStream rawStream = cl.getResourceAsStream("db.properties");
        if (rawStream == null) {
            rawStream = cl.getResourceAsStream("db.properties.example");
        }
        try (InputStream is = rawStream) {
            if (is != null) {
                props.load(is);
            }
        } catch (IOException e) {
            System.err.println("[DBConnection] Không đọc được file cấu hình db.properties: " + e.getMessage());
        }
        return props;
    }

    public static String getProperty(String key, String defaultValue) {
        return PROPERTIES.getProperty(key, defaultValue).trim();
    }

    public static int getIntProperty(String key, int defaultValue) {
        try {
            return Integer.parseInt(getProperty(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static HikariDataSource getDataSource() {
        if (dataSource == null) {
            synchronized (DBConnection.class) {
                if (dataSource == null) {
                    String host = getProperty("db.host", "localhost");
                    String port = getProperty("db.port", "3306");
                    String dbName = getProperty("db.name", "QuanLyCDN");
                    String user = getProperty("db.user", "root");
                    String password = getProperty("db.password", "");
                    int maxPool = getIntProperty("db.pool.max", 15);

                    String jdbcUrl = String.format(
                            "jdbc:mysql://%s:%s/%s?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8",
                            host, port, dbName
                    );

                    HikariConfig config = new HikariConfig();
                    config.setDriverClassName("com.mysql.cj.jdbc.Driver");
                    config.setJdbcUrl(jdbcUrl);
                    config.setUsername(user);
                    config.setPassword(password);
                    config.setMaximumPoolSize(maxPool);
                    config.setMinimumIdle(2);
                    config.setConnectionTimeout(10_000);
                    config.setPoolName("QuanLyCDN-Pool");

                    dataSource = new HikariDataSource(config);
                }
            }
        }
        return dataSource;
    }

    public static Connection getConnection() throws SQLException {
        return getDataSource().getConnection();
    }

    public static void close() {
        synchronized (DBConnection.class) {
            if (dataSource != null && !dataSource.isClosed()) {
                dataSource.close();
                dataSource = null;
            }
        }
    }
}
