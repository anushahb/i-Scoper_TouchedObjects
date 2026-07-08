package com.example.method_tracer_plugin;

import spoon.Launcher;
import spoon.reflect.CtModel;
import spoon.reflect.declaration.*;
import spoon.reflect.visitor.filter.TypeFilter;
import spoon.reflect.code.*;
import spoon.reflect.reference.*;

import java.util.*;

/**
 * SpoonCallGraphAnalyzer
 * ─────────────────────────────────────────────────────────────────────────────
 * Static analysis of Java source code (or bytecode via decompilation).
 * Given an entry method (e.g. a @GetMapping controller method), traces all
 * reachable method calls through the call graph.
 *
 * Usage:
 *   SpoonCallGraphAnalyzer analyzer = new SpoonCallGraphAnalyzer();
 *   analyzer.loadSources("/path/to/src/main/java");
 *   // OR load a JAR (needs spoon-core with --source-classpath support)
 *   // analyzer.loadJar("/path/to/app.jar");
 *
 *   CallNode root = analyzer.analyze("com.sap.iscoper.CoverageQueryController", "getCopyLinks");
 *   analyzer.print(root, 0);
 *
 * Dependencies (add to pom.xml):
 *   <dependency>
 *     <groupId>fr.inria.gforge.spoon</groupId>
 *     <artifactId>spoon-core</artifactId>
 *     <version>10.4.2</version>
 *   </dependency>
 */
public class SpoonCallGraphAnalyzer {

    private CtModel model;
    // Prevent infinite loops in recursive call graphs
    private final Set<String> visited = new HashSet<>();

    // ── Load source directory ─────────────────────────────────────────────────
    public void loadSources(String... sourcePaths) {
        Launcher launcher = new Launcher();
        for (String p : sourcePaths) launcher.addInputResource(p);
        launcher.getEnvironment().setNoClasspath(true);   // tolerates missing deps
        launcher.getEnvironment().setComplianceLevel(17);
        launcher.buildModel();
        this.model = launcher.getModel();
        System.out.println("[Spoon] Model built. Types: "
                + model.getAllTypes().size());
    }

    // ── Analyze from entry point ───────────────────────────────────────────────
    /**
     * @param fqClassName  fully-qualified class name, e.g. "com.sap.iscoper.CoverageQueryController"
     * @param methodName   method name, e.g. "getCopyLinks"
     * @return root CallNode of the static call tree
     */
    public CallNode analyze(String fqClassName, String methodName) {
        visited.clear();
        CtType<?> type = model.getAllTypes().stream()
                .filter(t -> t.getQualifiedName().equals(fqClassName))
                .findFirst().orElse(null);

        if (type == null) {
            System.out.println("[Spoon] Class not found: " + fqClassName);
            return new CallNode(fqClassName, methodName, 0);
        }

        CtMethod<?> method = type.getMethods().stream()
                .filter(m -> m.getSimpleName().equals(methodName))
                .findFirst().orElse(null);

        if (method == null) {
            System.out.println("[Spoon] Method not found: " + methodName + " in " + fqClassName);
            return new CallNode(fqClassName, methodName, 0);
        }

        return buildNode(type, method, 0);
    }

