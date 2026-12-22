package com.dsaviz.agent;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Counting instead of recording, for measuring how the work grows with the size of the input. A
 * step is a line that runs, or a loop going round. Steps are added up per line of {@code main}: a
 * main method that calls the code once per size, each on its own line, measures all sizes in one
 * run. The count of a line is written when main moves on from it, so a run that is stopped keeps
 * the finished ones and never reports half a count.
 */
public final class Counter {

    private static final String NAME = "com/dsaviz/agent/Counter";
    private static final int MAX_LINES = 1_000;

    private static TraceWriter out;
    private static long max;
    private static long total;
    private static long steps;
    private static int line;
    private static int written;

    private Counter() {}

    static void init(AgentConfig config) throws IOException {
        out = new TraceWriter(config.traceFile);
        max = config.maxSteps;
    }

    // ------------------------------------------------------------------ called by instrumented code

    public static void step() {
        steps++;
        if (++total > max) halt();
    }

    public static void mainLine(int at) {
        finishLine();
        line = at;
    }

    /** main returned. Not called when it ends with an exception: the line it was on never finished. */
    public static void finishLine() {
        if (steps > 0 && written < MAX_LINES) {
            written++;
            out.writeLine("{\"marker\":\"count\",\"line\":" + line + ",\"steps\":" + steps + "}");
            out.flush();
        }
        steps = 0;
    }

    private static void halt() {
        out.writeLine("{\"marker\":\"limit\",\"limit\":\"steps\"}");
        out.close();
        System.out.flush();
        System.err.flush();
        Runtime.getRuntime().halt(Probe.LIMIT_EXIT_CODE);
    }

    // ------------------------------------------------------------------ instrumentation

    /** Every inserted sequence is stack-neutral and branch-free, so existing stack map frames stay valid. */
    static void instrument(MethodNode mn) {
        boolean main = mn.name.equals("main") && (mn.desc.equals("([Ljava/lang/String;)V") || mn.desc.equals("()V"));
        InsnList insns = mn.instructions;
        int pendingLine = -1;
        Set<LabelNode> behind = Collections.newSetFromMap(new IdentityHashMap<>());
        for (AbstractInsnNode n : insns.toArray()) {
            if (n instanceof LabelNode label) behind.add(label);
            if (n instanceof LineNumberNode ln) {
                pendingLine = ln.line;
                continue;
            }
            if (n.getOpcode() < 0) continue; // labels and frames
            if (pendingLine >= 0) {
                if (main) {
                    insns.insertBefore(n, new LdcInsnNode(pendingLine));
                    insns.insertBefore(n, call("mainLine", "(I)V"));
                } else {
                    insns.insertBefore(n, call("step", "()V"));
                }
                pendingLine = -1;
            }
            if (main && n.getOpcode() == Opcodes.RETURN) insns.insertBefore(n, call("finishLine", "()V"));
            if (n instanceof JumpInsnNode j && behind.contains(j.label)) insns.insertBefore(n, call("step", "()V"));
        }
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, NAME, name, desc, false);
    }
}
