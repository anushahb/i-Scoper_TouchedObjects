// package com.example.method_tracer_plugin;

// import net.bytebuddy.asm.Advice;

// public class ControllerAdviceTracer {

//     @Advice.OnMethodEnter
//     public static void onEnter(@Advice.Origin("#t") String className,
//                                @Advice.Origin("#m") String methodName) {
//         System.out.println("➡️ Endpoint touched: " + className + " -> " + methodName + "()");
//     }
// // }
// package com.example.method_tracer_plugin;

// import net.bytebuddy.asm.Advice;
// import java.util.*;

// public class ControllerAdviceTracer {

//     private static final ThreadLocal<Integer> callDepth = ThreadLocal.withInitial(() -> 0);
//     private static final ThreadLocal<Deque<String>> callStack = ThreadLocal.withInitial(ArrayDeque::new);

//     @Advice.OnMethodEnter
//     public static void onEnter(@Advice.Origin("#t") String className,
//                                @Advice.Origin("#m") String methodName) {
//         int depth = callDepth.get();
//         String prefix = "    ".repeat(depth); // 4 spaces per level
//         String pointer = depth == 0 ? "" : "└── ";

//         String full = className.substring(className.lastIndexOf('.') + 1) + "." + methodName + "()";
//         System.out.println(prefix + pointer + full);

//         callStack.get().push(full);
//         callDepth.set(depth + 1);
//     }

//     @Advice.OnMethodExit(onThrowable = Throwable.class)
//     public static void onExit() {
//         int depth = callDepth.get() - 1;
//         callDepth.set(depth);
//         callStack.get().poll(); // remove top of stack
//     }
// }
package com.example.method_tracer_plugin;

import net.bytebuddy.asm.Advice;
import java.util.ArrayDeque;
import java.util.Deque;

public class ControllerAdviceTracer {

    // Keeps track of how deep we are in nested method calls
    private static final ThreadLocal<Integer> callDepth = ThreadLocal.withInitial(() -> 0);

    // Stores the stack of methods entered for each thread
    private static final ThreadLocal<Deque<String>> callStack = ThreadLocal.withInitial(ArrayDeque::new);

    @Advice.OnMethodEnter
    public static void onEnter(@Advice.Origin("#t") String className,
                               @Advice.Origin("#m") String methodName) {
        int depth = callDepth.get();

        // Format method name as ClassName.methodName()
        String methodDisplay = className.substring(className.lastIndexOf('.') + 1) + "." + methodName + "()";

        // Indentation based on depth
        String indent = "    ".repeat(depth);
        String branch = (depth == 0) ? "" : "└── ";

        // Print the trace entry
        System.out.println(indent + branch + methodDisplay);

        // Update stack and depth
        callStack.get().push(methodDisplay);
        callDepth.set(depth + 1);
    }

    @Advice.OnMethodExit(onThrowable = Throwable.class)
    public static void onExit() {
        int depth = callDepth.get() - 1;
        callDepth.set(depth);

        String method = callStack.get().poll();
        String indent = "    ".repeat(depth);
        System.out.println(indent + " Exiting: " + method);
    }
}
