package com.dsaviz.agent;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Inserts probe calls into one method.
 *
 * <p>Rules that keep the existing stack map frames valid:
 * <ul>
 *   <li>Code that runs "before" an instruction goes directly before it, after any label, line
 *       number or frame node, so a branch to that label runs the probe and the frame still
 *       describes the state at the probe's first instruction.</li>
 *   <li>Code that runs "after" an instruction goes directly after it, before any label.</li>
 *   <li>Every inserted sequence is stack-neutral and branch-free. Scratch locals live above the
 *       method's own locals and are written and read inside one sequence.</li>
 *   <li>In a constructor, {@code this} is never touched before the super or this constructor call.</li>
 * </ul>
 */
final class MethodInstrumenter implements Opcodes {

    static final String PROBE = "com/dsaviz/agent/Probe";

    /** Calls to these JDK owners cannot change arrays or collections the program can see. */
    private static final Set<String> PURE_OWNERS = Set.of(
            "java/lang/String", "java/lang/Math", "java/lang/StrictMath", "java/lang/Integer",
            "java/lang/Long", "java/lang/Double", "java/lang/Float", "java/lang/Character",
            "java/lang/Boolean", "java/lang/Byte", "java/lang/Short", "java/lang/Object",
            "java/io/PrintStream", "java/util/Objects", "java/lang/CharSequence");

    /** Types whose calls are reported as named operations (push, poll, get, ...). */
    private static final Set<String> COLLECTIONS = Set.of(
            "java/util/Collection", "java/util/SequencedCollection", "java/util/List", "java/util/ArrayList",
            "java/util/LinkedList", "java/util/Vector", "java/util/Stack", "java/util/Queue", "java/util/Deque",
            "java/util/ArrayDeque", "java/util/PriorityQueue", "java/util/Map", "java/util/SequencedMap",
            "java/util/HashMap", "java/util/LinkedHashMap", "java/util/SortedMap", "java/util/NavigableMap",
            "java/util/TreeMap", "java/util/Set", "java/util/SequencedSet", "java/util/HashSet",
            "java/util/LinkedHashSet", "java/util/SortedSet", "java/util/NavigableSet", "java/util/TreeSet",
            "java/util/AbstractCollection", "java/util/AbstractList", "java/util/AbstractMap");

    private static final Set<String> OPERATIONS = Set.of(
            "add", "addFirst", "addLast", "addAll", "offer", "offerFirst", "offerLast", "push", "pop", "poll",
            "pollFirst", "pollLast", "peek", "peekFirst", "peekLast", "element", "remove", "removeFirst",
            "removeLast", "get", "getFirst", "getLast", "getOrDefault", "set", "put", "putIfAbsent", "merge",
            "computeIfAbsent", "contains", "containsKey", "containsValue", "clear", "firstKey", "lastKey", "first",
            "last", "floorKey", "ceilingKey");

    private final String owner;
    private final MethodNode mn;
    private final UserClasses userClasses;
    private final boolean isStatic;
    private final boolean isCtor;
    private final Map<AbstractInsnNode, Integer> pos = new IdentityHashMap<>();
    private int methodId;
    private int scratch;

    MethodInstrumenter(String owner, MethodNode mn, UserClasses userClasses) {
        this.owner = owner;
        this.mn = mn;
        this.userClasses = userClasses;
        this.isStatic = (mn.access & ACC_STATIC) != 0;
        this.isCtor = mn.name.equals("<init>");
    }

