package com.quiz.venue;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B6 venues against MariaDB: CRUD, roles, polygon checks and ST_Contains on a campus-sized outline. */
class VenueApiTest extends MariaDbTestBase {

    /** About 1.1 km × 0.9 km around a campus in Kumasi, counter-clockwise, [lng, lat]. */
    static final List<List<Double>> CAMPUS = List.of(
            List.of(-1.5760, 6.6700), List.of(-1.5660, 6.6700), List.of(-1.5660, 6.6780),
            List.of(-1.5760, 6.6780), List.of(-1.5760, 6.6700));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired VenueService venues;

    String admin;
    String lecturer;

    @BeforeEach
    void tokens() {
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b6"), "pw-123456789"), "LECTURER");
    }

    private static Map<String, Object> polygon(List<?> ring) {
        return Map.of("type", "Polygon", "coordinates", List.of(ring));
    }

    private static String name() {
        return "Hall " + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String bearer,
                               Object body) throws Exception {
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    private long create(String name, List<?> ring) throws Exception {
        JsonNode body = mapper.readTree(send(post("/venues"), admin, Map.of("name", name, "area", polygon(ring)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        return Long.parseLong(body.get("id").asString());
    }

    @Test
    void anAdminCreatesReadsUpdatesAndDeletesAVenue() throws Exception {
        String name = name();
        long id = create(name, CAMPUS);
        mvc.perform(get("/venues/" + id).header("Authorization", lecturer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.area.type").value("Polygon"))
                .andExpect(jsonPath("$.area.coordinates[0].length()").value(5))
                .andExpect(jsonPath("$.area.coordinates[0][0][0]").value(-1.576))
                .andExpect(jsonPath("$.area.coordinates[0][0][1]").value(6.67))
                .andExpect(jsonPath("$.updatedAt").exists());
        mvc.perform(get("/venues").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == '" + id + "')].name").value(name));

        List<List<Double>> smaller = List.of(List.of(-1.5730, 6.6730), List.of(-1.5720, 6.6730),
                List.of(-1.5720, 6.6740), List.of(-1.5730, 6.6740), List.of(-1.5730, 6.6730));
        send(put("/venues/" + id), admin, Map.of("name", name + " B", "area", polygon(smaller)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value(name + " B"));
        assertThat(venues.contains(id, 6.6735, -1.5725)).isTrue();
        assertThat(venues.contains(id, 6.6750, -1.5700)).isFalse();

        mvc.perform(delete("/venues/" + id).header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(get("/venues/" + id).header("Authorization", admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("venue_not_found"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target = ? AND action IN "
                + "('venue.create', 'venue.update', 'venue.delete')", Integer.class, "venue:" + id)).isEqualTo(3);
    }

    @Test
    void lecturersAndStudentsCannotChangeVenues() throws Exception {
        long id = create(name(), CAMPUS);
        send(post("/venues"), lecturer, Map.of("name", name(), "area", polygon(CAMPUS))).andExpect(status().isForbidden());
        send(put("/venues/" + id), lecturer, Map.of("name", name(), "area", polygon(CAMPUS))).andExpect(status().isForbidden());
        mvc.perform(delete("/venues/" + id).header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/venues").header("Authorization", TestAuth.studentBearer(jwt))).andExpect(status().isForbidden());
        mvc.perform(get("/venues")).andExpect(status().isUnauthorized());
    }

    @Test
    void namesAreUniqueAndUnknownVenuesAre404() throws Exception {
        String name = name();
        create(name, CAMPUS);
        send(post("/venues"), admin, Map.of("name", name, "area", polygon(CAMPUS)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("venue_name_taken"));
        send(put("/venues/999999999"), admin, Map.of("name", name(), "area", polygon(CAMPUS)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/venues/abc").header("Authorization", admin)).andExpect(status().isNotFound());
        send(post("/venues"), admin, Map.of("name", "x", "area", polygon(CAMPUS)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void badOutlinesAreRejectedWithAReason() throws Exception {
        expectInvalid(Map.of("type", "Point", "coordinates", List.of(CAMPUS)), "not_a_polygon");
        // coordinates that aren't nested arrays fail JSON reading first: validation_failed (the contract allows both)
        send(post("/venues"), admin, Map.of("name", name(), "area", Map.of("type", "Point", "coordinates", List.of(1, 2))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        expectInvalid(Map.of("type", "Polygon", "coordinates", List.of(CAMPUS, CAMPUS)), "has_holes");
        expectInvalid(polygon(CAMPUS.subList(0, 4)), "not_closed");
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(1.0, 0.0), List.of(0.0, 0.0))), "too_few_points");
        expectInvalid(polygon(java.util.Collections.nCopies(501, List.of(0.0, 0.0))), "too_many_points");
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(181.0, 0.0), List.of(1.0, 1.0), List.of(0.0, 0.0))), "out_of_range");
        // a bow tie
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(1.0, 1.0), List.of(1.0, 0.0), List.of(0.0, 1.0),
                List.of(0.0, 0.0))), "self_intersecting");
    }

    private void expectInvalid(Map<String, Object> area, String reason) throws Exception {
        send(post("/venues"), admin, Map.of("name", name(), "area", area))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_polygon"))
                .andExpect(jsonPath("$.details.reason").value(reason));
    }

    @Test
    void containsIsTrueInsideAndOnTheEdgeAndFalseOutside() throws Exception {
        long id = create(name(), CAMPUS);
        assertThat(venues.contains(id, 6.6740, -1.5710)).as("middle").isTrue();
        assertThat(venues.contains(id, 6.67001, -1.57599)).as("just inside a corner").isTrue();
        assertThat(venues.contains(id, 6.6790, -1.5710)).as("north of it").isFalse();
        assertThat(venues.contains(id, 6.6740, -1.5650)).as("east of it").isFalse();
        // swapped lat/lng would put the point in the sea: proves the axis order
        assertThat(venues.contains(id, -1.5710, 6.6740)).as("lat and lng swapped").isFalse();
        // MariaDB counts the boundary as inside (OGC says outside); a point 1 m beyond it is outside
        assertThat(venues.contains(id, 6.6700, -1.5710)).as("on the south edge").isTrue();
        assertThat(venues.contains(id, 6.6700, -1.5760)).as("on a corner").isTrue();
        assertThat(venues.contains(id, 6.66999, -1.5710)).as("1 m south of the edge").isFalse();
        assertThatThrownBy(() -> venues.contains(999_999_999L, 6.67, -1.57))
                .hasMessageContaining("No such venue");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() "
                + "AND table_name = 'venues' AND index_type = 'SPATIAL'", Integer.class)).isEqualTo(1);
    }
}
