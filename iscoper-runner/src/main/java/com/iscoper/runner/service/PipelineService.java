package com.iscoper.runner.service;

import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
@Service
public class PipelineService {

    // BASE_DIR = parent of the JAR directory
    // Structure expected:
    //   <BASE_DIR>/iscoper-runner/iscoper-runner.jar   ← this JAR
    //   <BASE_DIR>/Handover_Anusha/...
    //   <BASE_DIR>/Iscoper_JavaTracingTool_SQL/...
    //   <BASE_DIR>/iscoper_e2e_tests/...
    private static final String BASE_DIR = resolveBaseDir();

    private static String resolveBaseDir() {
        // Allow override via system property: java -Discoper.base=/path/to/Research_Topic
        String override = System.getProperty("iscoper.base");
        if (override != null && !override.isBlank()) return override;

        try {
            // Start from current working directory — when running as
            // "java -jar iscoper-runner.jar" the CWD is the iscoper-runner folder
            java.io.File candidate = new java.io.File(
                System.getProperty("user.dir")).getAbsoluteFile();

            for (int i = 0; i < 6; i++) {
                if (candidate == null) break;
                boolean hasSql = new java.io.File(candidate,
                    "Iscoper_JavaTracingTool_SQL").exists();
                boolean hasE2e = new java.io.File(candidate,
                    "iscoper_e2e_tests").exists();
                if (hasSql && hasE2e) return candidate.getAbsolutePath();
                candidate = candidate.getParentFile();
            }
        } catch (Exception ignored) {}
        return System.getProperty("user.dir");
    }

    // Detect python3 full path at startup (Java subprocess doesn't inherit shell PATH)
    private static final String PYTHON3 = resolvePython3();

    private static String resolvePython3() {
        for (String candidate : new String[]{
                "/opt/homebrew/bin/python3",
                "/usr/local/bin/python3",
                "/usr/bin/python3"}) {
            if (new java.io.File(candidate).canExecute()) return candidate;
        }
        return "python3"; // fallback
    }

    private static final String OTEL_AGENT =
        BASE_DIR + "/Iscoper_JavaTracingTool_SQL/opentelemetry-javaagent.jar";

    private static final String CUSTOM_AGENT =
        BASE_DIR + "/Iscoper_JavaTracingTool_SQL/customOpenTelCode/target/method-tracer-plugin-1.0.jar";

    private static final String E2E_DIR =
        BASE_DIR + "/iscoper_e2e_tests";

    // Log resolved paths at startup for diagnostics
    static {
        System.out.println("[runner-init] BASE_DIR     = " + BASE_DIR);
        System.out.println("[runner-init] OTEL_AGENT   = " + OTEL_AGENT);
        System.out.println("[runner-init] CUSTOM_AGENT = " + CUSTOM_AGENT);
        System.out.println("[runner-init] E2E_DIR      = " + E2E_DIR);
        System.out.println("[runner-init] PYTHON3      = " + PYTHON3);
    }

    private static final String WORK_DIR =
        System.getProperty("user.home") + "/.iscoper-runner/workspace";

    // shared log queue — SSE endpoint drains this
    private final LinkedBlockingQueue<String> logQueue = new LinkedBlockingQueue<>(2000);
    // test event store — keyed by test name
    private final Map<String, Map<String, Object>> testEvents = new LinkedHashMap<>();

    private volatile Process backendProcess;
    private volatile boolean running = false;

    public LinkedBlockingQueue<String> getLogQueue() { return logQueue; }

    @jakarta.annotation.PostConstruct
    public void logPaths() {
        System.out.println("[runner] BASE_DIR    : " + BASE_DIR);
        System.out.println("[runner] OTEL_AGENT  : " + OTEL_AGENT);
        System.out.println("[runner] CUSTOM_AGENT: " + CUSTOM_AGENT);
        System.out.println("[runner] E2E_DIR     : " + E2E_DIR);
        System.out.println("[runner] PYTHON3     : " + PYTHON3);
    }
    public boolean isRunning() { return running; }

    public List<Map<String, Object>> getTestEvents() {
        synchronized (testEvents) {
            return new ArrayList<>(testEvents.values());
        }
    }

    public void recordTestEvent(Map<String, Object> event) {
        String name = (String) event.getOrDefault("name", "unknown");
        synchronized (testEvents) {
            testEvents.merge(name, event, (existing, update) -> {
                existing.putAll(update);
                return existing;
            });
        }
    }

