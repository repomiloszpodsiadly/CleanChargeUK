package com.codibly.cleanchargebackend.reservation.api.controller;

import com.codibly.cleanchargebackend.charging.application.ChargingCatalogService;
import com.codibly.cleanchargebackend.reservation.api.dto.ChargerAvailabilityResponse;
import com.codibly.cleanchargebackend.reservation.api.dto.ChargerCatalogResponse;
import com.codibly.cleanchargebackend.reservation.api.dto.ChargerDto;
import com.codibly.cleanchargebackend.reservation.api.mapper.BookingApiMapper;
import com.codibly.cleanchargebackend.reservation.application.ReservationService;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/v1/chargers")
public class ChargingController {

    private final ChargingCatalogService chargingCatalogService;
    private final ReservationService reservationService;
    private final BookingApiMapper mapper;
    private final Clock clock;

    public ChargingController(
            ChargingCatalogService chargingCatalogService,
            ReservationService reservationService,
            BookingApiMapper mapper,
            Clock clock
    ) {
        this.chargingCatalogService = chargingCatalogService;
        this.reservationService = reservationService;
        this.mapper = mapper;
        this.clock = clock;
    }

    @GetMapping
    public ResponseEntity<ChargerCatalogResponse> chargers(
            @RequestParam(required = false) Integer regionId
    ) {
        var chargers = chargingCatalogService.findActiveChargers(regionId).stream().map(mapper::charger).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new ChargerCatalogResponse(chargers));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ChargerDto> charger(@PathVariable String id) {
        var charger = chargingCatalogService.findActiveCharger(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mapper.charger(charger));
    }

    @GetMapping("/{id}/availability")
    public ResponseEntity<ChargerAvailabilityResponse> availability(
            @PathVariable String id,
            @RequestParam String from,
            @RequestParam String to
    ) {
        var fromInstant = parseOffsetInstant(from);
        var toInstant = parseOffsetInstant(to);
        var busy = reservationService.findAvailability(id, fromInstant, toInstant);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ChargerAvailabilityResponse(
                id, fromInstant, toInstant, mapper.busyIntervals(busy), clock.instant()));
    }

    private static java.time.Instant parseOffsetInstant(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException | NullPointerException exception) {
            throw new com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException(exception);
        }
    }
}
