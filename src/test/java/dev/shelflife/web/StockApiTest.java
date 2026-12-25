package dev.shelflife.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.shelflife.DatabaseTest;
import dev.shelflife.TestClock;
import dev.shelflife.TestData;
import java.time.Clock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@DatabaseTest
class StockApiTest {

    @Autowired WebApplicationContext context;
    @Autowired TestClock clock;
    @Autowired Clock usedClock;
    @Autowired JdbcClient jdbc;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        TestData.clean(jdbc);
        clock.set("2026-12-31T23:30:00Z"); // already 1 January in Amsterdam
    }

    ResultActions send(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    ResultActions receive(String sku, String lot, String expires, int units) throws Exception {
        return send("/api/batches", """
                {"sku": "%s", "lot": "%s", "expiresOn": "%s", "units": %d}""".formatted(sku, lot, expires, units));
    }

    @Test
    void theAppUsesTheTestClock() {
        org.assertj.core.api.Assertions.assertThat(usedClock).isSameAs(clock);
    }

    @Test
    void receivingABatchReturnsItWithItsStatus() throws Exception {
        String location = receive("api-recv", "L-1", "2027-01-03", 12)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", matchesPattern(".*/api/batches/\\d+")))
                .andExpect(jsonPath("$.sku").value("API-RECV"))
                .andExpect(jsonPath("$.lot").value("L-1"))
                .andExpect(jsonPath("$.received").value(12))
                .andExpect(jsonPath("$.left").value(12))
                .andExpect(jsonPath("$.status").value("pickable"))
                .andExpect(jsonPath("$.daysLeft").value(2))
                .andExpect(jsonPath("$.receivedAt").value("2026-12-31T23:30:00Z"))
                .andReturn().getResponse().getHeader("Location");
        mvc.perform(get(location)).andExpect(jsonPath("$.lot").value("L-1"));
    }

    @Test
    void pickingFollowsTheExpiryDatesInTheWarehouseTimeZone() throws Exception {
        receive("API-FEFO", "OLD", "2026-12-31", 9).andExpect(jsonPath("$.status").value("expired"));
        receive("API-FEFO", "LATE", "2027-01-05", 3).andExpect(jsonPath("$.status").value("pickable"));
        receive("API-FEFO", "SOON", "2027-01-03", 2)
                .andExpect(jsonPath("$.daysLeft").value(2))
                .andExpect(jsonPath("$.left").value(2));

        send("/api/picks", """
                {"sku": "api-fefo", "units": 4}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warehouseDay").value("2027-01-01"))
                .andExpect(jsonPath("$.lines[0].lot").value("SOON"))
                .andExpect(jsonPath("$.lines[0].units").value(2))
                .andExpect(jsonPath("$.lines[1].lot").value("LATE"))
                .andExpect(jsonPath("$.lines[1].units").value(2))
                .andExpect(jsonPath("$.lines.length()").value(2));

        send("/api/picks", """
                {"sku": "API-FEFO", "units": 2}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("not_enough_stock"))
                .andExpect(jsonPath("$.available").value(1));

        mvc.perform(get("/api/stock/api-fefo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("API-FEFO"))
                .andExpect(jsonPath("$.today").value("2027-01-01"))
                .andExpect(jsonPath("$.pickable").value(1))
                .andExpect(jsonPath("$.expired").value(9))
                .andExpect(jsonPath("$.batches[0].lot").value("OLD"))
                .andExpect(jsonPath("$.batches[1].lot").value("LATE"));
    }

    @Test
    void aPickCanBeReadBack() throws Exception {
        receive("API-READ", "A", "2027-02-01", 5);
        String location = send("/api/picks", """
                {"sku": "API-READ", "units": 1}""").andReturn().getResponse().getHeader("Location");
        mvc.perform(get(location)).andExpect(status().isOk()).andExpect(jsonPath("$.units").value(1));
    }

    @Test
    void everyInvalidFieldIsListed() throws Exception {
        send("/api/batches", "{\"sku\": \"MILK\", \"lot\": \"\", \"units\": -1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("expiresOn"))
                .andExpect(jsonPath("$.errors[*].field").value(contains("expiresOn", "lot", "units")));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "missing sku     | {\"lot\": \"A\", \"expiresOn\": \"2027-01-05\", \"units\": 1}             | sku",
        "bad sku         | {\"sku\": \"MILK 1\", \"lot\": \"A\", \"expiresOn\": \"2027-01-05\", \"units\": 1} | sku",
        "blank lot       | {\"sku\": \"MILK\", \"lot\": \" \", \"expiresOn\": \"2027-01-05\", \"units\": 1}   | lot",
        "no date         | {\"sku\": \"MILK\", \"lot\": \"A\", \"units\": 1}                            | expiresOn",
        "zero units      | {\"sku\": \"MILK\", \"lot\": \"A\", \"expiresOn\": \"2027-01-05\", \"units\": 0}   | units",
        "too many units  | {\"sku\": \"MILK\", \"lot\": \"A\", \"expiresOn\": \"2027-01-05\", \"units\": 1000001} | units",
    })
    void invalidBatchesAreRefusedWithTheField(String name, String json, String field) throws Exception {
        send("/api/batches", json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_input"))
                .andExpect(jsonPath("$.field").value(field));
    }

    @Test
    void unreadableInputIsInvalid() throws Exception {
        send("/api/batches", "{\"sku\": \"MILK\", \"lot\": \"A\", \"expiresOn\": \"31-12-2026\", \"units\": 1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_input"));
        send("/api/picks", "not json").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_input"));
        mvc.perform(get("/api/batches/abc")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_input"));
    }

    @Test
    void unknownThingsAreNotFound() throws Exception {
        mvc.perform(get("/api/batches/999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        mvc.perform(get("/api/picks/999999")).andExpect(status().isNotFound());
    }

    @Test
    void anUnknownProductHasNoStock() throws Exception {
        mvc.perform(get("/api/stock/NOTHING-HERE")).andExpect(jsonPath("$.batches.length()").value(0));
        send("/api/picks", "{\"sku\": \"NOTHING-HERE\", \"units\": 1}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.available").value(0));
    }

    @Test
    void settingsShowTheWarehouseDay() throws Exception {
        mvc.perform(get("/api/settings"))
                .andExpect(jsonPath("$.zone").value("Europe/Amsterdam"))
                .andExpect(jsonPath("$.minDaysLeft").value(0))
                .andExpect(jsonPath("$.today").value("2027-01-01"));
    }

    long batchId(ResultActions result) throws Exception {
        String location = result.andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    @Test
    void aBatchCanBeBlockedUnblockedAndWrittenOff() throws Exception {
        long id = batchId(receive("API-HOLD", "H1", "2027-01-09", 5));
        send("/api/batches/" + id + "/block", "{\"reason\": \"recall\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("blocked"))
                .andExpect(jsonPath("$.blocked").value("recall"));
        send("/api/batches/" + id + "/block", "{\"reason\": \"damaged\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("already_blocked"));
        mvc.perform(get("/api/reports/held-stock"))
                .andExpect(jsonPath("$[0].lot").value("H1"))
                .andExpect(jsonPath("$[0].blocked").value("recall"));
        send("/api/batches/" + id + "/unblock", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("pickable"))
                .andExpect(jsonPath("$.blocked").doesNotExist());

        send("/api/batches/" + id + "/write-offs", "{\"units\": 2, \"reason\": \"damaged\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.units").value(2))
                .andExpect(jsonPath("$.reason").value("damaged"))
                .andExpect(jsonPath("$.warehouseDay").value("2027-01-01"));
        send("/api/batches/" + id + "/write-offs", "{\"units\": 1, \"reason\": \"expired\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("not_expired"));
        send("/api/batches/" + id + "/write-offs", "{\"units\": 9, \"reason\": \"recall\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("not_enough_units"))
                .andExpect(jsonPath("$.available").value(3));
    }

    @Test
    void blockAndWriteOffInputIsChecked() throws Exception {
        long id = batchId(receive("API-BAD", "B1", "2027-01-09", 5));
        send("/api/batches/" + id + "/block", "{\"reason\": \"lost\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.field").value("reason"));
        send("/api/batches/" + id + "/write-offs", "{\"units\": 0, \"reason\": \"stolen\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(2));
        send("/api/batches/999999/write-offs", "{\"units\": 1, \"reason\": \"damaged\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void theWriteOffReportListsEveryReason() throws Exception {
        long old = batchId(receive("API-REP", "OLD", "2026-12-30", 4));
        send("/api/batches/" + old + "/write-offs", "{\"units\": 4, \"reason\": \"expired\"}")
                .andExpect(status().isCreated());
        mvc.perform(get("/api/reports/write-offs?from=2027-01-01&to=2027-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.units").value(4))
                .andExpect(jsonPath("$.byReason.expired").value(4))
                .andExpect(jsonPath("$.byReason.damaged").value(0))
                .andExpect(jsonPath("$.byReason.recall").value(0))
                .andExpect(jsonPath("$.bySku.API-REP").value(4))
                .andExpect(jsonPath("$.writeOffs[0].lot").value("OLD"));
        mvc.perform(get("/api/reports/write-offs?from=2026-12-01&to=2026-12-31"))
                .andExpect(jsonPath("$.units").value(0));
        mvc.perform(get("/api/reports/write-offs?from=2027-02-01&to=2027-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_input"))
                .andExpect(jsonPath("$.field").value("to"));
        mvc.perform(get("/api/reports/write-offs?from=2027-01-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_input"));
        mvc.perform(get("/api/reports/write-offs?from=yesterday&to=2027-01-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void healthProbesAnswer() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }
}
