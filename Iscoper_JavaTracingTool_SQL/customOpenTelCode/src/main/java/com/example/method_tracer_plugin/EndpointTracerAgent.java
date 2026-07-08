package com.example.method_tracer_plugin;

import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.NamedElement;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.matcher.ElementMatchers;
import net.bytebuddy.utility.JavaModule;

import java.lang.instrument.Instrumentation;

public class EndpointTracerAgent {

    public static void premain(String agentArgs, Instrumentation inst) {

        String raw = System.getProperty("agent.target.packages", "com.sap,com.example");
        String[] packages = raw.split(",");
        System.out.println("[Tracer] Targeting packages: " + raw);

        int port = Integer.parseInt(System.getProperty("agent.web.port", "7070"));
        try {
            TraceWebServer.start(port);
            System.out.println("[Tracer] Trace UI -> http://localhost:" + port);
        } catch (Exception e) {
            System.out.println("[Tracer] Web server failed: " + e.getMessage());
        }

        // ── 1. Intercept Spring's FrameworkServlet.processRequest to capture URI ──
        // This fires on every HTTP request before the controller is called,
        // setting method+URI into RequestPathHolder for the current thread.
        new AgentBuilder.Default()
            .ignore(ElementMatchers.nameStartsWith("net.bytebuddy"))
            .type(ElementMatchers.named("org.springframework.web.servlet.FrameworkServlet"))
            .transform(new AgentBuilder.Transformer.ForAdvice()
                .include(EndpointTracerAgent.class.getClassLoader())
                .advice(
                    ElementMatchers.named("processRequest"),
                    HttpServletAdvice.class.getName()
                ))
            .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
            .with(new SilentListener())
            .installOn(inst);

        // ── 2. Instrument target app packages (controller / service / repo) ──
        ElementMatcher.Junction<NamedElement> typeMatcher = ElementMatchers.none();
        for (String pkg : packages) {
            String trimmed = pkg.trim();
            if (!trimmed.isEmpty()) {
                typeMatcher = typeMatcher.or(ElementMatchers.nameStartsWith(trimmed));
            }
        }

        new AgentBuilder.Default()
            .ignore(ElementMatchers.nameStartsWith("net.bytebuddy"))
            .ignore(ElementMatchers.nameStartsWith("com.example.method_tracer_plugin"))
            .ignore(ElementMatchers.nameStartsWith("org.springframework.cglib"))
            .ignore(ElementMatchers.nameStartsWith("sun."))
            .ignore(ElementMatchers.nameStartsWith("jdk."))
            .type(typeMatcher)
            .transform(new AgentBuilder.Transformer.ForAdvice()
                .include(EndpointTracerAgent.class.getClassLoader())
                .advice(
                    ElementMatchers.isMethod()
                        .and(ElementMatchers.not(ElementMatchers.isConstructor()))
                        .and(ElementMatchers.not(ElementMatchers.isSynthetic()))
                        .and(ElementMatchers.not(ElementMatchers.isAbstract()))
                        .and(ElementMatchers.not(ElementMatchers.isBridge())),
                    TraceAdvice.class.getName()
                ))
            .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
            .with(new SilentListener())
            .installOn(inst);

        System.out.println("[Tracer] Agent installed.");
    }

    static class SilentListener extends AgentBuilder.Listener.Adapter {
        @Override
        public void onError(String typeName, ClassLoader classLoader,
                            JavaModule module, boolean loaded, Throwable throwable) {
            if (!(throwable instanceof NoClassDefFoundError)) {
                System.out.println("[Tracer] WARN: " + typeName + " -> " + throwable.getMessage());
            }
        }
    }
}
