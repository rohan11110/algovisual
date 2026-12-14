package com.dsaviz.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dsaviz.trace.Limits;
import com.dsaviz.trace.RunResult;
import com.sun.jdi.AbsentInformationException;
import com.sun.jdi.Bootstrap;
import com.sun.jdi.IncompatibleThreadStateException;
import com.sun.jdi.Location;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.StackFrame;
import com.sun.jdi.ThreadReference;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.connect.LaunchingConnector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.event.LocatableEvent;
import com.sun.jdi.event.StepEvent;
import com.sun.jdi.event.VMDeathEvent;
import com.sun.jdi.event.VMDisconnectEvent;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.EventRequestManager;
import com.sun.jdi.request.StepRequest;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * Build-plan step 3: line order and call depth from the agent must match an independent view of
 * the same program, taken by stepping it with the debugger interface (JDI).
 *
 * <p>JDI steps the program one bytecode at a time (STEP_MIN) and records a step whenever execution
 * reaches the start of a line-table entry, which is the agent's definition of a line event, observed
 * independently. A step is (method, line, depth of user frames); consecutive identical steps are
 * merged on both sides, as the agent does. JDI's STEP_LINE is not used: it skips a line reached
 * directly on return from a call, which the agent correctly records.
 *
 * <p>Two known JDWP reporting gaps are normalised away, symmetrically:
 * <ul>
 *   <li>JDI does not step into static initialisers the JVM runs implicitly, so agent steps inside a
 *       {@code <clinit>} frame (and anything it calls) are left out.</li>
 *   <li>When a callee returns and the caller's next instruction is a bare {@code return} that starts
 *       a line entry, JDWP sometimes posts no step for it, although it must execute. Such steps are
 *       dropped from both sequences.</li>
 * </ul>
 */
@Execution(ExecutionMode.CONCURRENT)
class JdiReferenceTest {

    record Step(String method, int line, int depth) {
        @Override
        public String toString() {
            return method + ":" + line + "@" + depth;
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "BubbleSort", "BinarySearch", "TwoPointerPairSum", "LinkedListReverse", "BstInsert", "MinHeap",
        "TrieWords", "GraphDfsRecursive", "FibRecursive", "FibMemo", "Knapsack", "NQueens", "MergeSort",
        "QuickSort", "ArrayStack", "LinkedQueue", "ShapesInheritance", "InnerClassCounter",
        "ExceptionHandling", "MatrixSpiral", "UnionFind", "EnumSwitch", "StaticInitOrder", "GraphBfs",
        "FlexibleConstructor", "CompactMain"
    })
    void agentMatchesJdi(String name) throws Exception {
        String code = TestSupport.source(name);
        RunResult r = TestSupport.runCode(code, TestSupport.stdin(name), Limits.defaults());
        assertEquals("completed", r.status(), r.stderr());
        List<Step> agent = collapse(agentSteps(r.events()));

        Path work = Files.createTempDirectory("dsaviz-jdi");
        try {
            Path classes = work.resolve("classes");
            SourceCompiler.Result compiled = new SourceCompiler().compile(code, work.resolve("src"), classes);
            assertTrue(compiled.ok(), compiled.errors().toString());
            String typeName = compiled.fileName().replace(".java", "");
            String mainClass = MainClassFinder.find(classes, typeName).orElseThrow();
            List<Step> jdi = collapse(jdiSteps(classes, mainClass, userClasses(classes)));
            Set<String> bareReturns = bareReturnLines(classes);
            jdi = dropReturnAfterCall(jdi, bareReturns);
            agent = dropReturnAfterCall(agent, bareReturns);

            assertTrue(jdi.size() >= 2, "JDI recorded too few steps: " + jdi);
            assertEquals(jdi, agent, name + ": agent and JDI disagree at step " + firstDifference(jdi, agent));
        } finally {
            TraceRunner.deleteTree(work);
        }
    }

    // ---- agent side ----

    /** Line steps from the trace, starting at the first line of main (static initialisers before it are skipped). */
    static List<Step> agentSteps(List<JsonNode> events) {
        Map<String, Step> frames = new HashMap<>();
        List<String> stack = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        boolean inMain = false;
        for (JsonNode e : events) {
            String type = e.get("type").stringValue();
            if (type.equals("call")) {
                String method = e.get("method").stringValue();
                frames.put(e.get("frame").stringValue(), new Step(method, 0, e.get("depth").intValue()));
                stack.add(method);
                if (method.endsWith(".main")) inMain = true;
            } else if (type.equals("return")) {
                stack.removeLast();
            } else if (type.equals("line") && inMain && stack.stream().noneMatch(m -> m.endsWith(".<clinit>"))) {
                Step f = frames.get(e.get("frame").stringValue());
                steps.add(new Step(f.method(), e.get("line").intValue(), f.depth()));
            }
        }
        return steps;
    }

    // ---- JDI side ----

