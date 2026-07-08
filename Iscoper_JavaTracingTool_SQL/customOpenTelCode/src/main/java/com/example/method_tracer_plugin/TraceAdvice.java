package com.example.method_tracer_plugin;

import net.bytebuddy.asm.Advice;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class TraceAdvice {

    private static final String RESET  = "[0m";
    private static final String GREEN  = "[32m";
    private static final String YELLOW = "[33m";
    private static final String CYAN   = "[36m";
    private static final String RED    = "[31m";
    private static final String BOLD   = "[1m";
    private static final String BLUE   = "[34m";
    private static final String WHITE  = "[37m";

    // Sequential counter across all API calls (never resets)
    private static final AtomicLong API_COUNTER = new AtomicLong(0);

    private static final ThreadLocal<Integer>       DEPTH      = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<AtomicInteger> STEP       = ThreadLocal.withInitial(AtomicInteger::new);
    private static final ThreadLocal<Long>          START_TIME = ThreadLocal.withInitial(() -> 0L);
    private static final ThreadLocal<Deque<String>> STACK      = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Boolean>       IN_ADVICE  = ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Advice.OnMethodEnter(inline = false)
    public static void onEnter(
            @Advice.Origin("#t") String className,
            @Advice.Origin("#m") String methodName) {

        if (IN_ADVICE.get()) return;
        IN_ADVICE.set(Boolean.TRUE);

        try {
            String target = System.getProperty("agent.target.packages", "com.sap,com.example");
            boolean relevant = false;
            for (String pkg : target.split(",")) {
                if (className.startsWith(pkg.trim())) { relevant = true; break; }
            }
            if (!relevant || className.startsWith("com.example.method_tracer_plugin")) return;

            // Skip VO/model/domain getter-setter noise — these are not meaningful trace nodes
            if (methodName.startsWith("get") || methodName.startsWith("set") || methodName.startsWith("is")) {
                String sc = className.contains(".")
                        ? className.substring(className.lastIndexOf('.') + 1) : className;
                sc = sc.contains("$$") ? sc.substring(0, sc.indexOf("$$")) : sc;
                if (sc.endsWith("VO") || sc.endsWith("Model") || sc.endsWith("Entity")
                        || sc.endsWith("Request") || sc.endsWith("Response")
                        || sc.endsWith("DTO") || sc.endsWith("Dto")) return;
            }

            int depth = DEPTH.get();
            DEPTH.set(depth + 1);

            String shortClass = className.contains(".")
                    ? className.substring(className.lastIndexOf('.') + 1) : className;
            if (shortClass.contains("$$"))
                shortClass = shortClass.substring(0, shortClass.indexOf("$$"));

            String label = shortClass + "." + methodName + "()";

            if (depth == 0) {
                String uri    = RequestPathHolder.getRequestPath();
                String method = RequestPathHolder.getRequestMethod();

                // If filter didn't set it, use Spring's RequestContextHolder (reflection so no
                // compile-time dependency on Spring — the scheduling app's classloader has it)
                if ("unknown".equals(uri) || "?".equals(method)) {
                    try {
                        Class<?> rch   = Class.forName("org.springframework.web.context.request.RequestContextHolder");
                        Object   attrs = rch.getMethod("getRequestAttributes").invoke(null);
                        if (attrs != null) {
                            Object req = attrs.getClass().getMethod("getRequest").invoke(attrs);
                            method = (String) req.getClass().getMethod("getMethod").invoke(req);
                            uri    = (String) req.getClass().getMethod("getRequestURI").invoke(req);
                            RequestPathHolder.set(method, uri);
                        }
                    } catch (Exception ignored) {}
                }

                // Skip if still no active HTTP request (startup / background threads)
                if ("unknown".equals(uri) || "?".equals(method)) {
                    DEPTH.set(0);
                    return;
                }

                long apiNum = API_COUNTER.incrementAndGet();
                START_TIME.set(System.currentTimeMillis());
                STEP.get().set(0);

                String header = "  API #" + apiNum + "  " + method + " " + uri;
                System.out.println(BOLD + BLUE + "┌" + "─".repeat(70) + "┐" + RESET);
                System.out.println(BOLD + BLUE + "│" + GREEN + padRight(header, 70) + BLUE + "│" + RESET);
                System.out.println(BOLD + BLUE + "└" + "─".repeat(70) + "┘" + RESET);
            }

            int step   = STEP.get().incrementAndGet();
            String indent = "  " + "    ".repeat(depth);
            String branch = depth == 0 ? "──" : "├─";
            System.out.println(CYAN + indent + branch + " "
                    + BOLD + "[" + step + "] " + label + RESET
                    + "  " + YELLOW + "(" + shortPackage(className) + ")" + RESET);

            TraceWebServer.recordEnter(depth, className, methodName,
                    RequestPathHolder.getRequestPath(),
                    RequestPathHolder.getRequestMethod());

            STACK.get().push(label);

        } finally {
            IN_ADVICE.set(Boolean.FALSE);
        }
    }

    @Advice.OnMethodExit(inline = false, onThrowable = Throwable.class)
    public static void onExit(@Advice.Thrown Throwable thrown) {

        if (IN_ADVICE.get()) return;
        IN_ADVICE.set(Boolean.TRUE);

        try {
            int depth = DEPTH.get() - 1;
            if (depth < 0) { DEPTH.set(0); return; }
            DEPTH.set(depth);

            Deque<String> stack = STACK.get();
            String label  = stack.isEmpty() ? "?" : stack.pop();
            String indent = "  " + "    ".repeat(depth);

            if (thrown != null) {
                System.out.println(RED + indent + "✗ " + label
                        + "  THREW: " + thrown.getClass().getSimpleName() + RESET);
            }

            if (depth == 0) {
                long ms = System.currentTimeMillis() - START_TIME.get();
                System.out.println(WHITE + "  " + "─".repeat(68) + RESET);
                System.out.println(GREEN + BOLD + "  ✓ completed in " + ms + "ms" + RESET);
                System.out.println();
                TraceWebServer.recordRequestEnd(RequestPathHolder.getRequestPath());
            }

        } finally {
            IN_ADVICE.set(Boolean.FALSE);
        }
    }

    private static String shortPackage(String className) {
        int last = className.lastIndexOf('.');
        if (last < 0) return className;
        String pkg = className.substring(0, last);
        int prev = pkg.lastIndexOf('.');
        return prev < 0 ? pkg : "…" + pkg.substring(prev);
    }

    private static String padRight(String s, int width) {
        if (s.length() >= width) return s.substring(0, width);
        return s + " ".repeat(width - s.length());
    }
}
