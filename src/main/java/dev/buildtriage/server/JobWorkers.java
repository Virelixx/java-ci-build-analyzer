package dev.buildtriage.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.buildtriage.Analysis.AiStatus;
import dev.buildtriage.BuildAnalyzer;
import dev.buildtriage.BuildInput;
import dev.buildtriage.LocalSettings;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
class JobWorkers {
    private static final Logger LOG = LoggerFactory.getLogger(JobWorkers.class);
    private final JobStore jobs;
    private final BuildAnalyzer analyzer;
    private final ObjectMapper json;
    private final int workerCount;
    private final int leaseSeconds;
    private ScheduledExecutorService workers;

    JobWorkers(JobStore jobs, BuildAnalyzer analyzer, ObjectMapper json,
               @Value("${TRIAGE_WORKERS:2}") int workerCount, @Value("${TRIAGE_LEASE_SECONDS:210}") int leaseSeconds) {
        if (workerCount < 1 || workerCount > 16 || leaseSeconds <= LocalSettings.ollamaTimeout().toSeconds()) {
            throw new IllegalArgumentException("Use 1 to 16 workers and a lease longer than the Ollama request timeout.");
        }
        this.jobs = jobs;
        this.analyzer = analyzer;
        this.json = json;
        this.workerCount = workerCount;
        this.leaseSeconds = leaseSeconds;
    }

    @PostConstruct
    void start() {
        workers = Executors.newScheduledThreadPool(workerCount);
        for (int index = 0; index < workerCount; index++) {
            workers.scheduleWithFixedDelay(this::poll, 0, 500, TimeUnit.MILLISECONDS);
        }
    }

    private void poll() {
        try {
            jobs.claim(leaseSeconds).ifPresent(this::analyzeJob);
        } catch (RuntimeException exception) {
            LOG.warn("A worker could not complete its poll: {}", exception.getClass().getSimpleName());
        }
    }

    private void analyzeJob(JobStore.Claim claim) {
        try {
            var result = analyzer.analyze(json.readValue(claim.input(), BuildInput.class));
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            if (result.ai().status() == AiStatus.UNAVAILABLE && claim.attempts() < JobStore.MAX_ATTEMPTS) {
                jobs.retry(claim, result.ai().hypothesis());
                return;
            }
            jobs.complete(claim, json.writeValueAsString(result));
        } catch (JsonProcessingException exception) {
            jobs.fail(claim, "Stored job or result could not be read.");
        }
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
        try {
            workers.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