    public void stopAll() {
        running = false;
        if (backendProcess != null && backendProcess.isAlive()) {
            backendProcess.destroyForcibly();
            log("[runner] Backend process stopped.");
        }
    }

    // ── Wait until port 8080 is accepting connections ────────────────────────
    private void waitForBackend(int maxSeconds) throws InterruptedException {
        log("[backend] Waiting for Spring Boot on port 8080...");
        for (int i = 0; i < maxSeconds; i++) {
            try {
                var conn = new java.net.URL("http://localhost:8080/api/v1/health-check")
                    .openConnection();
                conn.setConnectTimeout(1000);
                conn.setReadTimeout(1000);
                conn.connect();
                log("[backend] Spring Boot is ready.");
                return;
            } catch (Exception ignored) {}
            Thread.sleep(1000);
            if (i > 0 && i % 5 == 0) {
                log("[backend] Still waiting for port 8080... (" + i + "s)");
            }
        }
        log("[backend] Warning: port 8080 did not respond in "
            + maxSeconds + "s — adding 10s extra buffer.");
        Thread.sleep(10_000);
    }

    // ── Start Python trace server (live push receiver) ───────────────────────
    // REMOVED: Python trace_server.py conflicts with the Java OTel agent on
    // port 7070. The Java agent's own TraceWebServer serves /traces at 7070.
    // Test events are now pushed directly to the Spring Boot runner at 9090.

    public void runPipeline(String backendGitUrl, String uiUrl,
                             String seleniumTestsPath) {
        if (running) {
            log("[runner] Already running — stop the current run first.");
            return;
        }
        running = true;
        logQueue.clear();
        testEvents.clear();

        ExecutorService exec = Executors.newSingleThreadExecutor();
        exec.submit(() -> {
            try {
                String cloneDir = cloneRepo(backendGitUrl);
                if (cloneDir == null) { running = false; return; }

                patchLocalProperties(cloneDir);

                String packages = detectPackages(cloneDir);
                log("[runner] Auto-detected packages: " + packages);

                String jarPath = buildJar(cloneDir);
                if (jarPath == null) { running = false; return; }

                startBackend(jarPath, cloneDir, packages);
                waitForBackend(60);

                runSeleniumTests(uiUrl, seleniumTestsPath);
                triggerApis();

                log("[runner] Pipeline complete.");
                log("[runner] Backend still running on :8080 with traces at :7070");
                log("[runner] Click '↺ Replay APIs → Traces' anytime to regenerate traces.");
            } catch (Exception e) {
                log("[runner] ERROR: " + e.getMessage());
            } finally {
                running = false;
            }
        });
        exec.shutdown();
    }

    // ── Step 1: git clone ────────────────────────────────────────────────────
    private String cloneRepo(String gitUrl) throws IOException, InterruptedException {
        // safely extract repo name from URL
        String trimmed = gitUrl.trim().replaceAll("/$", "").replaceAll("\\.git$", "");
        String repoName = trimmed.substring(trimmed.lastIndexOf('/') + 1);
        if (repoName.isBlank()) repoName = "repo";
        String dest = WORK_DIR + "/" + repoName;
        Files.createDirectories(Paths.get(WORK_DIR));

        if (Files.exists(Paths.get(dest, "pom.xml"))) {
            log("[git] Repo already cloned — pulling latest...");
            run(List.of("git", "-C", dest, "pull"), dest, null);
        } else {
            log("[git] Cloning " + gitUrl + " ...");
            int rc = run(List.of("git", "clone", gitUrl, dest), WORK_DIR, null);
            if (rc != 0) { log("[git] Clone failed."); return null; }
        }
        log("[git] Source ready at: " + dest);
        return dest;
    }

