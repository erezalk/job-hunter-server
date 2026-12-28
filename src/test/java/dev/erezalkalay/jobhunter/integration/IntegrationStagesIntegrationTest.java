package dev.erezalkalay.jobhunter.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.erezalkalay.jobhunter.IntegrationTestBase;
import dev.erezalkalay.jobhunter.support.TestApiClient;
import dev.erezalkalay.jobhunter.support.TestDataSupport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * POST /api/integrations/jobs/{id}/stages: adds interview stages to one of the
 * token owner's tickets and nothing else. Every test uses freshly created
 * users on the shared Testcontainers database.
 */
class IntegrationStagesIntegrationTest extends IntegrationTestBase {

    private static final String PASSWORD = "stages-tool-password-123";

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

    @Test
    void addsOneStageWithEveryFieldAndTheApplicationShowsIt() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");

        HttpResponse<String> response = addStages(token(alice), ticket.job(), """
                {"name":"Technical Interview","scheduledAt":"2027-01-12T10:00:00+01:00","scheduledEndAt":"2027-01-12T11:30:00+01:00",
                 "interviewerNames":"Dana, Alex","notes":"System design\\nBring laptop","outcome":"Waiting for feedback"}""");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        String stages = alice.get("/api/applications/" + ticket.application() + "/stages").body();
        assertThat(JsonPath.<List<Object>>read(stages, "$")).hasSize(1);
        assertThat(JsonPath.<String>read(stages, "$[0].name")).isEqualTo("Technical Interview");
        assertThat(JsonPath.<String>read(stages, "$[0].scheduledAt")).isEqualTo("2027-01-12T09:00:00Z");
        assertThat(JsonPath.<String>read(stages, "$[0].scheduledEndAt")).isEqualTo("2027-01-12T10:30:00Z");
        assertThat(JsonPath.<String>read(stages, "$[0].interviewerNames")).isEqualTo("Dana, Alex");
        assertThat(JsonPath.<String>read(stages, "$[0].notes")).isEqualTo("System design\nBring laptop");
        assertThat(JsonPath.<String>read(stages, "$[0].outcome")).isEqualTo("Waiting for feedback");
    }

    @Test
    void addsSeveralStagesAndAnswersOnlyTheTicketIdentityAndTheStageNamesAndTimes() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");

        HttpResponse<String> response = addStages(token(alice), ticket.job(),
                "{\"name\":\"Recruiter Call\",\"scheduledAt\":\"2027-01-05T09:00:00Z\",\"notes\":\"private note\"}",
                "{\"name\":\"Technical Interview\"}",
                "{\"name\":\"Interview\",\"scheduledAt\":\"2027-01-20T09:00:00Z\"}",
                // The same name at another time is another round, not a duplicate.
                "{\"name\":\"Interview\",\"scheduledAt\":\"2027-01-21T09:00:00Z\"}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$").keySet())
                .containsExactly("id", "company", "title", "added", "skipped");
        assertThat(JsonPath.<Number>read(response.body(), "$.id").longValue()).isEqualTo(ticket.job());
        assertThat(JsonPath.<String>read(response.body(), "$.company")).isEqualTo("Acme");
        assertThat(JsonPath.<String>read(response.body(), "$.title")).isEqualTo("Backend Engineer");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.added[*].name"))
                .containsExactly("Recruiter Call", "Technical Interview", "Interview", "Interview");
        assertThat(JsonPath.<Map<String, Object>>read(response.body(), "$.added[0]").keySet()).containsExactly("name", "scheduledAt");
        assertThat(JsonPath.<List<Object>>read(response.body(), "$.skipped")).isEmpty();
        assertThat(response.body()).doesNotContain("private note");
        assertThat(stageCount(ticket)).isEqualTo(4);
    }

    @Test
    void repeatingARequestAddsNothingASecondTime() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String token = token(alice);
        String scheduled = "{\"name\":\"Technical Interview\",\"scheduledAt\":\"2027-01-12T09:00:00Z\"}";
        assertThat(addStages(token, ticket.job(), scheduled).statusCode()).isEqualTo(201);

        for (String duplicate : List.of(
                scheduled,
                // The same instant in another offset, seconds apart, other case and spacing.
                "{\"name\":\"  technical   INTERVIEW \",\"scheduledAt\":\"2027-01-12T10:00:30+01:00\"}",
                // Without a date it cannot be told apart from the scheduled one.
                "{\"name\":\"Technical Interview\"}")) {
            HttpResponse<String> response = addStages(token, ticket.job(), duplicate);
            assertThat(response.statusCode()).as(duplicate).isEqualTo(200);
            assertThat(JsonPath.<List<Object>>read(response.body(), "$.added")).isEmpty();
            assertThat(JsonPath.<String>read(response.body(), "$.skipped[0].existingScheduledAt")).isEqualTo("2027-01-12T09:00:00Z");
        }
        assertThat(stageCount(ticket)).isEqualTo(1);
    }

    @Test
    void schedulingAnExistingUnscheduledStageIsSkippedNotDuplicatedOrChanged() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        // Added in the application itself, not through the integration.
        assertThat(alice.postJson("/api/applications/" + ticket.application() + "/stages", "{\"name\":\"HR Call\"}").statusCode()).isEqualTo(201);
        List<String> before = everything(ticket);

        HttpResponse<String> response = addStages(token(alice), ticket.job(),
                "{\"name\":\"HR call\",\"scheduledAt\":\"2027-01-12T09:00:00Z\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(response.body(), "$.skipped[0].scheduledAt")).isEqualTo("2027-01-12T09:00:00Z");
        assertThat((Object) JsonPath.read(response.body(), "$.skipped[0].existingScheduledAt")).isNull();
        assertThat(everything(ticket)).isEqualTo(before);
    }

    @Test
    void duplicatesAreSkippedWhileTheOtherStagesOfTheRequestAreAdded() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String token = token(alice);
        addStages(token, ticket.job(), "{\"name\":\"Recruiter Call\"}");

        HttpResponse<String> response = addStages(token, ticket.job(),
                "{\"name\":\"Recruiter Call\"}", "{\"name\":\"Final Round\"}", "{\"name\":\"final round\"}");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<List<String>>read(response.body(), "$.added[*].name")).containsExactly("Final Round");
        assertThat(JsonPath.<List<String>>read(response.body(), "$.skipped[*].name")).containsExactly("Recruiter Call", "final round");
        assertThat(stageCount(ticket)).isEqualTo(2);
    }

    @Test
    void concurrentIdenticalRequestsAddTheStageOnce() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String token = token(alice);

        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            calls.add(bare.sendAsync(request(token, ticket.job(), stages("{\"name\":\"Onsite\",\"scheduledAt\":\"2027-02-01T09:00:00Z\"}")),
                    BodyHandlers.ofString()));
        }
        List<Integer> statuses = calls.stream().map(call -> call.join().statusCode()).sorted().toList();

        assertThat(statuses).containsExactly(200, 200, 200, 200, 200, 200, 200, 201);
        assertThat(stageCount(ticket)).isEqualTo(1);
    }

    @Test
    void neverChangesTheTicketItsStatusOrItsExistingStages() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String application = "/api/applications/" + ticket.application();
        assertThat(alice.patchJson(application + "/status", "{\"statusCode\":\"CV_SENT\"}").statusCode()).isEqualTo(200);
        assertThat(alice.patchJson(application + "/notes", "{\"notes\":\"Ticket note\"}").statusCode()).isEqualTo(200);
        assertThat(alice.postJson(application + "/stages",
                "{\"name\":\"Phone screen\",\"scheduledAt\":\"2026-12-10T09:00:00Z\",\"outcome\":\"Passed\"}").statusCode()).isEqualTo(201);
        testData.createJobMatch(ticket.job(), 77);
        List<String> before = everything(ticket);

        // Fields that belong to the ticket are not part of the contract and have no effect.
        HttpResponse<String> response = post(token(alice), ticket.job(),
                "{\"status\":\"OFFER\",\"notes\":\"hijack\",\"stages\":[{\"name\":\"Onsite\",\"id\":1,\"statusCode\":\"OFFER\"}]}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(everything(ticket)).containsAll(before).hasSize(before.size() + 1);
    }

    @Test
    void anInvalidStageIsReportedByPositionAndNothingIsAdded() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String token = token(alice);
        String good = "{\"name\":\"Good\"}";

        assertFieldError(addStages(token, ticket.job(), good, "{\"name\":\"  \"}"), "stages[1].name");
        assertFieldError(addStages(token, ticket.job(), good, "{\"notes\":\"no name\"}"), "stages[1].name");
        assertFieldError(addStages(token, ticket.job(), good, "{\"name\":\"" + "x".repeat(256) + "\"}"), "stages[1].name");
        assertFieldError(addStages(token, ticket.job(), good, "{\"name\":\"A\",\"interviewerNames\":\"" + "x".repeat(501) + "\"}"),
                "stages[1].interviewerNames");
        assertFieldError(addStages(token, ticket.job(), good, "{\"name\":\"A\",\"outcome\":\"" + "x".repeat(256) + "\"}"), "stages[1].outcome");
        assertFieldError(addStages(token, ticket.job(), good, "{\"name\":\"A\",\"scheduledEndAt\":\"2027-01-01T10:00:00Z\"}"),
                "stages[1].scheduledEndAt");
        assertFieldError(addStages(token, ticket.job(), good,
                "{\"name\":\"A\",\"scheduledAt\":\"2027-01-01T10:00:00Z\",\"scheduledEndAt\":\"2027-01-01T10:00:00Z\"}"), "stages[1].scheduledEndAt");
        assertFieldError(post(token, ticket.job(), "{\"stages\":[]}"), "stages");
        assertFieldError(post(token, ticket.job(), "{}"), "stages");
        assertFieldError(addStages(token, ticket.job(), java.util.Collections.nCopies(21, good).toArray(String[]::new)), "stages");
        assertThat(post(token, ticket.job(), "{\"stages\":[null]}").statusCode()).isEqualTo(400);
        assertThat(addStages(token, ticket.job(), good, "{\"name\":\"A\",\"scheduledAt\":\"next Tuesday\"}").statusCode()).isEqualTo(400);

        assertThat(stageCount(ticket)).isZero();
    }

    @Test
    void anUnknownOrAnotherUsersTicketIsNotFoundAndGetsNoStage() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        Ticket bobs = addTicket(bob, "Bob Role", "Bob Co");
        String aliceToken = token(alice);

        for (long id : List.of(bobs.job(), Long.MAX_VALUE)) {
            HttpResponse<String> response = addStages(aliceToken, id, "{\"name\":\"Intrusion\"}");
            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(JsonPath.<String>read(response.body(), "$.code")).isEqualTo("JOB_NOT_FOUND");
            assertThat(response.body()).doesNotContain("Bob");
        }
        assertThat(stageCount(bobs)).isZero();
        assertThat(addStages(token(bob), bobs.job(), "{\"name\":\"Own stage\"}").statusCode()).isEqualTo(201);
    }

    @Test
    void requiresAValidBearerTokenAndIsAddOnly() throws Exception {
        TestApiClient alice = newUser("alice");
        Ticket ticket = addTicket(alice, "Backend Engineer", "Acme");
        String token = token(alice);

        assertThat(addStages(null, ticket.job(), "{\"name\":\"A\"}").statusCode()).isEqualTo(401);
        assertThat(addStages("jh_not-a-real-token", ticket.job(), "{\"name\":\"A\"}").statusCode()).isEqualTo(401);
        // A logged-in browser session is not an integration credential.
        assertThat(alice.postJson(path(ticket.job()), stages("{\"name\":\"A\"}")).statusCode()).isEqualTo(401);
        for (String method : List.of("GET", "PUT", "PATCH", "DELETE")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path(ticket.job())))
                    .header("Authorization", "Bearer " + token).method(method, BodyPublishers.noBody()).build();
            assertThat(bare.send(request, BodyHandlers.ofString()).statusCode()).as(method).isEqualTo(405);
        }
        long tokenId = JsonPath.<Number>read(alice.get("/api/settings/integrations/tokens").body(), "$[0].id").longValue();
        assertThat(alice.deleteRequest("/api/settings/integrations/tokens/" + tokenId).statusCode()).isEqualTo(204);
        assertThat(addStages(token, ticket.job(), "{\"name\":\"A\"}").statusCode()).isEqualTo(401);

        assertThat(stageCount(ticket)).isZero();
    }

    // --- helpers -------------------------------------------------------------

    private record Ticket(long job, long application) {
    }

    private Ticket addTicket(TestApiClient client, String title, String company) throws Exception {
        HttpResponse<String> response = client.postJson("/api/board/jobs",
                "{\"title\":\"" + title + "\",\"companyName\":\"" + company + "\"}");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        long job = JsonPath.<Number>read(response.body(), "$.jobId").longValue();
        List<Number> applications = JsonPath.read(client.get("/api/board").body(), "$[?(@.jobId == " + job + ")].applicationId");
        return new Ticket(job, applications.get(0).longValue());
    }

    private TestApiClient newUser(String name) throws Exception {
        String email = name + "-stages-" + run + "@jobhunter.local";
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

    private static String path(long jobId) {
        return "/api/integrations/jobs/" + jobId + "/stages";
    }

    private static String stages(String... stages) {
        return "{\"stages\":[" + String.join(",", stages) + "]}";
    }

    private HttpResponse<String> addStages(String bearer, long jobId, String... stages) throws Exception {
        return post(bearer, jobId, stages(stages));
    }

    private HttpResponse<String> post(String bearer, long jobId, String body) throws Exception {
        return bare.send(request(bearer, jobId, body), BodyHandlers.ofString());
    }

    private HttpRequest request(String bearer, long jobId, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path(jobId)))
                .header("Content-Type", "application/json").POST(BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return request.build();
    }

    private static void assertFieldError(HttpResponse<String> response, String field) {
        assertThat(response.statusCode()).as(field + ": " + response.body()).isEqualTo(400);
        assertThat(JsonPath.<List<String>>read(response.body(), "$.fieldErrors[*].field")).containsExactly(field);
    }

    private int stageCount(Ticket ticket) {
        return testData.count("SELECT count(*) FROM application_stages WHERE application_id = ?", ticket.application());
    }

    /** Every column (timestamps included) of the job, ticket, history, stages and match, one row each. */
    private List<String> everything(Ticket ticket) {
        List<String> rows = new ArrayList<>();
        rows.addAll(testData.strings("SELECT 'job' || j::text FROM jobs j WHERE id = ?", ticket.job()));
        rows.addAll(testData.strings("SELECT 'application' || a::text FROM applications a WHERE id = ?", ticket.application()));
        rows.addAll(testData.strings("SELECT 'history' || h::text FROM application_status_history h WHERE application_id = ? ORDER BY id",
                ticket.application()));
        rows.addAll(testData.strings("SELECT 'stage' || s::text FROM application_stages s WHERE application_id = ? ORDER BY id",
                ticket.application()));
        rows.addAll(testData.strings("SELECT 'match' || m::text FROM job_matches m WHERE job_id = ?", ticket.job()));
        return rows;
    }
}
