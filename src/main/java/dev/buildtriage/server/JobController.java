package dev.buildtriage.server;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.buildtriage.BuildInput;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api")
class JobController {
    private final JobStore jobs;
    private final ObjectMapper json;

    JobController(JobStore jobs, ObjectMapper json) {
        this.jobs = jobs;
        this.json = json;
    }

    @GetMapping("/health")
    ResponseEntity<Map<String, String>> health() {
        try {
            jobs.ping();
            return ResponseEntity.ok(Map.of("status", "UP", "database", "PostgreSQL"));
        } catch (DataAccessException unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("status", "DOWN"));
        }
    }

    @PostMapping(value = "/jobs", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SubmissionView> submit(HttpServletRequest request,
                                          @RequestHeader(value = "Idempotency-Key", required = false) String key)
            throws IOException {
        if (key == null) {
            key = UUID.randomUUID().toString();
        }
        if (!key.matches("[A-Za-z0-9._:-]{1,120}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid idempotency key.");
        }
        byte[] body = request.getInputStream().readNBytes(BuildInput.MAX_REQUEST_BYTES + 1);
        if (body.length > BuildInput.MAX_REQUEST_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        }
        BuildInput input;
        try {
            input = json.readValue(body, BuildInput.class);
        } catch (JsonProcessingException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid analysis input.");
        }
        if (input == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Analysis input is required.");
        }
        try {
            var submission = jobs.submit(key, json.writeValueAsString(input));
            URI location = URI.create("/api/jobs/" + submission.id());
            return ResponseEntity.accepted().location(location)
                    .body(new SubmissionView(submission.id(), submission.created(), location.toString()));
        } catch (JobStore.SubmissionConflict conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This key already belongs to another submission.");
        }
    }

    @GetMapping("/jobs/{id}")
    JobView status(@PathVariable UUID id) throws JsonProcessingException {
        var job = jobs.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        JsonNode result = job.result() == null ? null : json.readTree(job.result());
        return new JobView(job.id(), job.state(), job.attempts(), result, job.lastError(), job.createdAt(), job.updatedAt());
    }

    record SubmissionView(UUID id, boolean created, String statusUrl) { }

    record JobView(UUID id, String state, int attempts, JsonNode result, String lastError,
                   OffsetDateTime createdAt, OffsetDateTime updatedAt) { }
}
