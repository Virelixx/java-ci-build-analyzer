package dev.buildtriage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class Benchmark {
    static String evaluate(BuildAnalyzer analyzer, Path directory, boolean useAi, String model) throws IOException {
        var report = new StringBuilder("""
                # Failure classification benchmark

                | Case | Expected | Rules | Effective result | AI status | Time (ms) |
                |---|---|---|---|---|---|
                """);
        List<Long> times = new ArrayList<>();
        int baselineCorrect = 0;
        int effectiveCorrect = 0;
        int accepted = 0;
        for (String entry : Files.readAllLines(directory.resolve("labels.csv"))) {
            if (entry.isBlank() || entry.startsWith("#")) {
                continue;
            }
            String[] fields = entry.split(",", -1);
            if (fields.length != 2 || !fields[0].matches("[A-Za-z0-9_-]+")) {
                throw new IllegalArgumentException("Invalid benchmark label: " + entry);
            }
            var expected = Analysis.Category.valueOf(fields[1].strip().toUpperCase(Locale.ROOT));
            Path sample = directory.resolve(fields[0]);
            Path reports = Files.isDirectory(sample.resolve("reports")) ? sample.resolve("reports") : null;
            BuildInput input = BuildInput.fromFiles(sample.resolve("maven.log"), reports, useAi, model);
            long started = System.nanoTime();
            Analysis result = analyzer.analyze(input);
            long milliseconds = (System.nanoTime() - started) / 1_000_000;
            times.add(milliseconds);
            if (result.rules().category() == expected) {
                baselineCorrect++;
            }
            if (result.effectiveCategory() == expected) {
                effectiveCorrect++;
            }
            if (result.ai().status() == Analysis.AiStatus.ACCEPTED) {
                accepted++;
            }
            report.append("| %s | %s | %s | %s | %s | %d |%n".formatted(fields[0], expected,
                    result.rules().category(), result.effectiveCategory(), result.ai().status(), milliseconds));
        }
        if (times.isEmpty()) {
            throw new IllegalArgumentException("No benchmark cases were found.");
        }
        times.sort(Long::compareTo);
        long p95 = times.get((int) Math.ceil(times.size() * 0.95) - 1);
        report.append("\n**Rules correct** %d/%d\n\n**Effective result correct** %d/%d\n\n"
                .formatted(baselineCorrect, times.size(), effectiveCorrect, times.size()));
        report.append("**AI suggestions passing reference checks** %d/%d\n\n**p95 analysis time** %d ms\n\n"
                .formatted(accepted, times.size(), p95));
        report.append("Effective results use the rules result when AI is unavailable, skipped, or abstains. "
                + "This measures category accuracy. Review diagnosis text and evidence support separately.\n");
        return report.toString();
    }
}
