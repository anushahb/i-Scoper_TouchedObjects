package com.example.method_tracer_plugin;

public class RequestPathHolder {

    private static final ThreadLocal<String> requestPath   = new ThreadLocal<>();
    private static final ThreadLocal<String> requestMethod = new ThreadLocal<>();

    public static void set(String method, String path) {
        requestMethod.set(method != null ? method : "?");
        requestPath.set(path);
    }

    public static String getRequestPath() {
        String p = requestPath.get();
        return p != null ? p : "unknown";
    }

    public static String getRequestMethod() {
        String m = requestMethod.get();
        return m != null ? m : "?";
    }

    public static void clear() {
        requestPath.remove();
        requestMethod.remove();
    }
}