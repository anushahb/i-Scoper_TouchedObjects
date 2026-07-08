package com.example.method_tracer_plugin;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;

public class TraceContextHolder {
    private static final ThreadLocal<Span> spanHolder = new ThreadLocal<>();
    private static final ThreadLocal<Scope> scopeHolder = new ThreadLocal<>();

    public static void set(Span span, Scope scope) {
        spanHolder.set(span);
        scopeHolder.set(scope);
    }

    public static void endSpanIfExists() {
        try {
            Scope scope = scopeHolder.get();
            Span span = spanHolder.get();
            if (scope != null) scope.close();
            if (span != null) span.end();
        } catch (Exception ignored) {
        } finally {
            scopeHolder.remove();
            spanHolder.remove();
        }
    }
}