    void instrument() {
        InsnList insns = mn.instructions;
        AbstractInsnNode[] original = insns.toArray();
        for (int i = 0; i < original.length; i++) pos.put(original[i], i);
        scratch = mn.maxLocals;

        Type[] argTypes = Type.getArgumentTypes(mn.desc);
        methodId = Probe.registerMethod(owner.replace('/', '.') + "." + mn.name, paramNames(argTypes));

        Set<LabelNode> handlers = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (TryCatchBlockNode tcb : mn.tryCatchBlocks) handlers.add(tcb.handler);

        LabelNode rangeStart = new LabelNode();
        boolean thisReady = !isCtor;
        int pendingNews = 0;
        int pendingLine = -1;
        boolean pendingHandler = false;

        for (AbstractInsnNode n : original) {
            if (n instanceof LineNumberNode ln) {
                pendingLine = ln.line;
                continue;
            }
            if (n instanceof LabelNode label) {
                if (handlers.contains(label)) pendingHandler = true;
                continue;
            }
            if (n.getOpcode() < 0) continue; // frame nodes

            if (pendingHandler) {
                insns.insertBefore(n, caughtProbe());
                pendingHandler = false;
            }
            if (pendingLine >= 0) {
                insns.insertBefore(n, lineProbe(pendingLine));
                pendingLine = -1;
            }

            int op = n.getOpcode();
            switch (op) {
                case ISTORE, LSTORE, FSTORE, DSTORE, ASTORE -> {
                    VarInsnNode v = (VarInsnNode) n;
                    LocalVariableNode lv = localAt(v.var, pos.get(n) + 1);
                    if (lv != null) insns.insert(n, localProbe(v.var, lv));
                }
                case IINC -> {
                    IincInsnNode v = (IincInsnNode) n;
                    LocalVariableNode lv = localAt(v.var, pos.get(n) + 1);
                    if (lv != null) insns.insert(n, localProbe(v.var, lv));
                }
                case IRETURN, LRETURN, FRETURN, DRETURN, ARETURN -> insns.insertBefore(n, returnProbe(op));
                case RETURN -> {
                    InsnList l = new InsnList();
                    l.add(push(methodId));
                    l.add(probe("retVoid", "(I)V"));
                    insns.insertBefore(n, l);
                }
                case PUTFIELD -> {
                    if (thisReady) insns.insertBefore(n, fieldProbe((FieldInsnNode) n));
                }
                case PUTSTATIC -> insns.insertBefore(n, staticProbe((FieldInsnNode) n));
                case IASTORE, LASTORE, FASTORE, DASTORE, AASTORE, BASTORE, CASTORE, SASTORE ->
                        insns.insertBefore(n, arrayProbe(op));
                case IALOAD, LALOAD, FALOAD, DALOAD, AALOAD, BALOAD, CALOAD, SALOAD -> {
                    InsnList l = new InsnList();
                    l.add(new InsnNode(DUP2));
                    l.add(probe("arrayLoad", "(Ljava/lang/Object;I)V"));
                    insns.insertBefore(n, l);
                }
                case INVOKEVIRTUAL, INVOKEINTERFACE, INVOKESTATIC, INVOKESPECIAL -> {
                    MethodInsnNode m = (MethodInsnNode) n;
                    if (isOperation(m)) insns.insert(n, operationProbe(n, m));
                    if (isExit(m)) insns.insertBefore(n, probe("beforeExit", "()V"));
                    if (!m.name.equals("<init>") && mayMutate(m)) {
                        InsnList l = new InsnList();
                        l.add(new InsnNode(ICONST_1));
                        l.add(new FieldInsnNode(PUTSTATIC, PROBE, "dirty", "Z"));
                        insns.insert(n, l);
                    }
                }
                default -> { }
            }

            // Constructor bookkeeping: find the super(...) or this(...) call. Each NEW is paired
            // with one <init> call; the first <init> call with no NEW outstanding is ours.
            if (isCtor && !thisReady) {
                if (op == NEW) {
                    pendingNews++;
                } else if (op == INVOKESPECIAL && ((MethodInsnNode) n).name.equals("<init>")) {
                    if (pendingNews == 0) {
                        thisReady = true;
                        InsnList l = new InsnList();
                        l.add(new VarInsnNode(ALOAD, 0));
                        l.add(push(methodId));
                        l.add(probe("ctorReady", "(Ljava/lang/Object;I)V"));
                        l.add(rangeStart);
                        insns.insert(n, l);
                    } else {
                        pendingNews--;
                    }
                }
            }
        }

        InsnList entry = entryProbe(argTypes);
        if (!isCtor) entry.add(rangeStart);
        insns.insert(entry);

        if (thisReady) addExitHandler(rangeStart);
    }

