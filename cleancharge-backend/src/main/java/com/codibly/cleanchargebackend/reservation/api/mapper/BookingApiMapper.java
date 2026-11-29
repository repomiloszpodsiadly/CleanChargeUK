package com.codibly.cleanchargebackend.reservation.api.mapper;

import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerEntity;
import com.codibly.cleanchargebackend.charging.infrastructure.persistence.ChargerRepository;
import com.codibly.cleanchargebackend.charging.domain.ConnectorType;
import com.codibly.cleanchargebackend.reservation.api.dto.BusyIntervalDto;
import com.codibly.cleanchargebackend.reservation.api.dto.ChargerDto;
import com.codibly.cleanchargebackend.reservation.api.dto.ReservationDto;
import com.codibly.cleanchargebackend.reservation.api.dto.ReservationPageResponse;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Component
public class BookingApiMapper {

    private final ChargerRepository chargerRepository;

    public BookingApiMapper(ChargerRepository chargerRepository) {
        this.chargerRepository = chargerRepository;
    }

    public ChargerDto charger(ChargerEntity charger) {
        return new ChargerDto(charger.getId(), charger.getName(), charger.getLocality(), charger.getRegionId(),
                charger.getLatitude(), charger.getLongitude(), charger.getPowerKw(),
                charger.getConnector().name(), charger.getConnector() == ConnectorType.TYPE_2
                ? "AC" : "DC", "DEMO", charger.isActive());
    }

    public ReservationDto reservation(ReservationEntity reservation) {
        ChargerEntity charger = chargerRepository.findById(reservation.getChargerId())
                .orElseThrow(() -> new IllegalStateException("Reservation charger is missing"));
        return reservation(reservation, charger.getName());
    }

    public ReservationPageResponse reservationPage(Page<ReservationEntity> page) {
        Map<String, String> names = new HashMap<>();
        for (ChargerEntity charger : chargerRepository.findAllById(
                page.getContent().stream().map(ReservationEntity::getChargerId).distinct().toList())) {
            names.put(charger.getId(), charger.getName());
        }
        List<ReservationDto> items = page.getContent().stream()
                .map(reservation -> reservation(reservation,
                        Objects.requireNonNull(names.get(reservation.getChargerId()), "Reservation charger is missing")))
                .toList();
        return new ReservationPageResponse(items, page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }

    public List<BusyIntervalDto> busyIntervals(List<ReservationEntity> reservations) {
        return reservations.stream()
                .map(reservation -> new BusyIntervalDto(reservation.getStartAt(), reservation.getEndAt()))
                .toList();
    }

    private ReservationDto reservation(ReservationEntity reservation, String chargerName) {
        return new ReservationDto(reservation.getId(), reservation.getChargerId(), chargerName,
                reservation.getStartAt(), reservation.getEndAt(),
                Math.toIntExact(Duration.between(reservation.getStartAt(), reservation.getEndAt()).toHours()),
                reservation.getStatus(), reservation.getCreatedAt(), reservation.getCancelledAt());
    }
}
