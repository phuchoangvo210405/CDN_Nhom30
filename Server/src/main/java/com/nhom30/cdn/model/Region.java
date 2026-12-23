package com.nhom30.cdn.model;

public class Region {
    private int regionId;
    private String regionCode;
    private String regionName;
    private String country;

    public Region() {
    }

    public int getRegionId() { return regionId; }
    public void setRegionId(int regionId) { this.regionId = regionId; }
    public String getRegionCode() { return regionCode; }
    public void setRegionCode(String regionCode) { this.regionCode = regionCode; }
    public String getRegionName() { return regionName; }
    public void setRegionName(String regionName) { this.regionName = regionName; }
    public String getCountry() { return country; }
    public void setCountry(String country) { this.country = country; }
}
