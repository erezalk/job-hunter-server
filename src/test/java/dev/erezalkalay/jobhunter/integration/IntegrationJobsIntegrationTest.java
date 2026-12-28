package dev.erezalkalay.jobhunter.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.erezalkalay.jobhunter.IntegrationTestBase;
import dev.erezalkalay.jobhunter.support.TestApiClient;
import dev.erezalkalay.jobhunter.support.TestDataSupport;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * GET /api/integrations/jobs and PATCH /api/integrations/jobs/{id}: the token
 * owner's tickets only, listed with a fixed, minimal set of fields, and changed
 * only in country, city, work model and status. Every test uses freshly
 * created users, so exact results can be asserted although the Testcontainers
 * database is shared by the whole run.
 */
class IntegrationJobsIntegrationTest extends IntegrationTestBase {

    private static final String PASSWORD = "jobs-tool-password-123";
    private static final String JOBS = "/api/integrations/jobs";
    private static final List<String> TICKET_FIELDS = List.of("id", "company", "title", "country", "city", "workModel", "status");

    /** Every jobs column except id and user_id (updated_at included: a status-only update must not touch the job). */
    private static final List<String> JOB_COLUMNS = List.of("title", "company_id", "description", "description_discarded", "country",
            "city", "work_model", "url", "normalized_url", "company_key", "title_key", "salary_min", "salary_max", "currency", "source",
            "external_id", "discovered_at", "created_at", "updated_at");
    private static final List<String> APPLICATION_COLUMNS = List.of("status_code", "applied_at", "notes", "starred", "board_position",
            "created_at", "updated_at");

    @LocalServerPort
    private int port;

    @Autowired
    private TestDataSupport testData;

    // No cookie handler: exactly what the MCP server is, a cookie-less bearer client.
    private final HttpClient bare = HttpClient.newHttpClient();
    private String run;

    @BeforeEach
    void setUp() {
        run = String.valueOf(System.nanoTime());
    }

    // ===================== get_jobs =====================

    @Test
    void listsOnlyTheTokenOwnersTicketsAcrossEveryStatusWithExactlyTheSevenTicketFields() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        long rich = addJob(alice, """
                {"title":"Backend Engineer","companyName":"Acme","country":"Germany","city":"Berlin","workModel":"Hybrid",
                 "url":"https://jobs.example.com/1","salaryMin":70000,"salaryMax":90000,"currency":"EUR","description":"Java"}""");
        long rejected = addJob(alice, "{\"title\":\"Rejected Role\",\"companyName\":\"Zeta\"}");
        long lowMatch = addJob(alice, "{\"title\":\"Low Role\"}");
        setStatus(alice, rejected, "REJECTED");
        setStatus(alice, lowMatch, "LOW_MATCH");
        testData.createJobMatch(rich, 81);
        addJob(bob, "{\"title\":\"Bob Role\",\"companyName\":\"Acme\",\"country\":\"Germany\"}");

