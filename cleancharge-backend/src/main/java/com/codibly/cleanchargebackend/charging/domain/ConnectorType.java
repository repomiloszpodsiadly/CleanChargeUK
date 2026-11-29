package com.codibly.cleanchargebackend.charging.domain;

/**
 * Connector codes persisted for the fictional CCUK demo chargers.
 * {@code TYPE_2} is the storage/API code; user-facing text should say "Type 2".
 */
public enum ConnectorType {
    TYPE_2,
    CCS2;

    public String displayName() {
        return this == TYPE_2 ? "Type 2" : "CCS2";
    }
}
