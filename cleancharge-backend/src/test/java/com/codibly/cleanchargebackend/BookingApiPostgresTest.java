package com.codibly.cleanchargebackend;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiPostgresTest {

    private static final String ORIGIN = "http://localhost:3000";
    private static final String START = "2040-03-26T14:15:00+01:00";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void clearBookingsAndOwners() {
        jdbc.update("DELETE FROM cleancharge.reservations");
        jdbc.update("DELETE FROM cleancharge.demo_users");
        jdbc.update("DELETE FROM cleancharge.chargers WHERE id = 'inactive-api-test-charger'");
    }

    @Test
    void catalogueListsAllSeededChargersAndValidRegionFilters() throws Exception {
        mockMvc.perform(get("/api/v1/chargers"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.chargers.length()").value(14))
                .andExpect(jsonPath("$.chargers[0].source").value("DEMO"))
                .andExpect(jsonPath("$.chargers[0].active").value(true))
                .andExpect(jsonPath("$.chargers[0].connector").isNotEmpty())
                .andExpect(jsonPath("$.chargers[0].chargingType").isNotEmpty());

        mockMvc.perform(get("/api/v1/chargers").param("regionId", "13"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chargers.length()").value(1))
                .andExpect(jsonPath("$.chargers[0].locality").value("London"));
        mockMvc.perform(get("/api/v1/chargers").param("regionId", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(get("/api/v1/chargers/demo-missing-01"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/chargers/demo-aberdeen-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chargingType").value("DC"));
    }

    @Test
    void availabilityUsesTrueOverlapAndDoesNotExposeReservationOrOwnerIds() throws Exception {
        BookingSession owner = session();
        MvcResult created = create(owner, "demo-manchester-01", START, "2")
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.chargerName").value("CleanCharge Demo Manchester 01"))
                .andExpect(jsonPath("$.durationHours").value(2))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andReturn();
        UUID reservationId = UUID.fromString(read(created).get("id").stringValue());

        String from = "2040-03-26T12:00:00Z";
        String to = "2040-03-26T18:00:00Z";
        MvcResult availability = mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.chargerId").value("demo-manchester-01"))
                .andExpect(jsonPath("$.busy.length()").value(1))
                .andExpect(jsonPath("$.busy[0].startAt").value("2040-03-26T13:15:00Z"))
                .andExpect(jsonPath("$.busy[0].endAt").value("2040-03-26T15:15:00Z"))
                .andReturn();
        String publicJson = availability.getResponse().getContentAsString();
        assertFalse(publicJson.contains(reservationId.toString()));
        assertFalse(publicJson.contains("ownerId"));
        assertFalse(publicJson.contains("reservationId"));
        assertFalse(publicJson.contains(owner.session().getValue()));

        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", "2040-03-26T15:15:00Z").param("to", "2040-03-26T18:00:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.busy.length()").value(0));
        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", "2040-03-26T12:00:00Z").param("to", "2040-03-26T13:15:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.busy.length()").value(0));

        cancel(owner, reservationId).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", from).param("to", to))
                .andExpect(status().isOk()).andExpect(jsonPath("$.busy.length()").value(0));
        mockMvc.perform(get("/api/v1/reservations").cookie(owner.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].status").value("CANCELLED"));
    }

    @Test
    void createRejectsMalformedFractionalUnexpectedAndUnknownFieldsAndWrongContentType() throws Exception {
        BookingSession owner = session();
        create(owner, "demo-leeds-01", START, "1.5")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mockMvc.perform(post("/api/v1/reservations")
                        .header("Origin", ORIGIN).cookie(owner.session(), owner.csrf())
                        .header("X-XSRF-TOKEN", owner.csrf().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"chargerId\":\"demo-leeds-01\",\"startAt\":\"" + START
                                + "\",\"durationHours\":1,\"ownerId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isBadRequest());
        create(owner, "demo-leeds-01", "2040-03-26T14:15:00", "1")
                .andExpect(status().isBadRequest());
        create(owner, "demo-no-such-charger", START, "1")
                .andExpect(status().isNotFound());
        create(owner, "x".repeat(81), START, "1")
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/reservations")
                        .header("Origin", ORIGIN).cookie(owner.session(), owner.csrf())
                        .header("X-XSRF-TOKEN", owner.csrf().getValue())
                        .contentType(MediaType.TEXT_PLAIN).content("booking"))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void listIsOwnerScopedStablePagedAndRangeQueryReturnsOnlyConfirmedOverlaps() throws Exception {
        BookingSession ownerA = session();
        BookingSession ownerB = session();
        create(ownerA, "demo-manchester-01", START, "1").andExpect(status().isCreated());
        create(ownerA, "demo-manchester-01", "2040-03-26T15:15:00+01:00", "1")
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/reservations").cookie(ownerA.session()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].startAt").value("2040-03-26T13:15:00Z"))
                .andExpect(jsonPath("$.items[1].startAt").value("2040-03-26T14:15:00Z"))
                .andExpect(jsonPath("$.totalElements").value(2));
        mockMvc.perform(get("/api/v1/reservations").cookie(ownerB.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/v1/reservations").cookie(ownerA.session()).param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalPages").value(2));
        mockMvc.perform(get("/api/v1/reservations").cookie(ownerA.session())
                        .param("from", "2040-03-26T14:15:00Z").param("to", "2040-03-26T16:15:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].status").value("CONFIRMED"));
        mockMvc.perform(get("/api/v1/reservations").cookie(ownerA.session()).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void namedOverlapConflictIs409AndForeignOrMissingCancellationAreIdentical404s() throws Exception {
        BookingSession ownerA = session();
        BookingSession ownerB = session();
        MvcResult created = create(ownerA, "demo-newcastle-upon-tyne-01", START, "2")
                .andExpect(status().isCreated()).andReturn();
        UUID reservationId = UUID.fromString(read(created).get("id").stringValue());

        create(ownerB, "demo-newcastle-upon-tyne-01", START, "2")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_CONFLICT"));
        MvcResult foreign = cancel(ownerB, reservationId)
                .andExpect(status().isNotFound()).andReturn();
        MvcResult absent = cancel(ownerB, UUID.randomUUID())
                .andExpect(status().isNotFound()).andReturn();
        assertEquals(read(foreign).get("code").stringValue(), read(absent).get("code").stringValue());
        mockMvc.perform(post("/api/v1/reservations/not-a-uuid/cancel")
                        .header("Origin", ORIGIN).cookie(ownerA.session(), ownerA.csrf())
                        .header("X-XSRF-TOKEN", ownerA.csrf().getValue()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publicAvailabilityRejectsInvalidRangesAndUnknownChargers() throws Exception {
        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", "2040-03-26T12:00:00").param("to", "2040-03-26T18:00:00Z"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", "2040-03-26T18:00:00Z").param("to", "2040-03-26T12:00:00Z"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/chargers/demo-manchester-01/availability")
                        .param("from", "2040-03-01T00:00:00Z").param("to", "2040-03-10T00:00:00Z"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/chargers/demo-missing-01/availability")
                        .param("from", "2040-03-26T12:00:00Z").param("to", "2040-03-26T18:00:00Z"))
                .andExpect(status().isNotFound());
    }

    private ResultActions create(BookingSession owner, String charger, String startAt, String duration) throws Exception {
        return mockMvc.perform(post("/api/v1/reservations")
                .header("Origin", ORIGIN).cookie(owner.session(), owner.csrf())
                .header("X-XSRF-TOKEN", owner.csrf().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"chargerId\":\"" + charger + "\",\"startAt\":\"" + startAt
                        + "\",\"durationHours\":" + duration + "}"));
    }

    private org.springframework.test.web.servlet.ResultActions cancel(BookingSession owner, UUID id) throws Exception {
        return mockMvc.perform(post("/api/v1/reservations/" + id + "/cancel")
                .header("Origin", ORIGIN).cookie(owner.session(), owner.csrf())
                .header("X-XSRF-TOKEN", owner.csrf().getValue()));
    }

    private BookingSession session() throws Exception {
        MvcResult csrf = mockMvc.perform(get("/api/v1/session/csrf"))
                .andExpect(status().isNoContent()).andReturn();
        Cookie csrfCookie = csrf.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(csrfCookie);
        MvcResult bootstrap = mockMvc.perform(post("/api/v1/session")
                        .header("Origin", ORIGIN).cookie(csrfCookie)
                        .header("X-XSRF-TOKEN", csrfCookie.getValue()))
                .andExpect(status().isOk()).andReturn();
        Cookie sessionCookie = bootstrap.getResponse().getCookie("CCUK_SESSION");
        assertNotNull(sessionCookie);
        return new BookingSession(sessionCookie, csrfCookie);
    }

    private JsonNode read(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private record BookingSession(Cookie session, Cookie csrf) { }

}
