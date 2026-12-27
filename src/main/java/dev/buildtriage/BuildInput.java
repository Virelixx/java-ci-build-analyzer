package dev.buildtriage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public record BuildInput(String log, List<TestReport> reports, boolean useAi, String model) {
    public static final int MAX_REQUEST_BYTES = 4 * 1024 * 1024;
    private static final int MAX_LOG_CHARS = 512_000;
    private static final int MAX_REPORT_CHARS = 768_000;
    private static final int MAX_REPORTS = 100;
    public static final String DEFAULT_MODEL = "qwen2.5-coder:1.5b";

    public BuildInput {
        log = log == null ? "" : log;
        reports = reports == null ? List.of() : List.copyOf(reports);
        model = model == null || model.isBlank() ? DEFAULT_MODEL : model;
        if (log.length() > MAX_LOG_CHARS || reports.size() > MAX_REPORTS) {
            throw new IllegalArgumentException("Input exceeds the log or test report limit.");
        }
        if (reports.stream().mapToLong(report -> report.xml().length()).sum() > MAX_REPORT_CHARS) {
            throw new IllegalArgumentException("Combined test report text exceeds " + MAX_REPORT_CHARS + " characters.");
        }
        if (!model.matches("[A-Za-z0-9._:/-]{1,120}")) {
            throw new IllegalArgumentException("Use an Ollama model name such as " + DEFAULT_MODEL + ".");
        }
        if (log.isBlank() && reports.isEmpty()) {
            throw new IllegalArgumentException("Supply a Maven log, JUnit XML reports, or both.");
        }
    }

    public record TestReport(String name, String xml) {
        public TestReport {
            if (name == null || name.isBlank() || name.length() > 250 || xml == null) {
                throw new IllegalArgumentException("Each test report needs a file name and XML.");
            }
        }
    }

    public static BuildInput fromFiles(Path logFile, Path reportPath, boolean useAi, String model)
            throws IOException {
        String logText = logFile == null ? "" : readLog(logFile);
        List<TestReport> reports = new ArrayList<>();
        if (reportPath != null) {
            if (Files.isDirectory(reportPath)) {
                try (var files = Files.list(reportPath)) {
                    List<Path> paths = files.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".xml"))
                            .sorted().limit(MAX_REPORTS + 1L).toList();
                    if (paths.size() > MAX_REPORTS) {
                        throw new IllegalArgumentException("Select at most " + MAX_REPORTS + " XML reports.");
                    }
                    for (Path path : paths) {
                        reports.add(readReport(path));
                    }
                }
            } else {
                reports.add(readReport(reportPath));
            }
        }
        return new BuildInput(logText, reports, useAi, model);
    }

    private static String readLog(Path path) throws IOException {
        if (Files.size(path) > MAX_LOG_CHARS) {
            throw new IllegalArgumentException("Maven log exceeds " + MAX_LOG_CHARS
                    + " bytes. Pass an excerpt or the JUnit reports.");
        }
        String content = Files.readString(path, StandardCharsets.UTF_8);
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }

    private static TestReport readReport(Path path) throws IOException {
        if (Files.size(path) > MAX_REPORT_CHARS) {
            throw new IllegalArgumentException("JUnit report is too large: " + path.getFileName());
        }
        return new TestReport(path.getFileName().toString(), Files.readString(path, StandardCharsets.UTF_8));
    }
}