    // ---- probes ----

    private InsnList entryProbe(Type[] argTypes) {
        InsnList l = new InsnList();
        l.add(push(methodId));
        if (isStatic || isCtor) {
            l.add(new InsnNode(ACONST_NULL));
        } else {
            l.add(new VarInsnNode(ALOAD, 0));
        }
        if (argTypes.length == 0) {
            l.add(new InsnNode(ACONST_NULL));
        } else {
            l.add(push(argTypes.length));
            l.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
            int slot = isStatic ? 0 : 1;
            for (int i = 0; i < argTypes.length; i++) {
                Type t = argTypes[i];
                l.add(new InsnNode(DUP));
                l.add(push(i));
                l.add(new VarInsnNode(t.getOpcode(ILOAD), slot));
                box(l, t.getDescriptor().charAt(0));
                l.add(new InsnNode(AASTORE));
                slot += t.getSize();
            }
        }
        l.add(probe("enter", "(ILjava/lang/Object;[Ljava/lang/Object;)V"));
        return l;
    }

    private InsnList lineProbe(int line) {
        InsnList l = new InsnList();
        l.add(push(line));
        l.add(push(methodId));
        l.add(probe("line", "(II)V"));
        return l;
    }

    private InsnList caughtProbe() {
        InsnList l = new InsnList();
        l.add(new InsnNode(DUP));
        l.add(push(methodId));
        l.add(probe("caught", "(Ljava/lang/Throwable;I)V"));
        return l;
    }

    private InsnList localProbe(int var, LocalVariableNode lv) {
        Type t = Type.getType(lv.desc);
        InsnList l = new InsnList();
        l.add(new VarInsnNode(t.getOpcode(ILOAD), var));
        box(l, lv.desc.charAt(0));
        l.add(new LdcInsnNode(lv.name));
        l.add(push(methodId));
        l.add(probe("local", "(Ljava/lang/Object;Ljava/lang/String;I)V"));
        return l;
    }

    private InsnList returnProbe(int op) {
        InsnList l = new InsnList();
        l.add(new InsnNode(op == LRETURN || op == DRETURN ? DUP2 : DUP));
        box(l, Type.getReturnType(mn.desc).getDescriptor().charAt(0));
        l.add(push(methodId));
        l.add(probe("ret", "(Ljava/lang/Object;I)V"));
        return l;
    }

    /** Stack before: obj, value. Saves the value, reports, restores. */
    private InsnList fieldProbe(FieldInsnNode f) {
        Type t = Type.getType(f.desc);
        InsnList l = new InsnList();
        l.add(new VarInsnNode(t.getOpcode(ISTORE), scratch));
        l.add(new InsnNode(DUP));
        l.add(new VarInsnNode(t.getOpcode(ILOAD), scratch));
        box(l, f.desc.charAt(0));
        l.add(new LdcInsnNode(f.owner.replace('/', '.')));
        l.add(new LdcInsnNode(f.name));
        l.add(probe("field", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)V"));
        l.add(new VarInsnNode(t.getOpcode(ILOAD), scratch));
        return l;
    }

    /**
     * Saves the receiver and arguments of a collection call before it runs; returns the code that
     * reports them, with the result, after it. Nothing can jump between the two.
     */
    private InsnList operationProbe(AbstractInsnNode call, MethodInsnNode m) {
        Type[] args = Type.getArgumentTypes(m.desc);
        int[] slots = new int[args.length];
        int next = scratch + 1;
        for (int i = 0; i < args.length; i++) {
            slots[i] = next;
            next += args[i].getSize();
        }
        InsnList before = new InsnList();
        for (int i = args.length - 1; i >= 0; i--) before.add(new VarInsnNode(args[i].getOpcode(ISTORE), slots[i]));
        before.add(new InsnNode(DUP));
        before.add(new VarInsnNode(ASTORE, scratch));
        for (int i = 0; i < args.length; i++) before.add(new VarInsnNode(args[i].getOpcode(ILOAD), slots[i]));
        mn.instructions.insertBefore(call, before);

        Type result = Type.getReturnType(m.desc);
        InsnList after = new InsnList();
        if (result.getSize() == 0) {
            after.add(new InsnNode(ACONST_NULL));
        } else {
            after.add(new InsnNode(result.getSize() == 2 ? DUP2 : DUP));
            box(after, result.getDescriptor().charAt(0));
        }
        after.add(new VarInsnNode(ALOAD, scratch));
        after.add(push(args.length));
        after.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < args.length; i++) {
            after.add(new InsnNode(DUP));
            after.add(push(i));
            after.add(new VarInsnNode(args[i].getOpcode(ILOAD), slots[i]));
            box(after, args[i].getDescriptor().charAt(0));
            after.add(new InsnNode(AASTORE));
        }
        after.add(new LdcInsnNode(m.name));
        after.add(probe("operation", "(Ljava/lang/Object;Ljava/lang/Object;[Ljava/lang/Object;Ljava/lang/String;)V"));
        return after;
    }