    // ── Recursively build call tree ───────────────────────────────────────────
    private CallNode buildNode(CtType<?> type, CtMethod<?> method, int depth) {
        String key = type.getQualifiedName() + "#" + method.getSimpleName();
        CallNode node = new CallNode(type.getQualifiedName(),
                method.getSimpleName(), depth);

        // Annotate REST mapping if present
        method.getAnnotations().forEach(a -> {
            String aName = a.getAnnotationType().getSimpleName();
            if (aName.endsWith("Mapping") || aName.endsWith("GetMapping")
                    || aName.endsWith("PostMapping") || aName.endsWith("RequestMapping")) {
                node.httpMethod = aName;
            }
        });

        if (visited.contains(key) || depth > 10) {
            node.note = depth > 10 ? "[max depth]" : "[recursive]";
            return node;
        }
        visited.add(key);

        // Find all method invocations inside this method body
        if (method.getBody() != null) {
            List<CtInvocation<?>> invocations =
                    method.getBody().getElements(new TypeFilter<>(CtInvocation.class));

            for (CtInvocation<?> inv : invocations) {
                CtExecutableReference<?> exec = inv.getExecutable();
                if (exec == null) continue;

                String calledClass = exec.getDeclaringType() != null
                        ? exec.getDeclaringType().getQualifiedName() : "?";
                String calledMethod = exec.getSimpleName();

                // Only follow calls within target packages
                String packages = System.getProperty("agent.target.packages",
                        "com.sap,com.example");
                boolean inScope = Arrays.stream(packages.split(","))
                        .anyMatch(p -> calledClass.startsWith(p.trim()));

                if (inScope) {
                    // Try to resolve the actual CtMethod
                    CtType<?> calledType = model.getAllTypes().stream()
                            .filter(t -> t.getQualifiedName().equals(calledClass))
                            .findFirst().orElse(null);

                    CtMethod<?> calledMethodObj = calledType == null ? null
                            : calledType.getMethods().stream()
                            .filter(m -> m.getSimpleName().equals(calledMethod))
                            .findFirst().orElse(null);

                    if (calledType != null && calledMethodObj != null) {
                        node.children.add(buildNode(calledType, calledMethodObj, depth + 1));
                    } else {
                        // Can't resolve body, still add as leaf
                        CallNode leaf = new CallNode(calledClass, calledMethod, depth + 1);
                        leaf.note = "[unresolved]";
                        node.children.add(leaf);
                    }
                }
            }
        }

        return node;
    }

    // ── Pretty-print to stdout ─────────────────────────────────────────────────
    public void print(CallNode node, int indent) {
        String pad   = "  ".repeat(indent);
        String arrow = indent == 0 ? "● " : "└─ ";
        String http  = node.httpMethod != null ? " [@" + node.httpMethod + "]" : "";
        String extra = node.note != null ? " " + node.note : "";
        System.out.println(pad + arrow + node.shortClass() + "." + node.method + "()"
                + http + extra);
        System.out.println(pad + "   " + "\u001B[90m" + node.fqClass + "\u001B[0m");
        for (CallNode child : node.children) print(child, indent + 1);
    }

    // ── Export to JSON for web UI ──────────────────────────────────────────────
    public String toJson(CallNode node) {
        StringBuilder sb = new StringBuilder();
        appendJson(sb, node);
        return sb.toString();
    }

    private void appendJson(StringBuilder sb, CallNode n) {
        sb.append("{\"class\":\"").append(escape(n.fqClass)).append("\"")
          .append(",\"method\":\"").append(escape(n.method)).append("\"")
          .append(",\"depth\":").append(n.depth)
          .append(",\"note\":\"").append(n.note == null ? "" : escape(n.note)).append("\"")
          .append(",\"httpMethod\":\"").append(n.httpMethod == null ? "" : escape(n.httpMethod)).append("\"")
          .append(",\"children\":[");
        for (int i = 0; i < n.children.size(); i++) {
            if (i > 0) sb.append(",");
            appendJson(sb, n.children.get(i));
        }
        sb.append("]}");
    }

    private String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // ── Data model ────────────────────────────────────────────────────────────
    public static class CallNode {
        public final String fqClass;
        public final String method;
        public final int depth;
        public String httpMethod;
        public String note;
        public final List<CallNode> children = new ArrayList<>();

        public CallNode(String fqClass, String method, int depth) {
            this.fqClass = fqClass;
            this.method  = method;
            this.depth   = depth;
        }

        public String shortClass() {
            return fqClass.contains(".")
                    ? fqClass.substring(fqClass.lastIndexOf('.') + 1)
                    : fqClass;
        }
    }

    // ── CLI entry point ───────────────────────────────────────────────────────
    /**
     * Run standalone:
     *   java -cp "spoon-core.jar:your-app.jar" \
     *        com.example.method_tracer_plugin.tools.SpoonCallGraphAnalyzer \
     *        /path/to/src/main/java \
     *        com.sap.iscoper.CoverageQueryController \
     *        getCopyLinks
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.out.println("Usage: SpoonCallGraphAnalyzer <srcDir> <className> <methodName>");
            System.exit(1);
        }
        SpoonCallGraphAnalyzer analyzer = new SpoonCallGraphAnalyzer();
        analyzer.loadSources(args[0]);
        CallNode root = analyzer.analyze(args[1], args[2]);
        System.out.println("\n═══ Static Call Graph ═══════════════════════════════════");
        analyzer.print(root, 0);
        System.out.println("═══════════════════════════════════════════════════════════\n");
    }
}