    static List<Step> jdiSteps(Path classes, String mainClass, Set<String> userClasses) throws Exception {
        LaunchingConnector connector = Bootstrap.virtualMachineManager().defaultConnector();
        Map<String, Connector.Argument> args = connector.defaultArguments();
        args.get("main").setValue(mainClass);
        args.get("options").setValue("-cp " + classes.toAbsolutePath());
        VirtualMachine vm = connector.launch(args);
        drain(vm.process().getInputStream());
        drain(vm.process().getErrorStream());

        EventRequestManager erm = vm.eventRequestManager();
        ClassPrepareRequest prepare = erm.createClassPrepareRequest();
        prepare.addClassFilter(mainClass);
        prepare.enable();

        List<Step> steps = new ArrayList<>();
        boolean done = false;
        while (!done) {
            EventSet set = vm.eventQueue().remove(30_000);
            if (set == null) throw new IllegalStateException("JDI timed out");
            for (Event e : set) {
                if (e instanceof ClassPrepareEvent cpe) {
                    ReferenceType type = cpe.referenceType();
                    var main = type.methodsByName("main").stream()
                            .filter(m -> !m.isAbstract())
                            .findFirst().orElseThrow();
                    BreakpointRequest bp = erm.createBreakpointRequest(main.location());
                    bp.enable();
                } else if (e instanceof BreakpointEvent be) {
                    be.request().disable();
                    StepRequest step = erm.createStepRequest(be.thread(), StepRequest.STEP_MIN, StepRequest.STEP_INTO);
                    for (String p : List.of("java.*", "javax.*", "jdk.*", "sun.*", "com.sun.*")) {
                        step.addClassExclusionFilter(p);
                    }
                    step.enable();
                    record(be, userClasses, steps);
                } else if (e instanceof StepEvent se) {
                    record(se, userClasses, steps);
                } else if (e instanceof VMDeathEvent || e instanceof VMDisconnectEvent) {
                    done = true;
                }
            }
            if (!done) set.resume();
        }
        return steps;
    }

    private static void record(LocatableEvent e, Set<String> userClasses, List<Step> steps)
            throws IncompatibleThreadStateException, AbsentInformationException {
        Location loc = e.location();
        String type = loc.declaringType().name();
        if (!userClasses.contains(type)) return;
        // A line event is the start of a line-table entry being reached.
        boolean entryStart = loc.method().allLineLocations().stream().anyMatch(l -> l.codeIndex() == loc.codeIndex());
        if (!entryStart) return;
        ThreadReference thread = e.thread();
        int depth = 0;
        for (StackFrame f : thread.frames()) {
            if (userClasses.contains(f.location().declaringType().name())) depth++;
        }
        steps.add(new Step(type + "." + loc.method().name(), loc.lineNumber(), depth));
    }

    private static void drain(InputStream in) {
        Thread.ofVirtual().start(() -> {
            try (in) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            } catch (java.io.IOException ignored) {
                // process ended
            }
        });
    }

    static Set<String> userClasses(Path classes) throws java.io.IOException {
        Set<String> names = new HashSet<>();
        try (Stream<Path> files = Files.walk(classes)) {
            files.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                String rel = classes.relativize(p).toString();
                names.add(rel.substring(0, rel.length() - 6).replace('/', '.'));
            });
        }
        return names;
    }

    // ---- normalisation ----

    /** "Class.method:line" for every line-table entry whose first instruction is a return. */
    static Set<String> bareReturnLines(Path classes) throws java.io.IOException {
        Set<String> out = new HashSet<>();
        try (Stream<Path> files = Files.walk(classes)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                var cn = new org.objectweb.asm.tree.ClassNode();
                new org.objectweb.asm.ClassReader(Files.readAllBytes(p)).accept(cn, 0);
                for (var mn : cn.methods) {
                    for (var insn : mn.instructions) {
                        if (!(insn instanceof org.objectweb.asm.tree.LineNumberNode ln)) continue;
                        var next = ln.getNext();
                        while (next != null && next.getOpcode() < 0) next = next.getNext();
                        int op = next == null ? -1 : next.getOpcode();
                        if (op >= org.objectweb.asm.Opcodes.IRETURN && op <= org.objectweb.asm.Opcodes.RETURN) {
                            out.add(cn.name.replace('/', '.') + "." + mn.name + ":" + ln.line);
                        }
                    }
                }
            }
        }
        return out;
    }

    static List<Step> dropReturnAfterCall(List<Step> steps, Set<String> bareReturns) {
        List<Step> out = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            boolean afterReturn = i > 0 && steps.get(i - 1).depth() > s.depth();
            if (afterReturn && bareReturns.contains(s.method() + ":" + s.line())) continue;
            out.add(s);
        }
        return collapse(out);
    }

    static List<Step> collapse(List<Step> steps) {
        List<Step> out = new ArrayList<>();
        for (Step s : steps) {
            if (out.isEmpty() || !out.getLast().equals(s)) out.add(s);
        }
        return out;
    }

    private static String firstDifference(List<Step> a, List<Step> b) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            if (!a.get(i).equals(b.get(i))) {
                return i + ": jdi=" + a.subList(Math.max(0, i - 3), Math.min(a.size(), i + 4))
                        + " agent=" + b.subList(Math.max(0, i - 3), Math.min(b.size(), i + 4));
            }
        }
        return n + " (lengths " + a.size() + " vs " + b.size() + ")";
    }
}
