# Java CI Build Analyzer

When a Maven build fails, the analyzer finds useful lines in the log and failed tests in the JUnit reports. Java rules produce the first diagnosis. Ollama can add a suggested cause and must cite an evidence ID from the report. You can run it as a CLI or submit analyses to a Spring Boot service backed by PostgreSQL.

## Start on Windows

1. Extract the full ZIP. Open the extracted **Java-CI-Build-Analyzer** folder.
2. Double-click **START-WINDOWS.cmd** and leave the window open. The first run checks for Java and Maven, sets up Ollama, and downloads the local **Qwen2.5-Coder 1.5B** model. The model download is about 1 GB, in addition to the runtime downloads.
3. Read the report that opens in Notepad. The first example is a failed test. It expected an order total of 500 and received 450.

The package targets Windows x64. Setup stores portable Java and Maven under the project’s `.runtime` directory when needed. Ollama is installed as a normal Windows program and stores its model files in its usual local location. Inference sends the selected evidence to Ollama on your computer. The bundled model needs no API key. The first setup needs an internet connection. Allow the official Ollama installer to finish if Windows opens it. If AI setup is interrupted, rerun the launcher. **RUN-RULES-ONLY.cmd** also opens the same report using Java rules.

| File | What it opens |
|---|---|
| `START-WINDOWS.cmd` | Setup and sample analysis with local AI |
| `RUN-RULES-ONLY.cmd` | Sample analysis with Java rules |
| `START-ADVANCED.cmd` | Local Spring Boot API and PostgreSQL worker queue |
| `DEMO-QUEUE.cmd` | A queue run and its saved JSON result |
| `REBUILD.cmd` | Tests and rebuilds your runnable JAR from source |

PowerShell runs with a process-level execution policy for each launcher. Setup reuses a JDK of version 21 or later if it finds one. Generated reports and runtime files live in `results/` and `.runtime/`.

## Intermediate level

Maven writes a text log, and Maven Surefire writes JUnit test reports. The analyzer reads both. It recognizes compiler, dependency, test, and runner failures. Evidence is labeled `E1`, `E2`, and so on. Log evidence includes the original line number. AI evidence validation checks that every cited ID exists. A person still checks whether those lines support the model’s hypothesis.

After the launcher has run once, open PowerShell in the extracted folder. If your existing Java installation is on PATH, use `java`. The example below also locates the launcher’s portable JDK when present.

```powershell
$java = if (Test-Path .runtime/tools/jdk/bin/java.exe) {
    (Resolve-Path .runtime/tools/jdk/bin/java.exe).Path
} elseif ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
    Join-Path $env:JAVA_HOME 'bin/java.exe'
} else { 'java' }

& $java -jar bin/build-analyzer.jar analyze --log examples/cases/test-failure/maven.log --reports examples/cases/test-failure/reports --ai
& $java -jar bin/build-analyzer.jar benchmark --cases examples/cases --ai --out results/benchmark.md
```

The benchmark reports category accuracy, how often AI returned usable references, and p95 analysis time. When AI abstains or is unavailable, the effective result comes from the Java rules. The included cases are practice fixtures. For a résumé result, collect fresh Maven failures, label them before running the comparison, and review whether the cited lines support each suggested cause.

**Try a fresh failure.** Run the commands below from this folder. The `sample-failure` profile deliberately supplies the wrong input to a test. Its nonzero Maven status is expected. Run Maven without the profile for the passing version.

```powershell
if (Test-Path .runtime/tools/jdk/bin/javac.exe) {
    $env:JAVA_HOME = (Resolve-Path .runtime/tools/jdk).Path
}
$mvn = if (Test-Path .runtime/tools/apache-maven-3.9.11/bin/mvn.cmd) {
    (Resolve-Path .runtime/tools/apache-maven-3.9.11/bin/mvn.cmd).Path
} else { 'mvn' }

& $mvn -f demo/pom.xml -Psample-failure -B '-Dstyle.color=never' test |
    Out-File -FilePath results/maven-demo.log -Encoding utf8
& $java -jar bin/build-analyzer.jar analyze --log results/maven-demo.log --reports demo/target/surefire-reports --ai --out results/fresh-demo.md
```

