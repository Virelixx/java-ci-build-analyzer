package dev.buildtriage;

import java.net.URI;
import java.time.Duration;

import static dev.buildtriage.Analysis.AiDiagnosis;
import static dev.buildtriage.Analysis.AiStatus;

public final class BuildAnalyzer {
    private final RuleAnalyzer rules = new RuleAnalyzer();
    private final OllamaClient ollama;

    public BuildAnalyzer() {
        this(OllamaClient.DEFAULT_URL, Duration.ofSeconds(120));
    }

    public BuildAnalyzer(URI ollamaUrl, Duration timeout) {
        this.ollama = new OllamaClient(ollamaUrl, timeout);
    }

    public Analysis analyze(BuildInput input) {
        RuleAnalyzer.Result result = rules.analyze(input);
        var diagnosis = result.diagnosis();
        AiDiagnosis ai;
        if (!input.useAi()) {
            ai = AiDiagnosis.status(AiStatus.DISABLED, "Rules-only analysis.");
        } else if (diagnosis.evidence().isEmpty()) {
            ai = AiDiagnosis.status(AiStatus.SKIPPED, "There is no failure evidence to send to Ollama.");
        } else {
            ai = ollama.diagnose(input.model(), diagnosis);
        }
        return new Analysis(diagnosis, ai, result.notes());
    }
}
