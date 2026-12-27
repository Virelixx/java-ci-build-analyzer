package dev.buildtriage;

import org.xml.sax.SAXException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;


import static dev.buildtriage.Analysis.Category;
import static dev.buildtriage.Analysis.Evidence;
import static dev.buildtriage.Analysis.RuleDiagnosis;

final class RuleAnalyzer {
    private static final int MAX_EVIDENCE = 8;
    private static final Pattern ANSI = Pattern.compile("\\x1b\\[[0-?]*[ -/]*[@-~]");
    private static final Pattern FAILURE_COUNTS = Pattern.compile(
            "Failures:\\s*[1-9]\\d*|Errors:\\s*[1-9]\\d*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIAGNOSTIC = Pattern.compile(
            "^\\s*\\[ERROR\\]|\\b(?:Error|Exception):", Pattern.CASE_INSENSITIVE);

    record Result(RuleDiagnosis diagnosis, List<String> notes) { }
    private record Finding(Category category, String source, Integer line, String text) { }

    Result analyze(BuildInput input) {
        List<String> notes = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        for (BuildInput.TestReport report : input.reports()) {
            readReport(report, findings, notes);
        }

        String terminalStatus = "";
        String[] lines = input.log().split("\\R");
        for (int index = 0; index < lines.length; index++) {
            String line = ANSI.matcher(lines[index]).replaceAll("").strip();
            if (line.equals("[INFO] BUILD SUCCESS") || line.equals("BUILD SUCCESS")) {
                terminalStatus = "SUCCESS";
            } else if (line.equals("[INFO] BUILD FAILURE") || line.equals("BUILD FAILURE")) {
                terminalStatus = "FAILURE";
            }
            Category category = categorize(line);
            if (category != null) {
                findings.add(new Finding(category, "Maven log", index + 1, preview(line)));
            }
        }

        if (terminalStatus.equals("SUCCESS")) {
            if (findings.stream().anyMatch(finding -> finding.category() == Category.TEST_FAILURE)) {
                notes.add("The build reports success. Check whether supplied test reports are from the same run.");
            }
            return new Result(new RuleDiagnosis(Category.SUCCESS, "Maven reports BUILD SUCCESS.", List.of()), notes);
        }

        Category category = List.of(Category.COMPILE_ERROR, Category.DEPENDENCY_ERROR, Category.TEST_FAILURE,
                        Category.RUNNER_ERROR).stream()
                .filter(candidate -> findings.stream().anyMatch(finding -> finding.category() == candidate))
                .findFirst().orElse(Category.UNKNOWN);
        List<Finding> ordered = new ArrayList<>();
        findings.stream().filter(finding -> finding.category() == category).forEach(ordered::add);
        findings.stream().filter(finding -> finding.category() != category).forEach(ordered::add);

        List<Evidence> evidence = new ArrayList<>();
        for (Finding finding : ordered.stream().distinct().limit(MAX_EVIDENCE).toList()) {
            evidence.add(new Evidence("E" + (evidence.size() + 1), finding.source(), finding.line(), finding.text()));
        }
        return new Result(new RuleDiagnosis(category, message(category), List.copyOf(evidence)), List.copyOf(notes));
    }

    private static Category categorize(String line) {
        String lowercase = line.toLowerCase(java.util.Locale.ROOT);
        if (lowercase.contains("compilation error") || lowercase.contains("compilation failure")
                || (lowercase.startsWith("[error]") && (lowercase.contains("cannot find symbol")
                || lowercase.contains("incompatible types") || lowercase.contains("invalid target release")
                || lowercase.contains("release version") && lowercase.contains("not supported")))) {
            return Category.COMPILE_ERROR;
        }
        if (lowercase.contains("could not resolve dependencies") || lowercase.contains("failed to collect dependencies")
                || lowercase.contains("non-resolvable parent pom")
                || lowercase.contains("could not resolve artifact")) {
            return Category.DEPENDENCY_ERROR;
        }
        if (FAILURE_COUNTS.matcher(line).find()) {
            return Category.TEST_FAILURE;
        }
        if (lowercase.contains("java.lang.outofmemoryerror") || lowercase.contains("no space left on device")
                || lowercase.contains("unable to create native thread") || lowercase.contains("exit code 137")
                || lowercase.contains("exit status 137")) {
            return Category.RUNNER_ERROR;
        }
        if (DIAGNOSTIC.matcher(line).find()) {
            return Category.UNKNOWN;
        }
        return null;
    }

    private static void readReport(BuildInput.TestReport report, List<Finding> findings, List<String> notes) {
        try {
            JUnitXml.parse(report.xml()).stream().filter(test -> test.outcome() == JUnitXml.Outcome.FAILED)
                    .limit(Math.max(0, MAX_EVIDENCE - findings.size()))
                    .map(test -> new Finding(Category.TEST_FAILURE, preview(report.name()), null,
                            preview(test.id() + " - " + test.detail())))
                    .forEach(findings::add);
        } catch (SAXException | IOException | javax.xml.parsers.ParserConfigurationException exception) {
            notes.add("Could not parse JUnit XML report " + preview(report.name()) + ".");
        }
    }

    private static String preview(String text) {
        String clean = text.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        return clean.length() <= 320 ? clean : clean.substring(0, 317) + "...";
    }

    private static String message(Category category) {
        return switch (category) {
            case TEST_FAILURE -> "A test failed. Compare the expected and actual values in the report.";
            case COMPILE_ERROR -> "Java compilation failed. Start at the first compiler diagnostic.";
            case DEPENDENCY_ERROR -> "Maven could not resolve a dependency. Inspect the coordinate and repository in the log.";
            case RUNNER_ERROR -> "The runner reported a resource or process problem.";
            case UNKNOWN -> "The supplied output does not identify a clear failure category.";
            case SUCCESS -> "Maven reports BUILD SUCCESS.";
        };
    }
}
