package dev.erezalkalay.jobhunter.integration;

import dev.erezalkalay.jobhunter.application.Application;
import dev.erezalkalay.jobhunter.job.Job;

/**
 * One Board ticket as get_jobs sees it, and nothing more: the job's id (the id
 * update_job takes), company, title, country, city, work model and status
 * code. Descriptions, URLs, salaries, notes, stages, scores and dates are
 * deliberately not part of the integration API's ticket view.
 */
public record IntegrationTicketResponse(
        Long id,
        String company,
        String title,
        String country,
        String city,
        String workModel,
        String status
) {

    static IntegrationTicketResponse from(Application application) {
        Job job = application.getJob();
        return new IntegrationTicketResponse(
                job.getId(),
                job.getCompany() == null ? null : job.getCompany().getName(),
                job.getTitle(),
                job.getCountry(),
                job.getCity(),
                job.getWorkModel(),
                application.getStatus().getCode());
    }
}
