package dev.erezalkalay.jobhunter.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Per-user Board column names: {@code GET /api/application-statuses} shows the
 * current user's names next to the defaults, {@code PUT .../labels} replaces
 * them, and every other response that renders a status label uses them. Every
 * test uses freshly created users so exact values can be asserted on the shared
 * Testcontainers database.
 */
class StatusLabelsIntegrationTest extends IntegrationTestBase {

    private static final String PASSWORD = "labels-password-123";
    private static final String URL = "/api/application-statuses";
    private static final String LABELS_URL = URL + "/labels";
    private static final List<String> CODES =
            List.of("NEW", "CV_SENT", "INTERVIEW_PROCESS", "OFFER", "REJECTED", "ARCHIVED", "LOW_MATCH");
    private static final List<String> DEFAULT_LABELS =
            List.of("New", "CV Sent", "Interview", "Offer", "Rejected", "Archived", "Low Match");

    @LocalServerPort
    private int port;

    @Autowired
    private TestDataSupport testData;

    private String run;

    @BeforeEach
    void setUp() {
        run = String.valueOf(System.nanoTime());
    }

    // --- Reading and replacing -----------------------------------------------

    @Test
    void withoutCustomNamesEveryColumnShowsItsDefaultLabel() throws Exception {
        TestApiClient alice = newUser("alice");

        HttpResponse<String> response = alice.get(URL);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<List<String>>read(response.body(), "$[*].code")).containsExactlyElementsOf(CODES);
        assertThat(JsonPath.<List<String>>read(response.body(), "$[*].label")).containsExactlyElementsOf(DEFAULT_LABELS);
        assertThat(JsonPath.<List<String>>read(response.body(), "$[*].defaultLabel")).containsExactlyElementsOf(DEFAULT_LABELS);
        assertThat(JsonPath.<List<Integer>>read(response.body(), "$[*].sortOrder")).containsExactly(10, 20, 30, 40, 50, 60, 70);
        assertThat(JsonPath.<List<Boolean>>read(response.body(), "$[*].terminal"))
                .containsExactly(false, false, false, false, true, true, false);
    }

    @Test
    void savesTrimmedCustomNamesAndReturnsThemWithTheDefaults() throws Exception {
        TestApiClient alice = newUser("alice");

        HttpResponse<String> saved = putLabels(alice, Map.of("CV_SENT", "  Applied ", "OFFER", "Offer 🎉"));

        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(saved.body()).isEqualTo(alice.get(URL).body());
        assertThat(labels(alice)).containsExactly("New", "Applied", "Interview", "Offer 🎉", "Rejected", "Archived", "Low Match");
        assertThat(JsonPath.<String>read(saved.body(), "$[1].code")).isEqualTo("CV_SENT");
        assertThat(JsonPath.<String>read(saved.body(), "$[1].defaultLabel")).isEqualTo("CV Sent");
        assertThat(JsonPath.<List<String>>read(saved.body(), "$[*].defaultLabel")).containsExactlyElementsOf(DEFAULT_LABELS);
        assertThat(storedLabels("alice")).containsExactly("CV_SENT=Applied", "OFFER=Offer 🎉");
    }

    @Test
    void aPutReplacesAllNamesSoAMissingBlankOrDefaultValueRestoresTheDefault() throws Exception {
        TestApiClient alice = newUser("alice");
        putLabels(alice, Map.of("NEW", "Inbox", "CV_SENT", "Applied", "OFFER", "Offer!", "ARCHIVED", "Old"));

        // NEW missing, CV_SENT blank, OFFER equal to its default after trimming, ARCHIVED null, REJECTED newly named.
        HttpResponse<String> response = alice.putJson(LABELS_URL,
                "{\"labels\":{\"CV_SENT\":\"   \",\"OFFER\":\" Offer \",\"ARCHIVED\":null,\"REJECTED\":\"No\"}}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(labels(alice)).containsExactly("New", "CV Sent", "Interview", "Offer", "No", "Archived", "Low Match");
        assertThat(storedLabels("alice")).containsExactly("REJECTED=No");

        assertThat(putLabels(alice, Map.of()).statusCode()).isEqualTo(200);
        assertThat(labels(alice)).containsExactlyElementsOf(DEFAULT_LABELS);
        assertThat(storedLabels("alice")).isEmpty();
    }

    @Test
    void aDifferentCaseOfTheDefaultIsACustomName() throws Exception {
        TestApiClient alice = newUser("alice");

        assertThat(putLabels(alice, Map.of("CV_SENT", "CV SENT")).statusCode()).isEqualTo(200);

        assertThat(labels(alice).get(1)).isEqualTo("CV SENT");
        assertThat(storedLabels("alice")).containsExactly("CV_SENT=CV SENT");
    }

    @Test
    void namesCanBeSwappedBetweenColumnsInOneRequest() throws Exception {
        TestApiClient alice = newUser("alice");
        putLabels(alice, Map.of("NEW", "Inbox", "CV_SENT", "Applied"));

        assertThat(putLabels(alice, Map.of("NEW", "Applied", "CV_SENT", "Inbox")).statusCode()).isEqualTo(200);

        assertThat(labels(alice).subList(0, 2)).containsExactly("Applied", "Inbox");
    }

    // --- Validation ----------------------------------------------------------

    @Test
    void rejectsAnUnknownStatusCodeAndChangesNothing() throws Exception {
        TestApiClient alice = newUser("alice");
        putLabels(alice, Map.of("CV_SENT", "Applied"));

        for (String code : List.of("APPLIED", "cv_sent", "")) {
            HttpResponse<String> response = putLabels(alice, Map.of(code, "Whatever", "NEW", "Inbox"));
            assertThat(response.statusCode()).as(code).isEqualTo(400);
            assertThat(JsonPath.<String>read(response.body(), "$.message")).as(code).startsWith("Unknown application status code");
        }
        assertThat(storedLabels("alice")).containsExactly("CV_SENT=Applied");
    }

    @Test
    void rejectsANameLongerThan100Characters() throws Exception {
        TestApiClient alice = newUser("alice");

        HttpResponse<String> tooLong = putLabels(alice, Map.of("NEW", "x".repeat(101)));

        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(JsonPath.<String>read(tooLong.body(), "$.message")).isEqualTo("Column name for NEW must be at most 100 characters");
        assertThat(storedLabels("alice")).isEmpty();
        // Surrounding whitespace does not count, and exactly 100 is fine.
        assertThat(putLabels(alice, Map.of("NEW", "  " + "x".repeat(100) + "  ")).statusCode()).isEqualTo(200);
        assertThat(labels(alice).get(0)).isEqualTo("x".repeat(100));
    }

    @Test
    void rejectsTwoColumnsWithTheSameDisplayedNameIgnoringCase() throws Exception {
        TestApiClient alice = newUser("alice");
        putLabels(alice, Map.of("OFFER", "Offer!"));

        List<Map<String, String>> clashes = List.of(
                Map.of("NEW", "Applied", "CV_SENT", "applied"),
                // A custom name equal to another column's default label.
                Map.of("NEW", "cv sent"),
                Map.of("CV_SENT", "Rejected"),
                Map.of("NEW", "  INTERVIEW  "));
        for (Map<String, String> clash : clashes) {
            HttpResponse<String> response = putLabels(alice, clash);
            assertThat(response.statusCode()).as(clash.toString()).isEqualTo(400);
            assertThat(JsonPath.<String>read(response.body(), "$.message")).as(clash.toString())
                    .startsWith("Two columns cannot have the same name");
        }
        assertThat(storedLabels("alice")).containsExactly("OFFER=Offer!");
        // Reusing a default label is fine once that column is renamed.
        assertThat(putLabels(alice, Map.of("NEW", "CV Sent", "CV_SENT", "Applied")).statusCode()).isEqualTo(200);
        assertThat(labels(alice).subList(0, 2)).containsExactly("CV Sent", "Applied");
    }

    @Test
    void rejectsAMalformedBody() throws Exception {
        TestApiClient alice = newUser("alice");

        assertThat(alice.putJson(LABELS_URL, "{}").statusCode()).isEqualTo(400);
        assertThat(alice.putJson(LABELS_URL, "{\"labels\":null}").statusCode()).isEqualTo(400);
        assertThat(alice.putJson(LABELS_URL, "{\"labels\":[\"Applied\"]}").statusCode()).isEqualTo(400);
        assertThat(alice.putJson(LABELS_URL, "not json").statusCode()).isEqualTo(400);
        assertThat(storedLabels("alice")).isEmpty();
    }

    @Test
    void theDatabaseItselfRefusesAnUntrimmedOrEmptyNameAndAnUnknownStatus() throws Exception {
        newUser("alice");
        long userId = testData.userId(email("alice"));

        assertThatThrownBy(() -> testData.update(
                "INSERT INTO user_status_labels (user_id, status_code, label) VALUES (?, 'NEW', ' Inbox')", userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_user_status_labels_label_trimmed");
        assertThatThrownBy(() -> testData.update(
                "INSERT INTO user_status_labels (user_id, status_code, label) VALUES (?, 'NEW', '')", userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_user_status_labels_label_trimmed");
        assertThatThrownBy(() -> testData.update(
                "INSERT INTO user_status_labels (user_id, status_code, label) VALUES (?, 'APPLIED', 'Applied')", userId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_user_status_labels_status");
    }

    // --- Authentication and user isolation -----------------------------------

    @Test
    void requiresALoggedInSession() throws Exception {
        TestApiClient anonymous = new TestApiClient(port);
        anonymous.get("/api/auth/csrf");

        assertThat(anonymous.get(URL).statusCode()).isEqualTo(401);
        assertThat(anonymous.putJson(LABELS_URL, "{\"labels\":{}}").statusCode()).isEqualTo(401);
    }

    @Test
    void eachUserOnlySeesAndChangesTheirOwnNames() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        putLabels(alice, Map.of("CV_SENT", "Applied"));

        assertThat(labels(bob)).containsExactlyElementsOf(DEFAULT_LABELS);
        // The same name is independent per user.
        assertThat(putLabels(bob, Map.of("NEW", "Applied")).statusCode()).isEqualTo(200);
        assertThat(putLabels(bob, Map.of()).statusCode()).isEqualTo(200);

        assertThat(labels(alice).get(1)).isEqualTo("Applied");
        assertThat(storedLabels("alice")).containsExactly("CV_SENT=Applied");
        assertThat(storedLabels("bob")).isEmpty();
    }

    @Test
    void deletingAUserRemovesTheirNamesOnly() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        putLabels(alice, Map.of("CV_SENT", "Applied"));
        putLabels(bob, Map.of("CV_SENT", "Sent"));
        long aliceId = testData.userId(email("alice"));

        testData.update("DELETE FROM users WHERE id = ?", aliceId);

        assertThat(testData.count("SELECT count(*) FROM user_status_labels WHERE user_id = ?", aliceId)).isZero();
        assertThat(labels(bob).get(1)).isEqualTo("Sent");
    }

    // --- Other responses that render a status label ---------------------------

    @Test
    void applicationAndHistoryResponsesUseTheUsersNamesButKeepTheCodes() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        putLabels(alice, Map.of("NEW", "Inbox", "CV_SENT", "Applied"));

        HttpResponse<String> created = alice.postJson("/api/board/jobs", "{\"title\":\"Backend Engineer\",\"companyName\":\"Flix\"}");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(created.body(), "$.status.code")).isEqualTo("NEW");
        assertThat(JsonPath.<String>read(created.body(), "$.status.label")).isEqualTo("Inbox");
        assertThat(JsonPath.<String>read(created.body(), "$.status.defaultLabel")).isEqualTo("New");
        long id = JsonPath.<Number>read(created.body(), "$.id").longValue();

        HttpResponse<String> moved = alice.patchJson("/api/applications/" + id + "/status", "{\"statusCode\":\"CV_SENT\"}");
        assertThat(moved.statusCode()).isEqualTo(200);
        assertThat(JsonPath.<String>read(moved.body(), "$.status.code")).isEqualTo("CV_SENT");
        assertThat(JsonPath.<String>read(moved.body(), "$.status.label")).isEqualTo("Applied");
        assertThat(JsonPath.<String>read(alice.get("/api/applications/" + id).body(), "$.status.label")).isEqualTo("Applied");
        assertThat(JsonPath.<List<String>>read(alice.get("/api/applications?status=CV_SENT").body(), "$[*].status.label"))
                .containsExactly("Applied");
        assertThat(JsonPath.<List<String>>read(alice.get("/api/applications/" + id + "/status-history").body(), "$[*].status.label"))
                .containsExactly("Inbox", "Applied");
        assertThat(JsonPath.<List<String>>read(alice.get("/api/board").body(), "$[*].statusCode")).containsExactly("CV_SENT");

        // Bob's ticket shows the defaults.
        HttpResponse<String> bobs = bob.postJson("/api/board/jobs", "{\"title\":\"Backend Engineer\",\"companyName\":\"Flix\"}");
        assertThat(JsonPath.<String>read(bobs.body(), "$.status.label")).isEqualTo("New");
    }

    @Test
    void theIntegrationAddJobResponseUsesTheTokenOwnersName() throws Exception {
        TestApiClient alice = newUser("alice");
        TestApiClient bob = newUser("bob");
        putLabels(alice, Map.of("NEW", "Inbox"));
        String aliceToken = generateToken(alice);
        String bobToken = generateToken(bob);
        String job = "{\"title\":\"Data Engineer\",\"companyName\":\"Flix\"}";

        HttpResponse<String> forAlice = addJobWithToken(aliceToken, job);
        HttpResponse<String> forBob = addJobWithToken(bobToken, job);

        assertThat(forAlice.statusCode()).isEqualTo(201);
        assertThat(JsonPath.<String>read(forAlice.body(), "$.statusCode")).isEqualTo("NEW");
        assertThat(JsonPath.<String>read(forAlice.body(), "$.statusLabel")).isEqualTo("Inbox");
        assertThat(JsonPath.<String>read(forBob.body(), "$.statusLabel")).isEqualTo("New");
    }

    // --- helpers -------------------------------------------------------------

    private String email(String name) {
        return name + "-labels-" + run + "@jobhunter.local";
    }

    private TestApiClient newUser(String name) throws Exception {
        testData.createUserIfMissing(email(name), PASSWORD);
        TestApiClient client = new TestApiClient(port);
        assertThat(client.login(email(name), PASSWORD).statusCode()).isEqualTo(200);
        return client;
    }

    private static HttpResponse<String> putLabels(TestApiClient client, Map<String, String> labels) throws Exception {
        StringBuilder json = new StringBuilder("{\"labels\":{");
        labels.forEach((code, label) -> json.append(json.charAt(json.length() - 1) == '{' ? "" : ",")
                .append(TestApiClient.jsonString(code)).append(':').append(TestApiClient.jsonString(label)));
        return client.putJson(LABELS_URL, json.append("}}").toString());
    }

    private static List<String> labels(TestApiClient client) throws Exception {
        HttpResponse<String> response = client.get(URL);
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.read(response.body(), "$[*].label");
    }

    private List<String> storedLabels(String name) {
        return testData.strings("SELECT status_code || '=' || label FROM user_status_labels WHERE user_id = ? ORDER BY status_code",
                testData.userId(email(name)));
    }

    private static String generateToken(TestApiClient client) throws Exception {
        HttpResponse<String> response = client.postJson("/api/settings/integrations/tokens", "{}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.token");
    }

    private HttpResponse<String> addJobWithToken(String token, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/integrations/jobs"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(BodyPublishers.ofString(json))
                .build();
        return HttpClient.newHttpClient().send(request, BodyHandlers.ofString());
    }
}
