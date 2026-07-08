package com.example.method_tracer_plugin;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

public class EndpointRegistry {
    public static final Map<String, String> methodToPath = new ConcurrentHashMap<>();
}
