package dev.buildtriage;

import java.util.List;

public record Analysis(RuleDiagnosis rules, AiDiagnosis ai, List<String> notes) {
    public enum Category {
        TEST_FAILURE, COMPILE_ERROR, DEPENDENCY_ERROR, RUNNER_ERROR, SUCCESS, UNKNOWN
    }

    public enum AiStatus {
        DISABLED, SKIPPED, ACCEPTED, ABSTAINED, UNAVAILABLE, INVALID
    }

    public record Evidence(String id, String source, Integer line, String text) { }

    public record RuleDiagnosis(Category category, String message, List<Evidence> evidence) { }

    public record AiDiagnosis(AiStatus status, Category category, String hypothesis, List<String> evidenceIds) {
        static AiDiagnosis status(AiStatus status, String message) {
            return new AiDiagnosis(status, Category.UNKNOWN, message, List.of());
        }
    }

    public Category effectiveCategory() {
        return ai.status() == AiStatus.ACCEPTED ? ai.category() : rules.category();
    }
}
