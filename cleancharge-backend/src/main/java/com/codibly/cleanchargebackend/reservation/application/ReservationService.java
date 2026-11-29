package com.codibly.cleanchargebackend.reservation.application;

import com.codibly.cleanchargebackend.identity.application.DemoUserPrincipal;
import com.codibly.cleanchargebackend.reservation.domain.InvalidReservationRequestException;
import com.codibly.cleanchargebackend.reservation.domain.ReservationRules;
import com.codibly.cleanchargebackend.reservation.infrastructure.persistence.ReservationEntity;
import com.codibly.cleanchargebackend.reservation.domain.ReservationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;

import java.sql.SQLException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class ReservationService {

    public static final int MAX_PAGE_SIZE = 100;
    public static final Duration MAX_CALENDAR_RANGE = Duration.ofDays(8);

    private final ReservationTransactionService transactionService;
    private final Clock clock;

    public ReservationService(ReservationTransactionService transactionService, Clock clock) {
        this.transactionService = transactionService;
        this.clock = clock;
    }

    public ReservationEntity create(DemoUserPrincipal owner, CreateReservationCommand command) {
        if (command == null) {
            throw new InvalidReservationRequestException();
        }
        ReservationRules.validate(command.chargerId(), command.startAt(), command.durationHours());
        if (command.startAt().isBefore(clock.instant())) {
            throw new InvalidReservationRequestException();
        }
        try {
            return createTransactionWithSingleDeadlockRetry(owner, command);
        } catch (RuntimeException failure) {
            if (isNamedOverlapViolation(failure)) {
                throw new ReservationConflictException(failure);
            }
            if (isDatabaseUnavailable(failure)) {
                throw new ReservationUnavailableException(failure);
            }
            throw failure;
        }
    }

    private ReservationEntity createTransactionWithSingleDeadlockRetry(
            DemoUserPrincipal owner,
            CreateReservationCommand command
    ) {
        try {
            return transactionService.create(owner, command);
        } catch (RuntimeException firstFailure) {
            if (!isExclusionDeadlock(firstFailure)) {
                throw firstFailure;
            }
            // PostgreSQL can detect a GiST exclusion-check deadlock when two first inserts race.
            // The failed transaction has rolled back before this outer, non-transactional retry starts.
            return transactionService.create(owner, command);
        }
    }

    public ReservationEntity cancel(DemoUserPrincipal owner, UUID reservationId) {
        try {
            return transactionService.cancel(owner, reservationId);
        } catch (RuntimeException failure) {
            if (isDatabaseUnavailable(failure)) {
                throw new ReservationUnavailableException(failure);
            }
            throw failure;
        }
    }

    public void delete(DemoUserPrincipal owner, UUID reservationId) {
        try {
            transactionService.delete(owner, reservationId);
        } catch (RuntimeException failure) {
            if (isDatabaseUnavailable(failure)) {
                throw new ReservationUnavailableException(failure);
            }
            throw failure;
        }
    }

    public Page<ReservationEntity> findReservations(
            DemoUserPrincipal owner,
            int page,
            int size,
            Instant from,
            Instant to
    ) {
        validatePage(page, size);
        validateOptionalRange(from, to);
        ReservationStatus status = from == null ? null : ReservationStatus.CONFIRMED;
        Pageable pageable = PageRequest.of(page, size, Sort.by(
                Sort.Order.asc("startAt"), Sort.Order.asc("id")));
        try {
            return transactionService.findOwnerReservations(owner, from, to, status, pageable);
        } catch (RuntimeException failure) {
            if (isDatabaseUnavailable(failure)) {
                throw new ReservationUnavailableException(failure);
            }
            throw failure;
        }
    }

    public java.util.List<ReservationEntity> findAvailability(String chargerId, Instant from, Instant to) {
        validateChargerId(chargerId);
        validateRange(from, to);
        try {
            return transactionService.findAvailabilityReservations(chargerId, from, to);
        } catch (RuntimeException failure) {
            if (isDatabaseUnavailable(failure)) {
                throw new ReservationUnavailableException(failure);
            }
            throw failure;
        }
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidReservationRequestException();
        }
    }

    private static void validateOptionalRange(Instant from, Instant to) {
        if ((from == null) != (to == null)) {
            throw new InvalidReservationRequestException();
        }
        if (from != null) {
            validateRange(from, to);
        }
    }

    private static void validateRange(Instant from, Instant to) {
        ReservationRules.requireDatabasePrecision(from);
        ReservationRules.requireDatabasePrecision(to);
        ReservationRules.requireDatabaseRange(from);
        ReservationRules.requireDatabaseRange(to);
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(MAX_CALENDAR_RANGE) > 0) {
            throw new InvalidReservationRequestException();
        }
    }

    private static void validateChargerId(String chargerId) {
        ReservationRules.requireChargerId(chargerId);
    }

    private static boolean isNamedOverlapViolation(Throwable failure) {
        boolean expectedConstraint = false;
        boolean expectedSqlState = false;
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof ConstraintViolationException constraintViolation
                    && ("no_overlap".equals(constraintViolation.getConstraintName())
                    || hasPostgresConstraintName(constraintViolation.getSQLException(), "no_overlap"))) {
                expectedConstraint = true;
                SQLException sqlException = constraintViolation.getSQLException();
                expectedSqlState |= sqlException != null && "23P01".equals(sqlException.getSQLState());
            }
            if (current instanceof SQLException sqlException && "23P01".equals(sqlException.getSQLState())) {
                expectedSqlState = true;
            }
        }
        return expectedConstraint && expectedSqlState;
    }

    private static boolean hasPostgresConstraintName(SQLException sqlException, String expectedName) {
        if (sqlException == null || !"org.postgresql.util.PSQLException".equals(sqlException.getClass().getName())) {
            return false;
        }
        try {
            Method getServerErrorMessage = sqlException.getClass().getMethod("getServerErrorMessage");
            Object serverErrorMessage = getServerErrorMessage.invoke(sqlException);
            if (serverErrorMessage == null) {
                return false;
            }
            Method getConstraint = serverErrorMessage.getClass().getMethod("getConstraint");
            return expectedName.equals(getConstraint.invoke(serverErrorMessage));
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException ignored) {
            return false;
        }
    }

    private static boolean isExclusionDeadlock(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof SQLException sqlException && "40P01".equals(sqlException.getSQLState())) {
                String message = sqlException.getMessage();
                return message != null && message.contains("exclusion constraint");
            }
        }
        return false;
    }

    private static boolean isDatabaseUnavailable(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TransientDataAccessException
                    || current instanceof PessimisticLockingFailureException
                    || current instanceof TransactionTimedOutException) {
                return true;
            }
            if (current instanceof DataAccessException dataAccessException
                    && dataAccessException.getClass().getSimpleName().contains("ResourceFailure")) {
                return true;
            }
            if (current instanceof SQLException sqlException) {
                String state = sqlException.getSQLState();
                if (state != null && (state.startsWith("08")
                        || state.equals("55P03") || state.equals("57014") || state.equals("57P01"))) {
                    return true;
                }
            }
        }
        return false;
    }
}
