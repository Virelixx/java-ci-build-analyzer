package dev.buildtriage;

import org.xml.sax.SAXException;

import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class RepeatTests {
    static String compare(Path folder) throws IOException {
        List<Path> runs;
        try (var directories = Files.list(folder)) {
            runs = directories.filter(Files::isDirectory).sorted().toList();
        }
        if (runs.size() < 2) {
            throw new IllegalArgumentException("Supply at least two run folders.");
        }

        Map<String, Counts> counts = new TreeMap<>();
        String revision = null;
        for (Path run : runs) {
            String runRevision = Files.readString(run.resolve("revision.txt")).strip();
            if (runRevision.isBlank() || (revision != null && !revision.equals(runRevision))) {
                throw new IllegalArgumentException("All run folders must record the same commit and runner in revision.txt.");
            }
            revision = runRevision;
            BuildInput input = BuildInput.fromFiles(null, run, false, null);
            Map<String, EnumSet<JUnitXml.Outcome>> outcomes = new HashMap<>();
            for (BuildInput.TestReport report : input.reports()) {
                try {
                    for (var test : JUnitXml.parse(report.xml())) {
                        outcomes.computeIfAbsent(test.id(), ignored -> EnumSet.noneOf(JUnitXml.Outcome.class))
                                .add(test.outcome());
                    }
                } catch (SAXException | ParserConfigurationException exception) {
                    throw new IOException("Could not read " + run.getFileName() + "/" + report.name(), exception);
                }
            }
            outcomes.forEach((id, seen) -> {
                if (seen.size() == 1 && !seen.contains(JUnitXml.Outcome.SKIPPED)) {
                    counts.computeIfAbsent(id, ignored -> new Counts()).record(seen.iterator().next());
                }
            });
        }

        var result = new StringBuilder("# Intermittent test results\n\n");
        result.append("Compared ").append(runs.size()).append(" runs with the same recorded commit and runner.\n\n")
                .append("A test is listed when it passed in one run and failed in another. ")
                .append("Missing, skipped, and contradictory outcomes within a run add no evidence.\n\n");
        var intermittent = counts.entrySet().stream()
                .filter(entry -> entry.getValue().passed > 0 && entry.getValue().failed > 0).toList();
        if (intermittent.isEmpty()) {
            result.append("No test had both a pass and a failure.\n");
        }
        for (var entry : intermittent) {
            String name = entry.getKey().replace("\n", " ").replace("\r", " ").replace("`", "&#96;");
            result.append("- `").append(name).append("` passed in ").append(entry.getValue().passed)
                    .append(" run(s), failed in ").append(entry.getValue().failed).append(" run(s).\n");
        }
        return result.toString();
    }

    private static final class Counts {
        int passed;
        int failed;

        void record(JUnitXml.Outcome outcome) {
            if (outcome == JUnitXml.Outcome.PASSED) {
                passed++;
            } else if (outcome == JUnitXml.Outcome.FAILED) {
                failed++;
            }
        }
    }
}
