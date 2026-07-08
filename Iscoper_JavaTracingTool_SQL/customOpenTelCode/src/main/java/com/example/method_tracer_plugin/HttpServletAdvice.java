package com.example.method_tracer_plugin;

import net.bytebuddy.asm.Advice;

/**
 * Intercepts FrameworkServlet.processRequest(HttpServletRequest, HttpServletResponse)
 * to capture the HTTP method and URI into RequestPathHolder for the current thread.
 * Uses Object parameter + reflection to avoid classloader boundary issues with the
 * Jakarta Servlet API across the agent and Spring Boot's LaunchedClassLoader.
 */
public class HttpServletAdvice {

    @Advice.OnMethodEnter(inline = false)
    public static void onEnter(@Advice.Argument(0) Object request) {
        try {
            if (request == null) return;
            Class<?> rc     = request.getClass();
            String   method = (String) rc.getMethod("getMethod").invoke(request);
            String   uri    = (String) rc.getMethod("getRequestURI").invoke(request);
            RequestPathHolder.set(method, uri);
        } catch (Exception ignored) {}
    }

    @Advice.OnMethodExit(inline = false, onThrowable = Throwable.class)
    public static void onExit() {
        RequestPathHolder.clear();
    }
}