        HttpResponse<String> response = get(token(alice), JOBS);

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(JsonPath.<Map<String, Object>>read(body, "$").keySet())
                .containsExactly("jobs", "page", "pageSize", "totalJobs", "totalPages");
        assertThat(JsonPath.<List<Map<String, Object>>>read(body, "$.jobs")).containsExactly(
                ticket(rich, "Acme", "Backend Engineer", "Germany", "Berlin", "Hybrid", "NEW"),
                ticket(rejected, "Zeta", "Rejected Role", null, null, null, "REJECTED"),
                ticket(lowMatch, null, "Low Role", null, null, null, "LOW_MATCH"));
        for (Map<String, Object> ticket : JsonPath.<List<Map<String, Object>>>read(body, "$.jobs")) {
            assertThat(ticket.keySet()).containsExactlyElementsOf(TICKET_FIELDS);
        }
        assertThat(body).doesNotContain("description", "Java", "jobs.example.com", "70000", "EUR", "fitScore", "81", "Bob Role");
        assertThat((Integer) JsonPath.read(body, "$.totalJobs")).isEqualTo(3);
        assertThat((Integer) JsonPath.read(body, "$.page")).isEqualTo(1);
        assertThat((Integer) JsonPath.read(body, "$.pageSize")).isEqualTo(50);
        assertThat((Integer) JsonPath.read(body, "$.totalPages")).isEqualTo(1);
    }

    @Test
    void filtersByCompanyCountryCityAndStatusIgnoringCaseAndWhitespaceAndCombinesThem() throws Exception {
        TestApiClient alice = newUser("alice");
        long berlin = addJob(alice, "{\"title\":\"A\",\"companyName\":\"Acme  GmbH\",\"country\":\"Germany\",\"city\":\"Berlin\"}");
        long munich = addJob(alice, "{\"title\":\"B\",\"companyName\":\"acme gmbh\",\"country\":\"germany\",\"city\":\"Munich\"}");
        long telAviv = addJob(alice, "{\"title\":\"C\",\"companyName\":\"Other\",\"country\":\"Israel\",\"city\":\"Tel Aviv\"}");
        long migrated = addJob(alice, "{\"title\":\"D\",\"city\":\"Berlin, Germany\"}");
        setStatus(alice, munich, "REJECTED");
        String token = token(alice);

        assertThat(ids(token, JOBS + "?company=" + q(" ACME gmbh "))).containsExactly(berlin, munich);
        assertThat(ids(token, JOBS + "?country=GERMANY")).containsExactly(berlin, munich);
        assertThat(ids(token, JOBS + "?city=berlin")).containsExactly(berlin);
        assertThat(ids(token, JOBS + "?status=rejected")).containsExactly(munich);
        assertThat(ids(token, JOBS + "?country=Germany&status=NEW")).containsExactly(berlin);
        assertThat(ids(token, JOBS + "?company=Other&country=Germany")).isEmpty();
        // City is matched as a whole value, never as a part of it.
        assertThat(ids(token, JOBS + "?city=" + q("Berlin, Germany"))).containsExactly(migrated);
        // An empty filter value finds the tickets where that field is empty (e.g. no country yet).
        assertThat(ids(token, JOBS + "?country=")).containsExactly(migrated);
        assertThat(ids(token, JOBS + "?company=")).containsExactly(migrated);
        assertThat(ids(token, JOBS)).containsExactly(berlin, munich, telAviv, migrated);
    }

    @Test
    void anUnknownStatusOrAnUnsupportedOrRepeatedParameterIsAFieldErrorNotIgnored() throws Exception {
        TestApiClient alice = newUser("alice");
        String token = token(alice);

        HttpResponse<String> status = get(token, JOBS + "?status=APPLIED");
        assertThat(status.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(status.body(), "$.fieldErrors[0].field")).isEqualTo("status");
        assertThat(JsonPath.<String>read(status.body(), "$.fieldErrors[0].message")).contains("NEW", "LOW_MATCH");

        for (String bad : List.of("includeDescription=true", "title=Dev", "userId=1")) {
            HttpResponse<String> response = get(token, JOBS + "?" + bad);
            assertThat(response.statusCode()).as(bad).isEqualTo(400);
            assertThat(JsonPath.<String>read(response.body(), "$.fieldErrors[0].field")).isEqualTo(bad.substring(0, bad.indexOf('=')));
        }
        assertThat(get(token, JOBS + "?country=Germany&country=Israel").statusCode()).isEqualTo(400);
    }

    @Test
    void pagesAreStableAndBounded() throws Exception {
        TestApiClient alice = newUser("alice");
        List<Long> all = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            all.add(addJob(alice, "{\"title\":\"Role " + i + "\"}"));
        }
        String token = token(alice);

        HttpResponse<String> second = get(token, JOBS + "?page=2&pageSize=2");
        assertThat(JsonPath.<List<Integer>>read(second.body(), "$.jobs[*].id"))
                .containsExactly(all.get(2).intValue(), all.get(3).intValue());
        assertThat((Integer) JsonPath.read(second.body(), "$.totalJobs")).isEqualTo(5);
        assertThat((Integer) JsonPath.read(second.body(), "$.totalPages")).isEqualTo(3);
        assertThat(ids(token, JOBS + "?page=3&pageSize=2")).containsExactly(all.get(4));
        assertThat(ids(token, JOBS + "?page=4&pageSize=2")).isEmpty();
        assertThat(ids(token, JOBS + "?pageSize=100")).hasSize(5);

        for (String bad : List.of("?page=0", "?pageSize=0", "?pageSize=101", "?page=abc")) {
            assertThat(get(token, JOBS + bad).statusCode()).as(bad).isEqualTo(400);
        }
    }

    @Test
    void listingRequiresAValidBearerTokenAndNoBrowserSessionCanUseIt() throws Exception {
        TestApiClient alice = newUser("alice");
        String token = token(alice);
        assertThat(get(null, JOBS).statusCode()).isEqualTo(401);
        assertThat(get("jh_not-a-real-token", JOBS).statusCode()).isEqualTo(401);
        // The logged-in browser session (cookie) is ignored by the integration chain.
        assertThat(alice.get(JOBS).statusCode()).isEqualTo(401);
        // A revoked token stops working at once.
        String id = JsonPath.read(alice.get("/api/settings/integrations/tokens").body(), "$[0].id").toString();
        assertThat(alice.deleteRequest("/api/settings/integrations/tokens/" + id).statusCode()).isEqualTo(204);
        assertThat(get(token, JOBS).statusCode()).isEqualTo(401);
    }

    // ===================== update_job =====================

    static Stream<Arguments> singleFieldUpdates() {
        return Stream.of(
                Arguments.of("{\"country\":\"Spain\"}", "country", "Spain"),
                Arguments.of("{\"country\":null}", "country", null),
                Arguments.of("{\"country\":\"\"}", "country", null),
                Arguments.of("{\"city\":\"Madrid\"}", "city", "Madrid"),
                Arguments.of("{\"city\":null}", "city", null),
                Arguments.of("{\"workModel\":\"Remote\"}", "work_model", "Remote"),
                Arguments.of("{\"workModel\":null}", "work_model", null),
                Arguments.of("{\"workModel\":\"\"}", "work_model", null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("singleFieldUpdates")
    void updatingOneJobFieldChangesOnlyThatColumnAndLeavesEveryOtherTicketValueExactlyAsItWas(
            String body, String column, String expected) throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        Map<String, String> jobBefore = jobRow(ticket.job());
        Map<String, String> applicationBefore = applicationRow(ticket.application());
        List<String> othersBefore = everythingElse(ticket);

        HttpResponse<String> response = patch(token(alice), ticket.job(), body);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String stored = expected == null ? "<null>" : expected;
        Map<String, String> jobAfter = jobRow(ticket.job());
        assertThat(jobAfter.get(column)).isEqualTo(stored);
        // Every other job column is byte-for-byte the same (only the audited updated_at moves).
        Map<String, String> expectedJob = new LinkedHashMap<>(jobBefore);
        expectedJob.put(column, stored);
        expectedJob.remove("updated_at");
        jobAfter.remove("updated_at");
        assertThat(jobAfter).isEqualTo(expectedJob);
        // The ticket itself, its history, stages, AI match and the company are untouched.
        assertThat(applicationRow(ticket.application())).isEqualTo(applicationBefore);
        assertThat(everythingElse(ticket)).isEqualTo(othersBefore);
    }

    @Test
    void updatingTheStatusChangesItLikeTheBoardAndLeavesEveryJobValueAndEverythingElseUnchanged() throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        Map<String, String> jobBefore = jobRow(ticket.job());
        Map<String, String> applicationBefore = applicationRow(ticket.application());
        List<String> othersBefore = everythingElse(ticket);
        int historyBefore = historyCount(ticket.application());

        HttpResponse<String> response = patch(token(alice), ticket.job(), "{\"status\":\"cv_sent\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$")).containsExactly(
                Map.entry("id", (int) ticket.job()), Map.entry("status", "CV_SENT"));
        // Not a single job column changes, not even updated_at.
        assertThat(jobRow(ticket.job())).isEqualTo(jobBefore);
        // Exactly what a Board move does: new status, one history entry, applied date on the first CV_SENT, top of the column.
        Map<String, String> applicationAfter = applicationRow(ticket.application());
        assertThat(applicationAfter.get("status_code")).isEqualTo("CV_SENT");
        assertThat(applicationAfter.get("applied_at")).isNotEqualTo("<null>");
        assertThat(historyCount(ticket.application())).isEqualTo(historyBefore + 1);
        for (String unchanged : List.of("notes", "starred", "created_at")) {
            assertThat(applicationAfter.get(unchanged)).as(unchanged).isEqualTo(applicationBefore.get(unchanged));
        }
        // Stages, AI match and company are untouched; the history only gained the CV_SENT entry (after the existing one).
        List<String> othersAfter = new ArrayList<>(everythingElse(ticket));
        assertThat(othersAfter.remove(1)).startsWith("CV_SENT|");
        assertThat(othersAfter).isEqualTo(othersBefore);

        // The same status again is a no-op: no history entry, nothing moves.
        Map<String, String> settled = applicationRow(ticket.application());
        assertThat(patch(token(alice), ticket.job(), "{\"status\":\"CV_SENT\"}").statusCode()).isEqualTo(200);
        assertThat(applicationRow(ticket.application())).isEqualTo(settled);
        assertThat(historyCount(ticket.application())).isEqualTo(historyBefore + 1);
    }

    @Test
    void updatesSeveralAllowedFieldsTogetherAndAnswersOnlyTheIdAndTheChangedFields() throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        String descriptionBefore = jobRow(ticket.job()).get("description");

        HttpResponse<String> response = patch(token(alice), ticket.job(),
                "{\"country\":\"  Spain \",\"city\":null,\"workModel\":\"ONSITE\",\"status\":\"Low_Match\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        Map<String, Object> confirmation = new LinkedHashMap<>();
        confirmation.put("id", (int) ticket.job());
        confirmation.put("country", "Spain");
        confirmation.put("city", null);
        confirmation.put("workModel", "Onsite");
        confirmation.put("status", "LOW_MATCH");
        assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$")).containsExactlyEntriesOf(confirmation);
        Map<String, String> job = jobRow(ticket.job());
        assertThat(List.of(job.get("country"), job.get("city"), job.get("work_model"))).containsExactly("Spain", "<null>", "Onsite");
        // Moving to Low Match by hand never discards the description (only an AI evaluation does).
        assertThat(job.get("description")).isEqualTo(descriptionBefore);
    }

    @Test
    void workModelAndStatusMustBeSupportedValuesAndStatusCannotBeCleared() throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        String token = token(alice);
        Map<String, String> jobBefore = jobRow(ticket.job());
        Map<String, String> applicationBefore = applicationRow(ticket.application());

        for (String body : List.of("{\"workModel\":\"On-site\"}", "{\"workModel\":\"Flexible\"}", "{\"workModel\":\"Remote first\"}")) {
            HttpResponse<String> response = patch(token, ticket.job(), body);
            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(JsonPath.<String>read(response.body(), "$.fieldErrors[0].field")).isEqualTo("workModel");
            assertThat(JsonPath.<String>read(response.body(), "$.fieldErrors[0].message")).contains("Remote", "Hybrid", "Onsite");
        }
        for (String body : List.of("{\"status\":\"APPLIED\"}", "{\"status\":null}", "{\"status\":\"\"}", "{\"status\":\"  \"}")) {
            HttpResponse<String> response = patch(token, ticket.job(), body);
            assertThat(response.statusCode()).as(body).isEqualTo(400);
            assertThat(JsonPath.<String>read(response.body(), "$.fieldErrors[0].field")).isEqualTo("status");
        }
        assertThat(jobRow(ticket.job())).isEqualTo(jobBefore);
        assertThat(applicationRow(ticket.application())).isEqualTo(applicationBefore);
    }

    @Test
    void anyInvalidFieldRejectsTheWholeUpdateAndChangesNothing() throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        String token = token(alice);
        Map<String, String> jobBefore = jobRow(ticket.job());
        Map<String, String> applicationBefore = applicationRow(ticket.application());
        List<String> othersBefore = everythingElse(ticket);

        Map<String, List<String>> invalid = new LinkedHashMap<>();
        invalid.put("{\"country\":\"Spain\",\"status\":\"APPLIED\"}", List.of("status"));
        invalid.put("{\"status\":\"OFFER\",\"workModel\":\"Flexible\"}", List.of("workModel"));
        invalid.put("{\"city\":\"" + "x".repeat(256) + "\",\"country\":\"Spain\"}", List.of("city"));
        invalid.put("{\"country\":5,\"city\":\"Madrid\"}", List.of("country"));
        invalid.put("{\"status\":[\"OFFER\"]}", List.of("status"));
        invalid.put("{\"workModel\":\"Flexible\",\"status\":null}", List.of("workModel", "status"));
        for (Map.Entry<String, List<String>> bad : invalid.entrySet()) {
            HttpResponse<String> response = patch(token, ticket.job(), bad.getKey());
            assertThat(response.statusCode()).as(bad.getKey()).isEqualTo(400);
            assertThat(JsonPath.<List<String>>read(response.body(), "$.fieldErrors[*].field")).as(bad.getKey())
                    .containsExactlyElementsOf(bad.getValue());
        }
        assertThat(JsonPath.<String>read(patch(token, ticket.job(), "{}").body(), "$.message"))
                .isEqualTo("Provide at least one of country, city, workModel and status to change");
        assertThat(patch(token, ticket.job(), "[]").statusCode()).isEqualTo(400);
        assertThat(patch(token, ticket.job(), "not json").statusCode()).isEqualTo(400);

        assertThat(jobRow(ticket.job())).isEqualTo(jobBefore);
        assertThat(applicationRow(ticket.application())).isEqualTo(applicationBefore);
        assertThat(everythingElse(ticket)).isEqualTo(othersBefore);
    }

    @Test
    void everyOtherFieldIsRefusedEvenNextToAnAllowedOneAndNothingChanges() throws Exception {
        TestApiClient alice = newUser("alice");
        Rich ticket = richTicket(alice);
        String token = token(alice);
        Map<String, String> jobBefore = jobRow(ticket.job());
        Map<String, String> applicationBefore = applicationRow(ticket.application());

        for (String field : List.of("title", "companyName", "company", "description", "url", "salaryMin", "salaryMax", "currency",
                "source", "location", "region", "notes", "starred", "id", "userId")) {
            HttpResponse<String> response = patch(token, ticket.job(), "{\"country\":\"Spain\",\"" + field + "\":\"x\"}");
            assertThat(response.statusCode()).as(field).isEqualTo(400);
            assertThat(JsonPath.<List<String>>read(response.body(), "$.fieldErrors[*].field")).as(field).containsExactly(field);
            assertThat(JsonPath.<String>read(response.body(), "$.fieldErrors[0].message")).contains("is not an editable field");
        }
        assertThat(jobRow(ticket.job())).isEqualTo(jobBefore);
        assertThat(applicationRow(ticket.application())).isEqualTo(applicationBefore);
    }

    @Test
    void anUnknownOrAnotherUsersIdIsNotFoundAndNothingIsCreatedOrChanged() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        long bobsJob = addJob(bob, "{\"title\":\"Bob Role\",\"country\":\"Israel\"}");
        long bobsApplication = applicationOf(bob, bobsJob);
        String aliceToken = token(alice);
        long aliceId = testData.userId("alice-" + run + "@jobhunter.local");
        Map<String, String> bobsJobRow = jobRow(bobsJob);
        Map<String, String> bobsApplicationRow = applicationRow(bobsApplication);
        int jobsBefore = testData.count("SELECT count(*) FROM jobs");

        for (long id : List.of(bobsJob, Long.MAX_VALUE, 0L)) {
            HttpResponse<String> response = patch(aliceToken, id, "{\"country\":\"Hijacked\",\"status\":\"OFFER\"}");
            assertThat(response.statusCode()).as("id " + id).isEqualTo(404);
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("JOB_NOT_FOUND");
        }
        assertThat(patch(aliceToken, "abc", "{\"country\":\"X\"}").statusCode()).isEqualTo(400);

        assertThat(jobRow(bobsJob)).isEqualTo(bobsJobRow);
        assertThat(applicationRow(bobsApplication)).isEqualTo(bobsApplicationRow);
        assertThat(testData.count("SELECT count(*) FROM jobs")).isEqualTo(jobsBefore);
        assertThat(testData.count("SELECT count(*) FROM jobs WHERE user_id = ?", aliceId)).isZero();
    }

    @Test
    void updatingRequiresAValidBearerTokenAndTheBrowserApiStillRefusesTheToken() throws Exception {
        TestApiClient alice = newUser("alice");
        long job = addJob(alice, "{\"title\":\"Guarded Role\"}");
        String token = token(alice);
        Map<String, String> before = jobRow(job);

        assertThat(patch(null, job, "{\"country\":\"X\"}").statusCode()).isEqualTo(401);
        assertThat(patch("jh_not-a-real-token", job, "{\"country\":\"X\"}").statusCode()).isEqualTo(401);
        // The logged-in browser session (cookie + CSRF) cannot use the integration endpoint...
        assertThat(alice.patchJson(JOBS + "/" + job, "{\"country\":\"X\"}").statusCode()).isEqualTo(401);
        // ...and the token cannot use the browser's own job API.
        HttpResponse<String> viaBrowserApi = bare.send(HttpRequest.newBuilder(URI.create(base() + "/api/jobs/" + job))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method("PATCH", BodyPublishers.ofString("{\"title\":\"X\"}")).build(), BodyHandlers.ofString());
        assertThat(viaBrowserApi.statusCode()).isIn(401, 403);

        assertThat(jobRow(job)).isEqualTo(before);
    }

    // --- helpers -------------------------------------------------------------

    private record Rich(long job, long application, long companyId) {
    }

    /** A ticket with every kind of data: all job fields, a migrated-looking city, notes, star, stages, history and an AI match. */
    private Rich richTicket(TestApiClient client) throws Exception {
        long job = addJob(client, """
                {"title":"Rich  Role","companyName":"Rich Co %s","country":"Germany","city":"Berlin","workModel":"hybrid",
                 "url":"https://jobs.example.com/rich?ref=1","salaryMin":100,"salaryMax":150,"currency":"EUR",
                 "description":"Senior Java engineer."}""".formatted(run));
        long application = applicationOf(client, job);
        // A value as the migration left it (never trimmed) and a work model outside the supported list.
        testData.update("UPDATE jobs SET city = '  Berlin,  Germany ', work_model = 'REMOTE-first' WHERE id = ?", job);
        assertThat(client.patchJson("/api/applications/" + application + "/notes", "{\"notes\":\"Call Monday\"}").statusCode())
                .isEqualTo(200);
        assertThat(client.patchJson("/api/applications/" + application + "/starred", "{\"starred\":true}").statusCode())
                .isEqualTo(200);
        assertThat(client.postJson("/api/applications/" + application + "/stages",
                "{\"name\":\"Phone screen\",\"scheduledAt\":\"2026-12-10T09:00:00Z\",\"interviewerNames\":\"Dana\"}").statusCode())
                .isEqualTo(201);
        testData.createJobMatch(job, 77);
        long companyId = Long.parseLong(jobRow(job).get("company_id"));
        return new Rich(job, application, companyId);
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private TestApiClient newUser(String name) throws Exception {
        String email = name + "-" + run + "@jobhunter.local";
        testData.createUserIfMissing(email, PASSWORD);
        TestApiClient client = new TestApiClient(port);
        assertThat(client.login(email, PASSWORD).statusCode()).isEqualTo(200);
        return client;
    }

    private String token(TestApiClient client) throws Exception {
        HttpResponse<String> response = client.postJson("/api/settings/integrations/tokens", "{}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.token");
    }

    /** Adds a job through the Board (session) and returns its job id. */
    private long addJob(TestApiClient client, String json) throws Exception {
        HttpResponse<String> response = client.postJson("/api/board/jobs", json);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return JsonPath.<Number>read(response.body(), "$.jobId").longValue();
    }

    private long applicationOf(TestApiClient client, long jobId) throws Exception {
        List<Number> ids = JsonPath.read(client.get("/api/board").body(), "$[?(@.jobId == " + jobId + ")].applicationId");
        return ids.get(0).longValue();
    }

    private void setStatus(TestApiClient client, long jobId, String status) throws Exception {
        assertThat(client.patchJson("/api/applications/" + applicationOf(client, jobId) + "/status",
                "{\"statusCode\":\"" + status + "\"}").statusCode()).isEqualTo(200);
    }

    private static Map<String, Object> ticket(long id, String company, String title, String country, String city, String workModel,
                                              String status) {
        Map<String, Object> ticket = new LinkedHashMap<>();
        ticket.put("id", (int) id);
        ticket.put("company", company);
        ticket.put("title", title);
        ticket.put("country", country);
        ticket.put("city", city);
        ticket.put("workModel", workModel);
        ticket.put("status", status);
        return ticket;
    }

    private HttpResponse<String> get(String bearer, String pathAndQuery) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + pathAndQuery)).GET();
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return bare.send(request.build(), BodyHandlers.ofString());
    }

    private List<Long> ids(String bearer, String pathAndQuery) throws Exception {
        HttpResponse<String> response = get(bearer, pathAndQuery);
        assertThat(response.statusCode()).as(pathAndQuery + ": " + response.body()).isEqualTo(200);
        return JsonPath.<List<Number>>read(response.body(), "$.jobs[*].id").stream().map(Number::longValue).toList();
    }

    private HttpResponse<String> patch(String bearer, Object id, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + JOBS + "/" + id))
                .header("Content-Type", "application/json")
                .method("PATCH", BodyPublishers.ofString(json));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return bare.send(request.build(), BodyHandlers.ofString());
    }

    private static String q(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private Map<String, String> jobRow(long jobId) {
        return row("jobs", JOB_COLUMNS, jobId);
    }

    private Map<String, String> applicationRow(long applicationId) {
        return row("applications", APPLICATION_COLUMNS, applicationId);
    }

    /** The given columns of one row, as text ("<null>" for NULL), in column order. */
    private Map<String, String> row(String table, List<String> columns, long id) {
        Map<String, String> row = new LinkedHashMap<>();
        for (String column : columns) {
            row.put(column, testData.strings("SELECT coalesce(" + column + "::text, '<null>') FROM " + table + " WHERE id = ?", id).get(0));
        }
        return row;
    }

    private int historyCount(long applicationId) {
        return testData.count("SELECT count(*) FROM application_status_history WHERE application_id = ?", applicationId);
    }

    /** Status history, stages, AI match and the company of the ticket, as comparable text. */
    private List<String> everythingElse(Rich ticket) {
        List<String> rows = new ArrayList<>();
        rows.addAll(testData.strings("SELECT status_code || '|' || entered_at || '|' || coalesce(notes, '-') "
                + "FROM application_status_history WHERE application_id = ? ORDER BY id", ticket.application()));
        rows.addAll(testData.strings("SELECT name || '|' || coalesce(scheduled_at::text, '-') || '|' || coalesce(interviewer_names, '-') "
                + "|| '|' || updated_at FROM application_stages WHERE application_id = ? ORDER BY id", ticket.application()));
        rows.addAll(testData.strings("SELECT match_score || '|' || coalesce(fingerprint, '-') || '|' || created_at "
                + "FROM job_matches WHERE job_id = ?", ticket.job()));
        rows.addAll(testData.strings("SELECT name || '|' || name_key || '|' || coalesce(website, '-') || '|' || updated_at "
                + "FROM companies WHERE id = ?", ticket.companyId()));
        return rows;
    }
}
