package com.codibly.cleanchargebackend.reservation.api.controller;

import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import com.codibly.cleanchargebackend.reservation.api.dto.ReservationDto;
import com.codibly.cleanchargebackend.reservation.api.dto.ReservationPageResponse;
import com.codibly.cleanchargebackend.reservation.api.mapper.BookingApiMapper;
import com.codibly.cleanchargebackend.reservation.application.CreateReservationCommand;
import com.codibly.cleanchargebackend.reservation.application.ReservationService;
import com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import org.springframework.data.domain.Page;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reservations")
public class ReservationController {

    private static final Set<String> CREATE_FIELDS = Set.of("chargerId", "startAt", "durationHours");

    private final ReservationService reservationService;
    private final BookingApiMapper mapper;

    public ReservationController(ReservationService reservationService, BookingApiMapper mapper) {
        this.reservationService = reservationService;
        this.mapper = mapper;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReservationDto> create(
            @AuthenticationPrincipal DemoUserPrincipal owner,
            @RequestBody JsonNode body
    ) {
        CreateReservationCommand command = parseCreateCommand(body);
        ReservationDto reservation = mapper.reservation(reservationService.create(owner, command));
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(reservation);
    }

    @GetMapping
    public ResponseEntity<ReservationPageResponse> reservations(
            @AuthenticationPrincipal DemoUserPrincipal owner,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to
    ) {
        if ((from == null) != (to == null)) {
            throw new InvalidReservationRequestException();
        }
        Instant fromInstant = from == null ? null : parseOffsetInstant(from);
        Instant toInstant = to == null ? null : parseOffsetInstant(to);
        Page<ReservationEntity> result = reservationService.findReservations(owner, page, size, fromInstant, toInstant);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(mapper.reservationPage(result));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<ReservationDto> cancel(
            @AuthenticationPrincipal DemoUserPrincipal owner,
            @PathVariable UUID id
    ) {
        ReservationDto cancelled = mapper.reservation(reservationService.cancel(owner, id));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(cancelled);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal DemoUserPrincipal owner,
            @PathVariable UUID id
    ) {
        reservationService.delete(owner, id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private static CreateReservationCommand parseCreateCommand(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != CREATE_FIELDS.size()) {
            throw new InvalidReservationRequestException();
        }
        Set<String> fields = new HashSet<>(body.propertyNames());
        if (!fields.equals(CREATE_FIELDS)) {
            throw new InvalidReservationRequestException();
        }

        JsonNode chargerId = body.get("chargerId");
        JsonNode startAt = body.get("startAt");
        JsonNode durationHours = body.get("durationHours");
        if (!chargerId.isTextual() || !startAt.isTextual()
                || !durationHours.isIntegralNumber() || !durationHours.canConvertToInt()) {
            throw new InvalidReservationRequestException();
        }
        return new CreateReservationCommand(chargerId.stringValue(),
                parseOffsetInstant(startAt.stringValue()), durationHours.intValue());
    }

    private static Instant parseOffsetInstant(String value) {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException | NullPointerException exception) {
            throw new InvalidReservationRequestException(exception);
        }
    }
}
