package com.codibly.cleanchargebackend.charging.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChargerRepository extends JpaRepository<ChargerEntity, String> {

    Optional<ChargerEntity> findByIdAndActiveTrue(String id);

    List<ChargerEntity> findAllByActiveTrueOrderById();

    List<ChargerEntity> findByActiveTrueAndRegionIdOrderById(short regionId);
}