    // ── Patch application-local.properties for local run ────────────────────
    // Switches the DB from SAP HANA (requires BTP credentials) to H2 in-memory
    // so the app starts without any external database.
    private void patchLocalProperties(String cloneDir) {
        try {
            // 1. Patch application-local.properties
            Path propsFile = Files.walk(Paths.get(cloneDir, "src", "main", "resources"))
                .filter(p -> p.getFileName().toString().equals("application-local.properties"))
                .findFirst()
                .orElse(null);

            if (propsFile == null) {
                log("[runner] No application-local.properties found — skipping patch.");
            } else {
                String original = Files.readString(propsFile);
                if (!original.contains("# patched-by-iscoper-runner")) {
                    // Supply hana.* pointing to H2 so @Value("${hana.url}") resolves
                    // AND override spring datasource for H2
                    String patched = original
                        .replaceAll("(?m)^(hana\\.url\\s*=.*)$", "# $1")
                        .replaceAll("(?m)^(hana\\.user\\s*=.*)$", "# $1")
                        .replaceAll("(?m)^(hana\\.password\\s*=.*)$", "# $1")
                        .replaceAll("(?m)^(hana\\.driver-class-name\\s*=.*)$", "# $1")
                        .replaceAll("(?m)^(spring\\.jpa\\.properties\\.hibernate\\.dialect\\s*=.*)$", "# $1")
                        + "\n\n# patched-by-iscoper-runner\n"
                        // hana.* values point to H2 so @Value injection succeeds
                        + "hana.url=jdbc:h2:mem:iscoper;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE\n"
                        + "hana.user=sa\n"
                        + "hana.password=\n"
                        + "hana.driver-class-name=org.h2.Driver\n"
                        // standard Spring datasource
                        + "spring.datasource.url=jdbc:h2:mem:iscoper;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE\n"
                        + "spring.datasource.driver-class-name=org.h2.Driver\n"
                        + "spring.datasource.username=sa\n"
                        + "spring.datasource.password=\n"
                        + "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect\n"
                        + "spring.jpa.hibernate.ddl-auto=create-drop\n"
                        + "spring.h2.console.enabled=true\n"
                        // SMTP stubs so mail beans don't fail
                        + "ISCOPER_SMTP_PASSWORD=stub\n"
                        + "iscoper.smtp.password=stub\n"
                        + "ISCOPER_SMTP_HOST=localhost\n"
                        + "iscoper.smtp.host=localhost\n"
                        + "ISCOPER_SMTP_USERNAME=stub\n"
                        + "iscoper.smtp.username=stub\n"
                        + "spring.autoconfigure.exclude="
                        + "org.springframework.boot.autoconfigure.mail.MailSenderAutoConfiguration\n";
                    Files.writeString(propsFile, patched);
                    log("[runner] Patched application-local.properties → H2 in-memory DB.");
                } else {
                    log("[runner] application-local.properties already patched.");
                }
            }

            // 2. Patch DatabaseConfig.java — replace HANA driver with H2
            Path dbConfig = Files.walk(Paths.get(cloneDir, "src", "main", "java"))
                .filter(p -> p.getFileName().toString().equals("DatabaseConfig.java"))
                .findFirst()
                .orElse(null);

            if (dbConfig != null) {
                String src = Files.readString(dbConfig);
                if (src.contains("com.sap.db.jdbc.Driver.class.getName()")) {
                    String patched = src.replace(
                        ".driverClassName(com.sap.db.jdbc.Driver.class.getName())",
                        ".driverClassName(\"org.h2.Driver\")"
                    );
                    Files.writeString(dbConfig, patched);
                    log("[runner] Patched DatabaseConfig.java → H2 driver.");
                } else {
                    log("[runner] DatabaseConfig.java already patched.");
                }
            }
        } catch (Exception e) {
            log("[runner] WARNING: Could not patch: " + e.getMessage());
        }
    }

    // ── Step 2: mvn package ──────────────────────────────────────────────────
    private String buildJar(String dir)
            throws IOException, InterruptedException {
        log("[maven] Building JAR (mvn clean package -DskipTests) ...");
        int rc = run(List.of("mvn", "clean", "package", "-DskipTests"), dir, null);
        if (rc != 0) { log("[maven] Build failed."); return null; }

        try (var s = Files.walk(Paths.get(dir, "target"), 1)) {
            return s.filter(p -> p.toString().endsWith(".jar")
                             && !p.toString().contains("sources")
                             && !p.toString().contains("original"))
                    .map(Path::toString)
                    .findFirst()
                    .orElse(null);
        }
    }

