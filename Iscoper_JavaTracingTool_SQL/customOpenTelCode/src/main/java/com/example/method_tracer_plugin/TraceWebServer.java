package com.example.method_tracer_plugin;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public class TraceWebServer {

    private static final List<TraceRecord> ALL_TRACES = new CopyOnWriteArrayList<>();
    private static final AtomicLong TRACE_ID = new AtomicLong(0);
    private static final ThreadLocal<TraceRecord> CURRENT = new ThreadLocal<>();

    public static synchronized void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", TraceWebServer::handleRoot);
        server.createContext("/traces", TraceWebServer::handleTraces);
        server.createContext("/clear",  TraceWebServer::handleClear);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
    }

    public static void recordEnter(int depth, String className, String methodName,
                                   String uri, String httpMethod) {
        TraceRecord rec = CURRENT.get();
        if (rec == null) {
            rec = new TraceRecord(TRACE_ID.incrementAndGet(), httpMethod, uri,
                    System.currentTimeMillis());
            CURRENT.set(rec);
            ALL_TRACES.add(rec);
            if (ALL_TRACES.size() > 500) ALL_TRACES.remove(0);
        }
        rec.nodes.add(new CallNode(depth, className, methodName, System.currentTimeMillis()));
    }

    public static void recordRequestEnd(String uri) {
        TraceRecord rec = CURRENT.get();
        if (rec != null) {
            rec.durationMs = System.currentTimeMillis() - rec.startMs;
            CURRENT.remove();
        }
    }

    private static void handleRoot(HttpExchange ex) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) { ex.sendResponseHeaders(405, -1); return; }
        byte[] body = TRACE_UI_HTML.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    private static void handleTraces(HttpExchange ex) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) { ex.sendResponseHeaders(405, -1); return; }
        String json = toJson(ALL_TRACES);
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    private static void handleClear(HttpExchange ex) throws IOException {
        ALL_TRACES.clear();
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(body); }
    }

    private static String toJson(List<TraceRecord> records) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < records.size(); i++) {
            if (i > 0) sb.append(",");
            TraceRecord r = records.get(i);
            sb.append("{\"id\":").append(r.id)
              .append(",\"httpMethod\":\"").append(escape(r.httpMethod)).append("\"")
              .append(",\"uri\":\"").append(escape(r.uri)).append("\"")
              .append(",\"startMs\":").append(r.startMs)
              .append(",\"durationMs\":").append(r.durationMs)
              .append(",\"nodes\":[");
            for (int j = 0; j < r.nodes.size(); j++) {
                if (j > 0) sb.append(",");
                CallNode n = r.nodes.get(j);
                sb.append("{\"depth\":").append(n.depth)
                  .append(",\"class\":\"").append(escape(n.className)).append("\"")
                  .append(",\"method\":\"").append(escape(n.methodName)).append("\"")
                  .append(",\"ts\":").append(n.ts).append("}");
            }
            sb.append("]}");
        }
        sb.append("]");
        return sb.toString();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    static class TraceRecord {
        long id; String httpMethod; String uri; long startMs; long durationMs;
        final List<CallNode> nodes = new CopyOnWriteArrayList<>();
        TraceRecord(long id, String httpMethod, String uri, long startMs) {
            this.id = id;
            this.httpMethod = httpMethod != null ? httpMethod : "?";
            this.uri = uri != null ? uri : "?";
            this.startMs = startMs;
        }
    }

    static class CallNode {
        int depth; String className; String methodName; long ts;
        CallNode(int d, String c, String m, long t) {
            depth = d; className = c; methodName = m; ts = t;
        }
    }

    static final String TRACE_UI_HTML = "<!-- Loaded from TraceWebServer.java -->"
        + "<html><head><meta http-equiv='refresh' content='0;url=http://localhost:7070'></head>"
        + "<body>Redirecting…</body></html>";
}
