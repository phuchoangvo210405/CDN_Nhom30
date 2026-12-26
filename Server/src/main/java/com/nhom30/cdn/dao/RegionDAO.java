package com.nhom30.cdn.dao;

import com.nhom30.cdn.config.DBConnection;
import com.nhom30.cdn.model.Region;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class RegionDAO {

    public List<Region> findAll() throws SQLException {
        String sql = "SELECT region_id, region_code, region_name, country "
                   + "FROM regions ORDER BY region_id ASC";
        List<Region> list = new ArrayList<>();
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Region r = new Region();
                r.setRegionId(rs.getInt("region_id"));
                r.setRegionCode(rs.getString("region_code"));
                r.setRegionName(rs.getString("region_name"));
                r.setCountry(rs.getString("country"));
                list.add(r);
            }
        }
        return list;
    }
}
