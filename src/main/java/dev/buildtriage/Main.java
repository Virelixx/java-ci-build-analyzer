package dev.buildtriage;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.buildtriage.server.ServerApplication;
import org.springframework.boot.SpringApplication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public final class Main {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("server")) {
            SpringApplication.run(ServerApplication.class, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        int code = execute(args);
        if (code != 0) {
            System.exit(code);
        }
    }

    private static int execute(String[] args) {
        if (args.length == 0 || args[0].equals("help") || args[0].equals("--help")) {
            System.out.println("""
                    java -jar build-analyzer.jar analyze --log <maven.log> [--reports <folder-or-xml>]
                        [--ai] [--model <ollama-model>] [--out <file>] [--json]
                    java -jar build-analyzer.jar benchmark --cases <folder>
                        [--ai] [--model <ollama-model>] [--out <file>]
                    java -jar build-analyzer.jar compare-tests --runs <folder> [--out <file>]
                    java -jar build-analyzer.jar server [--server.port=8091]
                    """);
            return 0;
        }
        try {
            Map<String, String> options = options(args);
            var analyzer = new BuildAnalyzer(LocalSettings.ollamaUrl(), LocalSettings.ollamaTimeout());
            boolean ai = options.containsKey("--ai");
            String model = options.get("--model");
            String output = switch (args[0]) {
                case "analyze" -> {
                    var input = BuildInput.fromFiles(path(options, "--log"), path(options, "--reports"), ai, model);
                    var result = analyzer.analyze(input);
                    yield options.containsKey("--json")
                            ? new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(result)
                            : MarkdownReport.render(result);
                }
                case "benchmark" -> {
                    Path cases = path(options, "--cases");
                    if (cases == null) {
                        throw new IllegalArgumentException("Benchmark requires --cases <folder>.");
                    }
                    yield Benchmark.evaluate(analyzer, cases, ai, model);
                }
                case "compare-tests" -> {
                    Path runs = path(options, "--runs");
                    if (runs == null) {
                        throw new IllegalArgumentException("Use --runs <folder> to compare repeat test runs.");
                    }
                    yield RepeatTests.compare(runs);
                }
                default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
            };
            Path outputFile = path(options, "--out");
            if (outputFile != null) {
                Files.createDirectories(outputFile.toAbsolutePath().getParent());
                Files.writeString(outputFile, output + (output.endsWith("\n") ? "" : "\n"));
                System.out.println("Saved " + outputFile.toAbsolutePath());
            } else {
                System.out.println(output);
            }
            return 0;
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("Build analyzer: " + exception.getMessage());
            return 2;
        }
    }

    private static Map<String, String> options(String[] args) {
        Set<String> flags = Set.of("--ai", "--json");
        Set<String> values = Set.of("--log", "--reports", "--model", "--out", "--cases", "--runs");
        var options = new HashMap<String, String>();
        for (int index = 1; index < args.length; index++) {
            String key = args[index];
            if (flags.contains(key)) {
                options.put(key, "true");
            } else if (values.contains(key) && index + 1 < args.length && !args[index + 1].startsWith("--")) {
                options.put(key, args[++index]);
            } else {
                throw new IllegalArgumentException("Unsupported or incomplete option: " + key);
            }
        }
        return options;
    }

    private static Path path(Map<String, String> options, String key) {
        String value = options.get(key);
        return value == null ? null : Path.of(value);
    }
}