If Maven needs a JDK in your PowerShell session, point `JAVA_HOME` to the installed Java directory or to `.runtime/tools/jdk`. `REBUILD.cmd` sets this for its own session.

## Advanced level

Double-click **START-ADVANCED.cmd**. Leave the server window open and open **DEMO-QUEUE.cmd** in a second window. The demo submits the same input twice, checks that the server returns the same job ID, and opens the completed result.

- `GET http://127.0.0.1:8091/api/health` checks the server and database.
- `POST /api/jobs` accepts `log`, `reports` containing filenames and XML, `useAi`, and an optional `model`. A repeated `Idempotency-Key` gives back the original job when the payload matches. Reusing the key for different input returns HTTP 409.
- `GET /api/jobs/{id}` reports the job state, number of attempts, and final result.

Two workers start by default. PostgreSQL claims jobs with `FOR UPDATE SKIP LOCKED`. Each claim has a lease and a unique token. If a worker crashes, an expired claim can be picked up again. The old worker’s token can no longer publish a result. Temporary AI outages are retried with increasing delays, then the remaining rules result is saved. Jobs and supplied evidence stay in the local PostgreSQL data directory between server runs. Shut down with **Ctrl+C**.

The Windows launcher starts PostgreSQL automatically using its bundled components. An external PostgreSQL instance can be selected with `TRIAGE_DB_URL`, `TRIAGE_DB_USER`, and `TRIAGE_DB_PASSWORD`. The API is configured for local use on loopback. Linux x64 with glibc can run the same JAR with a local JDK, and can use Ollama on loopback or an external PostgreSQL instance.

Compare repeat tests with the same commit and runner. Put each run’s XML files and a matching `revision.txt` value in its own subdirectory. The sample below shows how a pass in one run and a failure in another can flag an intermittent test.

```powershell
& $java -jar bin/build-analyzer.jar compare-tests --runs examples/repeat-tests
```

## Read and change the code

| Start with | What you’ll learn |
|---|---|
| `examples/cases/test-failure/` | What a Maven log and a JUnit report contain |
| `src/main/java/dev/buildtriage/RuleAnalyzer.java` | How Java identifies failures and numbers evidence |
| `src/main/java/dev/buildtriage/OllamaClient.java` | How a local model receives evidence and returns structured JSON |
| `src/main/java/dev/buildtriage/Benchmark.java` | How to compare rules and AI on the same labeled cases |
| `src/main/java/dev/buildtriage/server/JobStore.java` | How PostgreSQL queues, deduplicates, and claims a job |
| `.github/workflows/ci.yml` | How GitHub Actions builds the tool and publishes an example summary |

First exercise. Add a new labeled case under `examples/cases/` and run the benchmark. Find a case where AI changes the category. Open its log and decide whether the AI helped, then explain your decision using the evidence.

Open this folder in your editor and use `REBUILD.cmd` after changing code. Keep `.runtime/`, `results/`, and the generated JAR out of Git. The included GitHub Actions workflow builds from source and runs a rules-only demo. For another Maven repository, capture the build output with `tee maven.log` and `set -o pipefail` on a Linux runner. Run analysis in a following `if: failure()` step and append its Markdown to `$GITHUB_STEP_SUMMARY`. The original Maven step keeps its failure status.

## Third-party documentation

- [Eclipse Temurin JDK downloads](https://adoptium.net/installation/)
- [Ollama for Windows](https://ollama.com/download/windows)
- [Ollama structured output](https://docs.ollama.com/capabilities/structured-outputs)
- [Qwen2.5-Coder model sizes](https://ollama.com/library/qwen2.5-coder)
- [Zonky Embedded PostgreSQL](https://github.com/zonkyio/embedded-postgres)
