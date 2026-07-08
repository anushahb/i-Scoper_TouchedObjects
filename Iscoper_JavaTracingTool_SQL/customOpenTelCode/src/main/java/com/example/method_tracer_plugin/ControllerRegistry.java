package com.example.method_tracer_plugin;

import org.springframework.context.ApplicationListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.stereotype.Controller;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Component
public class ControllerRegistry implements ApplicationListener<ApplicationReadyEvent> {

    public static final Set<String> controllerClassNames = new HashSet<>();

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        Map<String, Object> beans = event.getApplicationContext().getBeansWithAnnotation(RestController.class);
        beans.putAll(event.getApplicationContext().getBeansWithAnnotation(Controller.class));

        for (Object bean : beans.values()) {
            controllerClassNames.add(bean.getClass().getName());
            
        }
    }
    public static boolean isRegistered(String className) {
    if (controllerClassNames == null) {
        System.out.println(" ControllerRegistry not initialized yet.");
        return false;
    }
    return controllerClassNames.contains(className);
}


}
