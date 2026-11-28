package com.codibly.cleanchargebackend.charging.infrastructure.persistence;

import com.codibly.cleanchargebackend.charging.domain.ConnectorType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "chargers", schema = "cleancharge")
public class ChargerEntity {

    @Id
    @Column(nullable = false, length = 80)
    private String id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 100)
    private String locality;

    @Column(nullable = false, precision = 9, scale = 6)
    private BigDecimal latitude;

    @Column(nullable = false, precision = 10, scale = 6)
    private BigDecimal longitude;

    @Column(name = "region_id", nullable = false)
    private short regionId;

    @Column(name = "power_kw", nullable = false, precision = 6, scale = 2)
    private BigDecimal powerKw;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ConnectorType connector;

    @Column(nullable = false)
    private boolean active;

    protected ChargerEntity() {
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getLocality() {
        return locality;
    }

    public BigDecimal getLatitude() {
        return latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public short getRegionId() {
        return regionId;
    }

    public BigDecimal getPowerKw() {
        return powerKw;
    }

    public ConnectorType getConnector() {
        return connector;
    }

    public boolean isActive() {
        return active;
    }
}