    private InsnList staticProbe(FieldInsnNode f) {
        Type t = Type.getType(f.desc);
        InsnList l = new InsnList();
        l.add(new InsnNode(t.getSize() == 2 ? DUP2 : DUP));
        box(l, f.desc.charAt(0));
        l.add(new LdcInsnNode(f.owner.replace('/', '.')));
        l.add(new LdcInsnNode(f.name));
        l.add(probe("staticField", "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)V"));
        return l;
    }

    /** Stack before: array, index, value. */
    private InsnList arrayProbe(int op) {
        char kind;
        Type t;
        switch (op) {
            case IASTORE -> { kind = 'I'; t = Type.INT_TYPE; }
            case LASTORE -> { kind = 'J'; t = Type.LONG_TYPE; }
            case FASTORE -> { kind = 'F'; t = Type.FLOAT_TYPE; }
            case DASTORE -> { kind = 'D'; t = Type.DOUBLE_TYPE; }
            case AASTORE -> { kind = 'L'; t = Type.getType(Object.class); }
            case BASTORE -> { kind = 'I'; t = Type.INT_TYPE; } // byte[] or boolean[]; the probe decides
            case CASTORE -> { kind = 'C'; t = Type.INT_TYPE; }
            default -> { kind = 'S'; t = Type.INT_TYPE; }
        }
        int valueSlot = scratch;
        int indexSlot = scratch + 2;
        InsnList l = new InsnList();
        l.add(new VarInsnNode(t.getOpcode(ISTORE), valueSlot));
        l.add(new VarInsnNode(ISTORE, indexSlot));
        l.add(new InsnNode(DUP));
        l.add(new VarInsnNode(ILOAD, indexSlot));
        l.add(new VarInsnNode(t.getOpcode(ILOAD), valueSlot));
        box(l, kind);
        l.add(probe("arrayStore", "(Ljava/lang/Object;ILjava/lang/Object;)V"));
        l.add(new VarInsnNode(ILOAD, indexSlot));
        l.add(new VarInsnNode(t.getOpcode(ILOAD), valueSlot));
        return l;
    }

    /**
     * Catch-all handler around the body: reports the exceptional exit and rethrows. Appended last,
     * so the method's own handlers keep priority. Its frame declares no locals, which every state
     * in the range is assignable to.
     */
    private void addExitHandler(LabelNode rangeStart) {
        LabelNode rangeEnd = new LabelNode();
        LabelNode handler = new LabelNode();
        InsnList l = new InsnList();
        l.add(rangeEnd);
        l.add(handler);
        l.add(new FrameNode(F_NEW, 0, new Object[0], 1, new Object[] {"java/lang/Throwable"}));
        l.add(new InsnNode(DUP));
        l.add(push(methodId));
        l.add(probe("thrown", "(Ljava/lang/Throwable;I)V"));
        l.add(new InsnNode(ATHROW));
        mn.instructions.add(l);
        mn.tryCatchBlocks.add(new TryCatchBlockNode(rangeStart, rangeEnd, handler, null));
    }

