package dev.buildtriage.server;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class JobStoreTest {
    @Test
    void deduplicatesSubmissionsAndRejectsCompletionWithAnExpiredLease() throws Exception {
        try (var postgres = EmbeddedPostgres.builder().setLocaleConfig("locale", "C")
                .setServerConfig("listen_addresses", "127.0.0.1").setServerConfig("unix_socket_directories", "").start()) {
            var jdbc = new JdbcTemplate(postgres.getPostgresDatabase());
            var jobs = new JobStore(jdbc);
            jobs.createSchema();

            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> jobs.submit("demo", "{}"));
                var second = pool.submit(() -> jobs.submit("demo", "{}"));
                assertEquals(first.get().id(), second.get().id());
                assertNotEquals(first.get().created(), second.get().created());
            }
            assertThrows(JobStore.SubmissionConflict.class, () -> jobs.submit("demo", "{\"changed\":true}"));

            var original = jobs.claim(120).orElseThrow();
            assertTrue(jobs.claim(120).isEmpty());

            jdbc.update("UPDATE analysis_jobs SET lease_until = now() - interval '1 second' WHERE id = ?",
                    original.id());
            assertFalse(jobs.complete(original, "{}"));
            var replacement = jobs.claim(120).orElseThrow();
            assertEquals(original.id(), replacement.id());
            assertNotEquals(original.leaseToken(), replacement.leaseToken());
            assertEquals(2, replacement.attempts());
            assertFalse(jobs.complete(original, "{}"));
            assertTrue(jobs.complete(replacement, "{\"status\":\"completed\"}"));
            assertEquals("DONE", jobs.find(original.id()).orElseThrow().state());
        }
    }
}
