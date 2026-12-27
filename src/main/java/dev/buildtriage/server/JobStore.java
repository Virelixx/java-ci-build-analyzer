package dev.buildtriage.server;

import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
class JobStore {
    static final int MAX_ATTEMPTS = 3;
    private final JdbcTemplate sql;

    JobStore(JdbcTemplate sql) {
        this.sql = sql;
    }

    @PostConstruct
    void createSchema() {
        new ResourceDatabasePopulator(new ClassPathResource("jobs.sql")).execute(sql.getDataSource());
    }

    record Submission(UUID id, boolean created) { }
    record Claim(UUID id, UUID leaseToken, String input, int attempts) { }
    record Job(UUID id, String state, int attempts, String result, String lastError,
               OffsetDateTime createdAt, OffsetDateTime updatedAt) { }

    Submission submit(String key, String payload) {
        UUID id = UUID.randomUUID();
        int inserted = sql.update("""
                INSERT INTO analysis_jobs (id, submission_key, input_json)
                VALUES (?, ?, ?) ON CONFLICT (submission_key) DO NOTHING
                """, id, key, payload);
        if (inserted == 1) {
            return new Submission(id, true);
        }
        return sql.queryForObject("""
                SELECT id, input_json FROM analysis_jobs WHERE submission_key = ?
                """, (row, rowNumber) -> {
                    if (!row.getString("input_json").equals(payload)) {
                        throw new SubmissionConflict();
                    }
                    return new Submission(row.getObject("id", UUID.class), false);
                }, key);
    }

    Optional<Claim> claim(int leaseSeconds) {
        sql.update("""
                UPDATE analysis_jobs
                SET state = 'FAILED', lease_token = NULL, lease_until = NULL, updated_at = now(),
                    last_error = 'Worker lease expired after the final attempt.'
                WHERE state = 'RUNNING' AND lease_until <= now() AND attempts >= ?
                """, MAX_ATTEMPTS);
        UUID token = UUID.randomUUID();
        return sql.query("""
                WITH next_job AS (
                    SELECT id FROM analysis_jobs
                    WHERE attempts < ? AND (
                        (state = 'QUEUED' AND available_at <= now()) OR
                        (state = 'RUNNING' AND lease_until <= now())
                    )
                    ORDER BY created_at, id
                    LIMIT 1
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE analysis_jobs AS job
                SET state = 'RUNNING', attempts = job.attempts + 1, lease_token = ?,
                    lease_until = now() + (? * interval '1 second'), updated_at = now()
                FROM next_job
                WHERE job.id = next_job.id
                RETURNING job.id, job.input_json, job.attempts
                """, (row, rowNumber) -> new Claim(row.getObject("id", UUID.class), token,
                row.getString("input_json"), row.getInt("attempts")), MAX_ATTEMPTS, token, leaseSeconds)
                .stream().findFirst();
    }

    boolean complete(Claim claim, String result) {
        return sql.update("""
                UPDATE analysis_jobs
                SET state = 'DONE', result_json = ?, last_error = NULL,
                    lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE id = ? AND lease_token = ? AND state = 'RUNNING' AND lease_until > now()
                """, result, claim.id(), claim.leaseToken()) == 1;
    }

    void retry(Claim claim, String reason) {
        sql.update("""
                UPDATE analysis_jobs
                SET state = 'QUEUED', available_at = now() + (? * interval '1 second'),
                    last_error = ?, lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE id = ? AND lease_token = ? AND state = 'RUNNING' AND lease_until > now()
                """, 1 << claim.attempts(), reason, claim.id(), claim.leaseToken());
    }

    void fail(Claim claim, String reason) {
        sql.update("""
                UPDATE analysis_jobs
                SET state = 'FAILED', last_error = ?, lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE id = ? AND lease_token = ? AND state = 'RUNNING' AND lease_until > now()
                """, reason, claim.id(), claim.leaseToken());
    }

    Optional<Job> find(UUID id) {
        return sql.query("SELECT * FROM analysis_jobs WHERE id = ?",
                (row, rowNumber) -> new Job(row.getObject("id", UUID.class), row.getString("state"),
                        row.getInt("attempts"), row.getString("result_json"), row.getString("last_error"),
                        row.getObject("created_at", OffsetDateTime.class),
                        row.getObject("updated_at", OffsetDateTime.class)), id).stream().findFirst();
    }

    void ping() {
        sql.queryForObject("SELECT 1", Integer.class);
    }

    static final class SubmissionConflict extends RuntimeException { }
}
