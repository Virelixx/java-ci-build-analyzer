package dev.buildtriage;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static dev.buildtriage.Analysis.AiStatus;
import static dev.buildtriage.Analysis.Category;
import static org.junit.jupiter.api.Assertions.*;

class BuildAnalyzerTest {
    @Test
    void findsJUnitReportAndMavenLineNumbers() throws Exception {
        Path folder = Path.of("examples", "cases", "test-failure");
        BuildInput input = BuildInput.fromFiles(folder.resolve("maven.log"), folder.resolve("reports"),
                false, null);
        Analysis result = new BuildAnalyzer().analyze(input);
        assertEquals(Category.TEST_FAILURE, result.rules().category());
        assertEquals("TEST-OrderServiceTest.xml", result.rules().evidence().getFirst().source());
        assertTrue(result.rules().evidence().getFirst().text().contains("expected: <500> but was: <450>"));
        assertEquals(2, result.rules().evidence().get(1).line());
        assertTrue(MarkdownReport.render(result).contains("Maven log, line 2"));
    }

    @Test
    void treatsCleanBuildAsSuccessfulWithUnusedOldReports() {
        String stale = """
                <testsuite><testcase name="old" classname="Example"><failure message="old error"/></testcase></testsuite>
                """;
        Analysis result = new BuildAnalyzer().analyze(new BuildInput("[INFO] BUILD SUCCESS",
                List.of(new BuildInput.TestReport("test.xml", stale)), true, null));
        assertEquals(Category.SUCCESS, result.rules().category());
        assertEquals(AiStatus.SKIPPED, result.ai().status());
        assertTrue(result.notes().getFirst().contains("same run"));
    }

    @Test
    void malformedReportLeavesLogAnalysisAvailable() {
        Analysis result = new BuildAnalyzer().analyze(new BuildInput(
                "[ERROR] Could not resolve dependencies\n[INFO] BUILD FAILURE",
                List.of(new BuildInput.TestReport("incomplete.xml", "<testsuite>")), false, null));
        assertEquals(Category.DEPENDENCY_ERROR, result.rules().category());
        assertEquals(1, result.notes().size());
    }

    @Test
    void validatesOllamaEvidenceReferencesAndKeepsRulesForBadOutput() throws Exception {
        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ObjectMapper json = new ObjectMapper();
        var sent = new AtomicReference<String>();
        var modelResponse = new AtomicReference<>("""
                {"category":"RUNNER_ERROR","hypothesis":"The runner killed the test process.","evidenceIds":["E1"]}
                """);
        mock.createContext("/api/chat", request -> {
            try (request) {
                sent.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] payload = json.writeValueAsBytes(Map.of("message", Map.of("content", modelResponse.get())));
                request.sendResponseHeaders(200, payload.length);
                request.getResponseBody().write(payload);
            }
        });
        mock.start();
        try {
            var analyzer = new BuildAnalyzer(URI.create("http://127.0.0.1:" + mock.getAddress().getPort()),
                    Duration.ofSeconds(5));
            var input = new BuildInput("[ERROR] The runner stopped the process before tests completed.",
                    List.of(), true, null);
            Analysis accepted = analyzer.analyze(input);
            assertEquals(AiStatus.ACCEPTED, accepted.ai().status());
            assertEquals(Category.UNKNOWN, accepted.rules().category());
            assertEquals(Category.RUNNER_ERROR, accepted.effectiveCategory());
            assertTrue(json.readTree(sent.get()).path("format").has("properties"));

            modelResponse.set("""
                    {"category":"RUNNER_ERROR","hypothesis":"This claim cites a missing line.","evidenceIds":["E8"]}
                    """);
            Analysis rejected = analyzer.analyze(input);
            assertEquals(AiStatus.INVALID, rejected.ai().status());
            assertEquals(Category.UNKNOWN, rejected.effectiveCategory());
        } finally {
            mock.stop(0);
        }
    }

    @Test
    void benchmarkUsesExpectedLabelsAndRulesFallback() throws Exception {
        String report = Benchmark.evaluate(new BuildAnalyzer(), Path.of("examples", "cases"), false, null);
        assertTrue(report.contains("**Rules correct** 6/8"));
        assertTrue(report.contains("**AI suggestions passing reference checks** 0/8"));
    }
}
