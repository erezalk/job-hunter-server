package dev.erezalkalay.jobhunter.job;

import static org.assertj.core.api.Assertions.assertThat;

import dev.erezalkalay.jobhunter.jobmatch.ai.AiMatchRequest;
import dev.erezalkalay.jobhunter.jobmatch.ai.JobMatchPromptBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The one location line the AI evaluation sees (prompt and fingerprint) is
 * built from the independent country and city fields.
 */
class JobLocationTextTest {

    @ParameterizedTest(name = "city={0}, country={1} -> \"{2}\"")
    @CsvSource(nullValues = "NULL", value = {
            "Berlin, Germany, 'Berlin, Germany'",
            "Berlin, NULL, Berlin",
            "NULL, Germany, Germany",
            "NULL, NULL, ''",
            "'  ', ' ', ''",
            "' Munich ', ' Germany ', 'Munich, Germany'",
    })
    void cityAndCountryFormOneLocationLine(String city, String country, String expected) {
        assertThat(JobService.locationText(job(city, country))).isEqualTo(expected);
    }

    @Test
    void aJobMigratedFromTheSingleLocationKeepsItsAiInputAndPrompt() {
        // V6 moved "Berlin, Germany" into city and left country empty: the AI input is exactly the old location.
        Job migrated = job("Berlin, Germany", null);
        Job split = job("Berlin", "Germany");

        assertThat(JobService.aiInput(migrated)).isEqualTo(String.join("\u0000", "Backend Engineer", "", "Berlin, Germany", "", ""));
        assertThat(JobService.aiInput(split)).isEqualTo(JobService.aiInput(migrated));

        String prompt = new JobMatchPromptBuilder().userPrompt(new AiMatchRequest(
                "CV", "Backend Engineer", null, JobService.locationText(split), null, null));
        assertThat(prompt).contains("Location: Berlin, Germany\n");
        assertThat(new JobMatchPromptBuilder().userPrompt(new AiMatchRequest(
                "CV", "Backend Engineer", null, JobService.locationText(job(null, null)), null, null)))
                .doesNotContain("Location:");
    }

    @Test
    void changingCountryOrCityChangesTheAiInput() {
        String base = JobService.aiInput(job("Berlin", "Germany"));
        assertThat(JobService.aiInput(job("Munich", "Germany"))).isNotEqualTo(base);
        assertThat(JobService.aiInput(job("Berlin", "USA"))).isNotEqualTo(base);
    }

    private static Job job(String city, String country) {
        Job job = new Job(null, "Backend Engineer");
        job.setCity(city);
        job.setCountry(country);
        return job;
    }
}
