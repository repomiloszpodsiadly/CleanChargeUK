package com.codibly.cleanchargebackend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class BookingSchemaPostgresTest {

    private static final Instant BASE_TIME = Instant.parse("2030-01-15T10:00:00Z");
    private static final AtomicLong TEST_INTERVAL_SEQUENCE = new AtomicLong();
    private static final String INSERT_RESERVATION = """
            INSERT INTO cleancharge.reservations
                (id, charger_id, owner_id, start_at, end_at, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void initializesOneVersionAndSeedsOneActiveChargerForEveryDnoRegion() {
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.flyway_schema_history WHERE success AND type = 'SQL'
                """, Integer.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.flyway_schema_history WHERE version = '1' AND success
                """, Integer.class));
        assertEquals(14, jdbc.queryForObject("SELECT COUNT(*) FROM cleancharge.chargers WHERE id LIKE 'demo-%'", Integer.class));
        assertEquals(14, jdbc.queryForObject("""
                SELECT COUNT(DISTINCT region_id) FROM cleancharge.chargers WHERE id LIKE 'demo-%' AND active
                """, Integer.class));
        assertEquals(14, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.chargers WHERE id LIKE 'demo-%' AND active
                """, Integer.class));

        List<String> ids = jdbc.queryForList("""
                SELECT id FROM cleancharge.chargers WHERE id LIKE 'demo-%' ORDER BY id
                """, String.class);
        assertEquals(List.of(
                "demo-aberdeen-01", "demo-birmingham-01", "demo-brighton-01", "demo-bristol-01",
                "demo-cambridge-01", "demo-cardiff-01", "demo-edinburgh-01", "demo-leeds-01",
                "demo-liverpool-01", "demo-london-01", "demo-manchester-01", "demo-newcastle-upon-tyne-01",
                "demo-nottingham-01", "demo-southampton-01"), ids);

        assertEquals("cleancharge", jdbc.queryForObject("""
                SELECT n.nspname
                FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace
                WHERE e.extname = 'btree_gist'
                """, String.class));
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_constraint
                WHERE conname = 'no_overlap' AND contype = 'x'
                """, Integer.class));
        assertEquals(0, jdbc.queryForObject("""
                SELECT COUNT(*) FROM information_schema.columns
                WHERE table_schema = 'cleancharge' AND table_name = 'reservations'
                    AND column_name IN ('cancelled_at', 'status')
                """, Integer.class));
    }

    @Test
    void halfOpenIntervalsAllowAdjacencyAndBookingsOnDifferentChargers() {
        UUID ownerId = insertUser();
        Instant start = nextTestInterval();
        insertReservation("demo-aberdeen-01", ownerId, start, 3600);
        insertReservation("demo-aberdeen-01", ownerId, start.plusSeconds(3600), 3600);
        insertReservation("demo-edinburgh-01", ownerId, start, 3600);

        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM cleancharge.reservations WHERE owner_id = ?
                """, Integer.class, ownerId));
    }

    @Test
    void overlappingReservationsReportTheNamedPostgresExclusionViolation() {
        UUID ownerId = insertUser();
        Instant start = nextTestInterval();
        insertReservation("demo-aberdeen-01", ownerId, start, 7200);

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> insertReservation("demo-aberdeen-01", ownerId, start.plusSeconds(3600), 3600));
        SQLException sqlException = findSqlException(failure);
        assertNotNull(sqlException);
        assertEquals("23P01", sqlException.getSQLState());
        assertTrue(sqlException.getMessage().contains("no_overlap"));
    }

    @Test
    void databaseRejectsInvalidDurationAndForeignKeys() {
        UUID ownerId = insertUser();
        Instant start = nextTestInterval();
        insertReservation("demo-aberdeen-01", ownerId, start, 3600);

        SQLException durationFailure = findSqlException(assertThrows(DataAccessException.class,
                () -> insertReservation("demo-edinburgh-01", ownerId, start.plusSeconds(7200), 1800)));
        assertNotNull(durationFailure);
        assertEquals("23514", durationFailure.getSQLState());
        assertTrue(durationFailure.getMessage().contains("reservations_duration_hours"));

        SQLException foreignKeyFailure = findSqlException(assertThrows(DataAccessException.class,
                () -> insertReservation("missing-charger", ownerId, start, 3600)));
        assertNotNull(foreignKeyFailure);
        assertEquals("23503", foreignKeyFailure.getSQLState());

        SQLException ownerForeignKeyFailure = findSqlException(assertThrows(DataAccessException.class,
                () -> insertReservationWithOwner("demo-edinburgh-01", UUID.randomUUID(), start, 3600)));
        assertNotNull(ownerForeignKeyFailure);
        assertEquals("23503", ownerForeignKeyFailure.getSQLState());
    }

    @Test
    void chargerAndAnonymousOwnerChecksRejectInvalidSeedAndSessionData() {
        assertCheckConstraint("chargers_latitude_range", "91", "-2.000000", 1, "50.00", "CCS2");
        assertCheckConstraint("chargers_longitude_range", "52.000000", "181", 1, "50.00", "CCS2");
        assertCheckConstraint("chargers_region_id_range", "52.000000", "-2.000000", 0, "50.00", "CCS2");
        assertCheckConstraint("chargers_positive_power", "52.000000", "-2.000000", 1, "0.00", "CCS2");
        assertCheckConstraint("chargers_supported_connector", "52.000000", "-2.000000", 1, "50.00", "CHADEMO");

        UUID id = UUID.randomUUID();
        Instant createdAt = BASE_TIME;
        DataAccessException expiryFailure = assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO cleancharge.demo_users (id, session_token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """, id, UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", ""), offset(createdAt), offset(createdAt)));
        SQLException sqlException = findSqlException(expiryFailure);
        assertNotNull(sqlException);
        assertEquals("23514", sqlException.getSQLState());
        assertTrue(sqlException.getMessage().contains("demo_users_expiry_after_creation"));
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        String tokenHash = UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO cleancharge.demo_users (id, session_token_hash, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """, id, tokenHash, offset(BASE_TIME), offset(BASE_TIME.plusSeconds(86_400)));
        return id;
    }

    private static Instant nextTestInterval() {
        return BASE_TIME.plusSeconds(TEST_INTERVAL_SEQUENCE.getAndIncrement() * 86_400);
    }

    private void insertReservation(String chargerId, UUID ownerId, Instant start, long durationSeconds) {
        jdbc.update(INSERT_RESERVATION, UUID.randomUUID(), chargerId, ownerId,
                offset(start), offset(start.plusSeconds(durationSeconds)), offset(BASE_TIME));
    }

    private void insertReservationWithOwner(String chargerId, UUID ownerId, Instant start, long durationSeconds) {
        jdbc.update(INSERT_RESERVATION, UUID.randomUUID(), chargerId, ownerId,
                offset(start), offset(start.plusSeconds(durationSeconds)), offset(BASE_TIME));
    }

    private void assertCheckConstraint(String expectedConstraint, String latitude, String longitude,
                                       int regionId, String powerKw, String connector) {
        DataAccessException failure = assertThrows(DataAccessException.class, () -> jdbc.update("""
                INSERT INTO cleancharge.chargers
                    (id, name, locality, latitude, longitude, region_id, power_kw, connector, active)
                VALUES (?, 'Constraint Test Charger', 'Aberdeen', ?, ?, ?, ?, ?, TRUE)
                """, "constraint-test-" + UUID.randomUUID(), new BigDecimal(latitude),
                new BigDecimal(longitude), regionId, new BigDecimal(powerKw), connector));
        SQLException sqlException = findSqlException(failure);
        assertNotNull(sqlException);
        assertEquals("23514", sqlException.getSQLState());
        assertTrue(sqlException.getMessage().contains(expectedConstraint));
    }

    private static OffsetDateTime offset(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static SQLException findSqlException(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof SQLException sqlException) {
                return sqlException;
            }
            current = current.getCause();
        }
        return null;
    }
}