    // ---- helpers ----

    private static boolean isExit(MethodInsnNode m) {
        return (m.owner.equals("java/lang/System") && m.name.equals("exit"))
                || (m.owner.equals("java/lang/Runtime") && (m.name.equals("exit") || m.name.equals("halt")));
    }

    private boolean isOperation(MethodInsnNode m) {
        if (m.getOpcode() == INVOKESTATIC || !OPERATIONS.contains(m.name)) return false;
        String supplier = userClasses.jdkSupplier(m.owner, m.name, m.desc);
        return supplier != null && COLLECTIONS.contains(supplier);
    }

    private boolean mayMutate(MethodInsnNode m) {
        String supplier = userClasses.jdkSupplier(m.owner, m.name, m.desc);
        return supplier != null && !PURE_OWNERS.contains(supplier) && !supplier.startsWith("[");
    }

    /** The named local variable in {@code var} whose scope covers original position {@code p}. */
    private LocalVariableNode localAt(int var, int p) {
        if (mn.localVariables == null) return null;
        for (LocalVariableNode lv : mn.localVariables) {
            if (lv.index != var) continue;
            Integer start = pos.get(lv.start);
            Integer end = pos.get(lv.end);
            if (start != null && end != null && start <= p && p < end) return lv;
        }
        return null;
    }

    private String[] paramNames(Type[] argTypes) {
        String[] names = new String[argTypes.length];
        int slot = isStatic ? 0 : 1;
        for (int i = 0; i < argTypes.length; i++) {
            names[i] = paramName(slot, i);
            slot += argTypes[i].getSize();
        }
        return names;
    }

    private String paramName(int slot, int i) {
        LocalVariableNode best = null;
        if (mn.localVariables != null) {
            for (LocalVariableNode lv : mn.localVariables) {
                if (lv.index == slot && (best == null || pos.get(lv.start) < pos.get(best.start))) best = lv;
            }
        }
        if (best != null) return best.name;
        if (mn.parameters != null && i < mn.parameters.size() && mn.parameters.get(i).name != null) {
            return mn.parameters.get(i).name;
        }
        return "arg" + i;
    }

    private static MethodInsnNode probe(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, PROBE, name, desc, false);
    }

    private static AbstractInsnNode push(int v) {
        if (v >= -1 && v <= 5) return new InsnNode(ICONST_0 + v);
        if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) return new IntInsnNode(BIPUSH, v);
        if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) return new IntInsnNode(SIPUSH, v);
        return new LdcInsnNode(v);
    }

    private static void box(InsnList l, char t) {
        String[] b = switch (t) {
            case 'Z' -> new String[] {"java/lang/Boolean", "(Z)Ljava/lang/Boolean;"};
            case 'C' -> new String[] {"java/lang/Character", "(C)Ljava/lang/Character;"};
            case 'B' -> new String[] {"java/lang/Byte", "(B)Ljava/lang/Byte;"};
            case 'S' -> new String[] {"java/lang/Short", "(S)Ljava/lang/Short;"};
            case 'I' -> new String[] {"java/lang/Integer", "(I)Ljava/lang/Integer;"};
            case 'J' -> new String[] {"java/lang/Long", "(J)Ljava/lang/Long;"};
            case 'F' -> new String[] {"java/lang/Float", "(F)Ljava/lang/Float;"};
            case 'D' -> new String[] {"java/lang/Double", "(D)Ljava/lang/Double;"};
            default -> null;
        };
        if (b != null) l.add(new MethodInsnNode(INVOKESTATIC, b[0], "valueOf", b[1], false));
    }
}
