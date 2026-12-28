package dev.erezalkalay.jobhunter.board;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.erezalkalay.jobhunter.IntegrationTestBase;
import dev.erezalkalay.jobhunter.support.TestApiClient;
import dev.erezalkalay.jobhunter.support.TestDataSupport;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

class BoardStageCountIntegrationTest extends IntegrationTestBase {

    private static final String OTHER_EMAIL = "stage-count-other@jobhunter.local";
    private static final String OTHER_PASSWORD = "other-password-123";

    @LocalServerPort
    private int port;

    @Autowired
    private TestDataSupport testDataSupport;

    private TestApiClient client;
    private String company;

    @BeforeEach
    void setUp() throws Exception {
        client = new TestApiClient(port);
        assertThat(client.login("test@jobhunter.local", "test-password-123").statusCode()).isEqualTo(200);
        company = "Count Co " + System.nanoTime();
    }

    @Test
    void countsEveryStageWhateverItsOutcomeOrDateAndZeroWithoutStages() throws Exception {
        int none = track(client, "No Stages");
        int some = track(client, "Some Stages");
        Instant now = Instant.now();
        addStage(client, some, "\"name\":\"Past, passed\",\"outcome\":\"Passed\",\"scheduledAt\":\"" + now.minus(9, ChronoUnit.DAYS) + "\"");
        addStage(client, some, "\"name\":\"Future\",\"scheduledAt\":\"" + now.plus(9, ChronoUnit.DAYS) + "\"");
        addStage(client, some, "\"name\":\"Unscheduled\"");

        assertThat(stageCount(client, none)).isZero();
        assertThat(stageCount(client, some)).isEqualTo(3);
    }

    @Test
    void followsAddedAndDeletedStagesInEveryStatus() throws Exception {
        int app = track(client, "Changing");
        int first = addStage(client, app, "\"name\":\"First\"");
        addStage(client, app, "\"name\":\"Second\"");
        client.patchJson("/api/applications/" + app + "/status", "{\"statusCode\":\"REJECTED\"}");
        assertThat(stageCount(client, app)).isEqualTo(2);

        assertThat(client.deleteRequest("/api/applications/" + app + "/stages/" + first).statusCode()).isEqualTo(204);
        assertThat(stageCount(client, app)).isEqualTo(1);
    }

    @Test
    void eachUsersBoardCountsOnlyItsOwnStages() throws Exception {
        testDataSupport.createUserIfMissing(OTHER_EMAIL, OTHER_PASSWORD);
        TestApiClient other = new TestApiClient(port);
        assertThat(other.login(OTHER_EMAIL, OTHER_PASSWORD).statusCode()).isEqualTo(200);
        int mine = track(client, "Same Role");
        int theirs = track(other, "Same Role");
        addStage(client, mine, "\"name\":\"Mine\"");
        addStage(other, theirs, "\"name\":\"Theirs 1\"");
        addStage(other, theirs, "\"name\":\"Theirs 2\"");

        assertThat(stageCount(client, mine)).isEqualTo(1);
        assertThat(stageCount(other, theirs)).isEqualTo(2);
    }

    private int track(TestApiClient api, String title) throws Exception {
        HttpResponse<String> response = api.postJson("/api/board/jobs",
                "{\"title\":\"" + title + "\",\"companyName\":\"" + company + "\"}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.id");
    }

    private int addStage(TestApiClient api, int applicationId, String fields) throws Exception {
        HttpResponse<String> response = api.postJson("/api/applications/" + applicationId + "/stages", "{" + fields + "}");
        assertThat(response.statusCode()).isEqualTo(201);
        return JsonPath.read(response.body(), "$.id");
    }

    private int stageCount(TestApiClient api, int applicationId) throws Exception {
        List<Integer> counts = JsonPath.read(api.get("/api/board").body(),
                "$[?(@.applicationId==" + applicationId + ")].stageCount");
        assertThat(counts).hasSize(1);
        return counts.get(0);
    }
}
