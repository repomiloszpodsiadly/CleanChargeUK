package com.codibly.cleanchargebackend.reservation.application;

import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReservationServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final DemoUserPrincipal OWNER = new DemoUserPrincipal(UUID.randomUUID(), NOW.plusSeconds(60));
    private static final CreateReservationCommand COMMAND =
            new CreateReservationCommand("demo-aberdeen-01", NOW, 1);

    @Test
    void mapsOnlyTheNamedPostgresExclusionViolationToAReservationConflict() {
        ReservationTransactionService transactionService = mock(ReservationTransactionService.class);
        SQLException postgresViolation = new SQLException("excluded", "23P01");
        ConstraintViolationException namedConstraint = new ConstraintViolationException(
                "excluded", postgresViolation, "no_overlap");
        when(transactionService.create(OWNER, COMMAND)).thenThrow(
                new DataIntegrityViolationException("database detail", namedConstraint));
        ReservationService service = service(transactionService);

        ReservationConflictException conflict = assertThrows(ReservationConflictException.class,
                () -> service.create(OWNER, COMMAND));
        assertEquals("The charger is no longer available for the requested interval", conflict.getMessage());
    }

    @Test
    void unrelatedExclusionViolationIsNotPresentedAsAReservationConflict() {
        ReservationTransactionService transactionService = mock(ReservationTransactionService.class);
        SQLException postgresViolation = new SQLException("excluded", "23P01");
        ConstraintViolationException anotherConstraint = new ConstraintViolationException(
                "excluded", postgresViolation, "another_exclusion");
        DataIntegrityViolationException databaseFailure =
                new DataIntegrityViolationException("database detail", anotherConstraint);
        when(transactionService.create(OWNER, COMMAND)).thenThrow(databaseFailure);
        ReservationService service = service(transactionService);

        assertEquals(databaseFailure, assertThrows(DataIntegrityViolationException.class,
                () -> service.create(OWNER, COMMAND)));
    }

    @Test
    void mapsDatabaseConnectionFailuresToSanitizedServiceUnavailable() {
        ReservationTransactionService transactionService = mock(ReservationTransactionService.class);
        when(transactionService.create(OWNER, COMMAND)).thenThrow(
                new DataAccessResourceFailureException("private connection detail"));
        ReservationService service = service(transactionService);

        ReservationUnavailableException unavailable = assertThrows(ReservationUnavailableException.class,
                () -> service.create(OWNER, COMMAND));
        assertEquals("Booking persistence is temporarily unavailable", unavailable.getMessage());
    }

    private static ReservationService service(ReservationTransactionService transactionService) {
        return new ReservationService(transactionService, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