    // ── Auto-detect target packages from Java source files ───────────────────
    private String detectPackages(String dir) throws IOException {
        Set<String> pkgs = new TreeSet<>();
        try (var walk = Files.walk(Paths.get(dir, "src", "main", "java"))) {
            walk.filter(p -> p.toString().endsWith(".java"))
                .forEach(p -> {
                    try {
                        String content = Files.readString(p);
                        // detect controller / service / repository layers
                        boolean isLayer =
                            content.contains("@RestController") ||
                            content.contains("@Controller") ||
                            content.contains("@Service") ||
                            content.contains("@Repository") ||
                            content.contains("extends JpaRepository") ||
                            content.contains("extends CrudRepository");
                        if (!isLayer) return;

                        // extract package declaration
                        for (String line : content.lines().toList()) {
                            if (line.startsWith("package ")) {
                                String pkg = line.replace("package ", "")
                                                 .replace(";", "").trim();
                                pkgs.add(pkg);
                                break;
                            }
                        }
                    } catch (IOException ignored) {}
                });
        } catch (IOException e) {
            log("[runner] Could not scan source: " + e.getMessage());
        }

        if (pkgs.isEmpty()) {
            log("[runner] No annotated packages found — using full scan.");
            return "org.springframework.data.jpa.repository.support.SimpleJpaRepository";
        }
        return String.join(",", pkgs);
    }

    // ── Step 3: launch Spring Boot with OTel agents ──────────────────────────
    private void startBackend(String jarPath, String sourceRoot, String packages)
            throws IOException {
        log("[backend] Starting Spring Boot with tracing agents...");
        log("[backend] JAR: " + jarPath);

        List<String> cmd = new ArrayList<>(List.of(
            "java",
            "-javaagent:" + OTEL_AGENT,
            "-javaagent:" + CUSTOM_AGENT,
            "-Dspring.profiles.active=local",
            "-Dserver.port=8080",
            "-Dotel.service.name=iScoper-Tracer",
            "-Dotel.exporter.otlp.endpoint=http://localhost:4318",
            "-Dotel.exporter.otlp.protocol=http/protobuf",
            "-Dotel.traces.exporter=otlp,logging",
            "-Dotel.metrics.exporter=none",
            "-Dotel.traces.sampler=always_on",
            "-Dagent.target.packages=" + packages,
            "-Dagent.web.port=7070",
            "-Dagent.source.root=" + sourceRoot,
            "-jar", jarPath
        ));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        backendProcess = pb.start();

        // stream backend logs into logQueue
        Thread.ofVirtual().start(() -> {
            try (var reader = new BufferedReader(
                    new InputStreamReader(backendProcess.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log("[app] " + line);
                }
            } catch (IOException ignored) {}
        });

        log("[backend] Process started (PID " + backendProcess.pid() + ")");
    }

    // ── Step 5: pytest ───────────────────────────────────────────────────────
    private void runSeleniumTests(String uiUrl, String testsPath)
            throws IOException, InterruptedException {
        String dir = testsPath.isBlank() ? E2E_DIR : testsPath;
        log("[selenium] Running tests in: " + dir);
        Map<String, String> env = new HashMap<>(System.getenv());
        env.put("ISCOPER_BASE_URL", uiUrl);
        int rc = run(
            List.of(PYTHON3, "-m", "pytest", "-v", "--tb=short", "tests/"),
            dir, env);
        log("[selenium] Tests finished (exit code " + rc + ")");
    }

    // ── Step 6: trigger APIs against local backend ───────────────────────────
    private void triggerApis() throws IOException, InterruptedException {
        log("[trigger] Replaying captured APIs against localhost:8080...");
        run(List.of(PYTHON3, E2E_DIR + "/trigger_apis.py"), E2E_DIR, null);
        log("[trigger] Done. Check the trace viewer.");
    }

    public void replayApis() {
        ExecutorService exec = Executors.newSingleThreadExecutor();
        exec.submit(() -> {
            try { triggerApis(); } catch (Exception e) {
                log("[trigger] ERROR: " + e.getMessage());
            }
        });
        exec.shutdown();
    }

    // ── Process runner with live log streaming ───────────────────────────────
    private int run(List<String> cmd, String workDir, Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(new File(workDir));
        pb.redirectErrorStream(true);
        if (extraEnv != null) pb.environment().putAll(extraEnv);

        Process p = pb.start();
        try (var reader = new BufferedReader(
                new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                log(line);
            }
        }
        return p.waitFor();
    }

    private void log(String msg) {
        System.out.println(msg);
        logQueue.offer(msg);
    }
}
