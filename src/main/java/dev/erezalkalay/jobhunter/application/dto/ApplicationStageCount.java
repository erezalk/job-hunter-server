package dev.erezalkalay.jobhunter.application.dto;

/** How many interview stages one application has (applications without stages are simply absent). */
public record ApplicationStageCount(Long applicationId, long stageCount) {
}
