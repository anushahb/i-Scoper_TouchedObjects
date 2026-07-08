package com.example.method_tracer_plugin;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
@Component
public class EndpointScanner implements ApplicationListener<ApplicationReadyEvent> {

    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        handlerMapping.getHandlerMethods().forEach((mappingInfo, handlerMethod) -> {
            String className = handlerMethod.getBeanType().getName();
            String methodName = handlerMethod.getMethod().getName();
            String key = className + "#" + methodName;

            // Multiple paths possible
            for (String pattern : mappingInfo.getPatternsCondition().getPatterns()) {
                EndpointRegistry.methodToPath.put(key, pattern);
                System.out.println("✅ Mapped: " + key + " -> " + pattern);
            }
        });
    }
}
