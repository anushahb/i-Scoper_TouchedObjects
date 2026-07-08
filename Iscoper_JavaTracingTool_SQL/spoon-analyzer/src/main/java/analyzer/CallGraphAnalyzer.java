package analyzer;

import spoon.Launcher;
import spoon.reflect.declaration.*;
import spoon.reflect.visitor.filter.TypeFilter;
import spoon.reflect.code.*;
import spoon.reflect.reference.CtExecutableReference;

import java.util.*;

public class CallGraphAnalyzer {

    public static void main(String[] args) {

        // ── 1. Read arguments ──────────────────────────────────────────────
        if (args.length < 3) {
            System.out.println("Usage: java -jar spoon-analyzer.jar <sourceRoot> <className> <methodName>");
            System.out.println("Example: java -jar spoon-analyzer.jar /path/to/src com.example.MyClass myMethod");
            System.exit(1);
        }

        String sourceRoot  = args[0]; // Path to your Java source folder
        String targetClass = args[1]; // Fully qualified class name
        String targetMethod = args[2]; // Method name to analyze

        // ── 2. Load source code into Spoon ────────────────────────────────
        System.out.println("\n[Spoon] Loading source from: " + sourceRoot);
        Launcher launcher = new Launcher();
        launcher.addInputResource(sourceRoot);         // Point to your source root
        launcher.getEnvironment().setNoClasspath(true); // Don't need compiled .class files
        launcher.buildModel();                          // Parse all Java files
        System.out.println("[Spoon] Model built successfully.\n");

        // ── 3. Find the target class ──────────────────────────────────────
        CtClass<?> foundClass = null;
        for (CtType<?> type : launcher.getModel().getAllTypes()) {
            if (type.getQualifiedName().equals(targetClass) && type instanceof CtClass) {
                foundClass = (CtClass<?>) type;
                break;
            }
        }

        if (foundClass == null) {
            System.out.println("[ERROR] Class not found: " + targetClass);
            System.exit(1);
        }

        // ── 4. Find the target method ─────────────────────────────────────
        CtMethod<?> foundMethod = null;
        for (CtMethod<?> method : foundClass.getMethods()) {
            if (method.getSimpleName().equals(targetMethod)) {
                foundMethod = method;
                break;
            }
        }

        if (foundMethod == null) {
            System.out.println("[ERROR] Method not found: " + targetMethod);
            System.exit(1);
        }

        // ── 5. Analyze and print call graph ──────────────────────────────
        System.out.println("=========================================");
        System.out.println("  Call Graph for: " + targetClass + "#" + targetMethod);
        System.out.println("=========================================");
        printCallGraph(foundMethod, launcher, 0, new HashSet<>());
    }

    // Recursively prints what methods are called inside a given method
    static void printCallGraph(CtMethod<?> method, Launcher launcher, int depth, Set<String> visited) {

        String indent = "  ".repeat(depth);
        String signature = method.getDeclaringType().getQualifiedName()
                           + "#" + method.getSimpleName();

        // Avoid infinite loops (e.g. recursive methods)
        if (visited.contains(signature)) {
            System.out.println(indent + "↩ [already visited] " + signature);
            return;
        }
        visited.add(signature);

        System.out.println(indent + "→ " + signature);

        // Find all method calls inside this method body
        List<CtInvocation<?>> invocations =
            method.getElements(new TypeFilter<>(CtInvocation.class));

        for (CtInvocation<?> inv : invocations) {
            CtExecutableReference<?> execRef = inv.getExecutable();
            String calledClass  = execRef.getDeclaringType() != null
                                  ? execRef.getDeclaringType().getQualifiedName()
                                  : "unknown";
            String calledMethod = execRef.getSimpleName();

            // Try to find this method in the Spoon model (only works for YOUR code)
            CtMethod<?> resolved = findMethod(launcher, calledClass, calledMethod);

            if (resolved != null) {
                // It's YOUR code — recurse into it
                printCallGraph(resolved, launcher, depth + 1, visited);
            } else {
                // External library or JDK — just print it
                System.out.println(indent + "  [ext] " + calledClass + "#" + calledMethod);
            }
        }
    }

    // Looks up a method by class name and method name in the Spoon model
    static CtMethod<?> findMethod(Launcher launcher, String className, String methodName) {
        for (CtType<?> type : launcher.getModel().getAllTypes()) {
            if (type.getQualifiedName().equals(className) && type instanceof CtClass) {
                for (CtMethod<?> m : ((CtClass<?>) type).getMethods()) {
                    if (m.getSimpleName().equals(methodName)) {
                        return m;
                    }
                }
            }
        }
        return null;
    }
}