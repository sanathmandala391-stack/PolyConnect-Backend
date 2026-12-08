package com.polyconnect.service;

import com.polyconnect.entity.AutomationExecutionLog;
import com.polyconnect.entity.AutomationJob;
import com.polyconnect.repository.AutomationExecutionLogRepository;
import com.polyconnect.repository.AutomationJobRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;

/**
 * Tracks scheduled automation execution status, durations, errors, and execution history.
 */
@Service
public class AutomationTelemetryService {

    private final AutomationJobRepository jobRepository;
    private final AutomationExecutionLogRepository executionLogRepository;

    public AutomationTelemetryService(
        AutomationJobRepository jobRepository,
        AutomationExecutionLogRepository executionLogRepository
    ) {
        this.jobRepository = jobRepository;
        this.executionLogRepository = executionLogRepository;
    }

    @Transactional
    public AutomationExecutionLog startRun(String jobCode, String jobName, String cronExpression, String triggeredBy) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        AutomationJob job = jobRepository.findByJobCode(jobCode).orElseGet(() -> {
            AutomationJob j = new AutomationJob();
            j.setJobCode(jobCode);
            j.setJobName(jobName != null ? jobName : jobCode);
            j.setCronExpression(cronExpression);
            j.setEnabled(true);
            return j;
        });
        job.setStatus("RUNNING");
        job.setLastRunAt(now);
        job.setUpdatedAt(now);
        jobRepository.save(job);

        AutomationExecutionLog entry = new AutomationExecutionLog();
        entry.setJobCode(jobCode);
        entry.setStatus("RUNNING");
        entry.setStartedAt(now);
        entry.setTriggeredBy(triggeredBy != null ? triggeredBy : "SCHEDULER");
        return executionLogRepository.save(entry);
    }

    @Transactional
    public void completeSuccess(Long logId, String jobCode, int itemsProcessed, String summary) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        AutomationExecutionLog entry = logId != null ? executionLogRepository.findById(logId).orElse(null) : null;
        long durationMs = entry != null && entry.getStartedAt() != null
            ? Math.max(0L, java.time.Duration.between(entry.getStartedAt(), now).toMillis())
            : 0L;

        if (entry != null) {
            entry.setStatus("SUCCESS");
            entry.setFinishedAt(now);
            entry.setDurationMs(durationMs);
            entry.setItemsProcessed(itemsProcessed);
            entry.setSummary(truncate(summary, 1000));
            executionLogRepository.save(entry);
        }

        jobRepository.findByJobCode(jobCode).ifPresent(job -> {
            job.setStatus("SUCCESS");
            job.setLastSuccessAt(now);
            job.setLastDurationMs(durationMs);
            job.setItemsProcessed(itemsProcessed);
            job.setLastError(null);
            job.setUpdatedAt(now);
            jobRepository.save(job);
        });
    }

    @Transactional
    public void completeFailure(Long logId, String jobCode, String errorMessage) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        AutomationExecutionLog entry = logId != null ? executionLogRepository.findById(logId).orElse(null) : null;
        long durationMs = entry != null && entry.getStartedAt() != null
            ? Math.max(0L, java.time.Duration.between(entry.getStartedAt(), now).toMillis())
            : 0L;
        String safeError = truncate(errorMessage != null ? errorMessage : "Execution failed", 1000);

        if (entry != null) {
            entry.setStatus("FAILED");
            entry.setFinishedAt(now);
            entry.setDurationMs(durationMs);
            entry.setErrorMessage(safeError);
            executionLogRepository.save(entry);
        }

        jobRepository.findByJobCode(jobCode).ifPresent(job -> {
            job.setStatus("FAILED");
            job.setLastDurationMs(durationMs);
            job.setLastError(safeError);
            job.setUpdatedAt(now);
            jobRepository.save(job);
        });
    }

    public <T> T runTracked(String jobCode, String jobName, String cronExpression, String triggeredBy, Supplier<T> task) {
        AutomationExecutionLog execLog = startRun(jobCode, jobName, cronExpression, triggeredBy);
        try {
            T res = task.get();
            completeSuccess(execLog.getId(), jobCode, 1, "Completed successfully");
            return res;
        } catch (Exception ex) {
            completeFailure(execLog.getId(), jobCode, ex.getClass().getSimpleName() + ": " + ex.getMessage());
            throw ex;
        }
    }

    @Transactional(readOnly = true)
    public List<AutomationJob> listJobs() {
        return jobRepository.findAllByOrderByJobCodeAsc();
    }

    @Transactional(readOnly = true)
    public List<AutomationExecutionLog> listRecentLogs(String jobCode, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        if (jobCode != null && !jobCode.isBlank()) {
            return executionLogRepository.findByJobCodeOrderByStartedAtDesc(jobCode.trim(), PageRequest.of(0, safeLimit));
        }
        return executionLogRepository.findAllByOrderByStartedAtDesc(PageRequest.of(0, safeLimit));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
