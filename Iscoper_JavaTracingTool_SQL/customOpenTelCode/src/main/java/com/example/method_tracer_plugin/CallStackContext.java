package com.example.method_tracer_plugin;

import java.util.ArrayDeque;
import java.util.Deque;

public class CallStackContext {
    private static final ThreadLocal<Deque<String>> stack = ThreadLocal.withInitial(ArrayDeque::new);

    public static void push(String info) {
        stack.get().push(info);
    }

    public static void pop() {
        if (!stack.get().isEmpty()) {
            stack.get().pop();
        }
    }

    public static void printStack() {
        System.out.println("Current Call Trace:");
        stack.get().descendingIterator().forEachRemaining(System.out::println);
    }

    public static void clear() {
        stack.get().clear();
    }
}
