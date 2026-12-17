package com.dsaviz.runner;

import com.dsaviz.trace.CodeAnalysis;
import com.dsaviz.trace.CodeAnalysis.Branch;
import com.dsaviz.trace.CodeAnalysis.Fact;
import com.dsaviz.trace.CodeAnalysis.FieldInfo;
import com.dsaviz.trace.CodeAnalysis.Loop;
import com.dsaviz.trace.CodeAnalysis.MethodInfo;
import com.dsaviz.trace.CodeAnalysis.TypeInfo;
import com.dsaviz.trace.CodeAnalysis.Variable;
import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;

/**
 * Reads the attributed syntax tree of a submission and reports facts about how each variable is
 * used: which arrays are filled from their own earlier entries, which are walked as a graph, and so
 * on. It uses javac's tree API, so it sees exactly the program that is compiled, with every name and
 * type resolved. It looks at structure and data flow only; names such as "dp" or "graph" mean
 * nothing here.
 */
final class SourceAnalyzer {

    private static final int MAX_FACTS = 12;

    private final Trees trees;
    private final Elements elements;
    private final CompilationUnitTree unit;
    private final Map<Tree, Element> symbols = new IdentityHashMap<>();
    private final Map<Element, VarInfo> vars = new LinkedHashMap<>();
    private final List<TypeInfo> types = new ArrayList<>();
    private final List<MethodInfo> methods = new ArrayList<>();
    private final List<Loop> loops = new ArrayList<>();
    private final List<Branch> branches = new ArrayList<>();
    private final Map<Element, MethodFacts> bodies = new LinkedHashMap<>();

    private static final class VarInfo {
        String scope;
        String name;
        String type;
        String shape;
        int line;
        final List<Set<String>> indexes = new ArrayList<>();
        final Map<String, Fact> facts = new LinkedHashMap<>();
    }

    /** An element of an indexed variable: a[i][j], list.get(i), map.get(k). */
    private record Access(Element base, List<ExpressionTree> index) {}

    /** What one method body contains, collected before any rule runs. */
    private static final class MethodFacts {
        MethodTree tree;
        ExecutableElement element;
        String name;
        /** Every expression assigned to a local or parameter. */
        final Map<Element, List<ExpressionTree>> defs = new HashMap<>();
        /** for (x : expr) */
        final Map<Element, ExpressionTree> elementOf = new HashMap<>();
        final Set<Element> callees = new HashSet<>();
        final List<MethodInvocationTree> selfCalls = new ArrayList<>();
        boolean selfCallInLoop;
        /** Variables changed with ++ or --. */
        final Set<Element> stepped = new HashSet<>();
        /** Which arrays and texts an integer variable indexes in this method. */
        final Map<Element, Set<VarInfo>> indexed = new LinkedHashMap<>();
        /** last - first, perhaps + 1: possibly the size of a range between two positions. */
        final List<BinaryTree> differences = new ArrayList<>();
        /** Variables moved by their lowest set bit, or used as a row of bits. Judged once it is known what they index. */
        final List<BitUse> lowbits = new ArrayList<>();
        final List<BitUse> bits = new ArrayList<>();
    }

    /** @param vars the fact's variables; @param plain it only involves a shift or the last bit, as index arithmetic does */
    private record BitUse(Element of, int line, String text, List<String> vars, boolean plain) {}

    private SourceAnalyzer(JavacTask task, CompilationUnitTree unit) {
        this.trees = Trees.instance(task);
        this.elements = task.getElements();
        this.unit = unit;
    }

    /** Call after the task's analyze() and before its generate(), which rewrites the trees. */
    static CodeAnalysis analyze(JavacTask task, CompilationUnitTree unit) {
        SourceAnalyzer a = new SourceAnalyzer(task, unit);
        a.resolveSymbols();
        a.collectDeclarations();
        for (MethodFacts m : a.bodies.values()) a.applyRules(m);
        return a.result();
    }

    private CodeAnalysis result() {
        List<Variable> out = new ArrayList<>();
        for (VarInfo v : vars.values()) {
            List<List<String>> idx = new ArrayList<>();
            for (Set<String> dim : v.indexes) idx.add(limit(new ArrayList<>(dim), CodeAnalysis.MAX_PER_ENTRY));
            out.add(new Variable(v.scope, v.name, v.type, v.shape, v.line, limit(idx, 8),
                    limit(new ArrayList<>(v.facts.values()), CodeAnalysis.MAX_PER_ENTRY)));
        }
        return new CodeAnalysis(limit(types, CodeAnalysis.MAX_ENTRIES), limit(methods, CodeAnalysis.MAX_ENTRIES),
                limit(out, CodeAnalysis.MAX_ENTRIES), limit(loops, CodeAnalysis.MAX_ENTRIES), limit(branches, CodeAnalysis.MAX_ENTRIES));
    }

    private static <T> List<T> limit(List<T> l, int n) {
        return l.size() <= n ? l : l.subList(0, n);
    }

    // ------------------------------------------------------------------ declarations

    private void resolveSymbols() {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void v) {
                if (t instanceof IdentifierTree || t instanceof MemberSelectTree || t instanceof MethodInvocationTree
                        || t instanceof VariableTree || t instanceof MethodTree || t instanceof ClassTree) {
                    Element e = trees.getElement(new com.sun.source.util.TreePath(getCurrentPath(), t));
                    if (e != null) symbols.put(t, e);
                }
                return super.scan(t, v);
            }
        }.scan(new com.sun.source.util.TreePath(unit), null);
    }

    private void collectDeclarations() {
        new TreeScanner<Void, MethodFacts>() {
            private String typeName = "";
            private int loopDepth;

            @Override
            public Void visitClass(ClassTree t, MethodFacts m) {
                String before = typeName;
                int depth = loopDepth;
                loopDepth = 0;
                if (symbols.get(t) instanceof TypeElement te) {
                    typeName = elements.getBinaryName(te).toString();
                    List<FieldInfo> fields = new ArrayList<>();
                    for (Tree member : t.getMembers()) {
                        if (member instanceof VariableTree f && symbols.get(f) instanceof VariableElement fe) {
                            if (fe.getKind() == ElementKind.ENUM_CONSTANT) continue;
                            fields.add(new FieldInfo(f.getName().toString(), clip(simple(fe.asType())), link(fe.asType(), te)));
                        }
                    }
                    types.add(new TypeInfo(typeName, line(t), limit(fields, CodeAnalysis.MAX_PER_ENTRY)));
                }
                super.visitClass(t, null);
                typeName = before;
                loopDepth = depth;
                return null;
            }

            @Override
            public Void visitMethod(MethodTree t, MethodFacts outer) {
                if (!(symbols.get(t) instanceof ExecutableElement e) || t.getBody() == null) return super.visitMethod(t, outer);
                MethodFacts m = new MethodFacts();
                m.tree = t;
                m.element = e;
                m.name = typeName + "." + t.getName();
                bodies.put(e, m);
                return super.visitMethod(t, m);
            }

            @Override
            public Void visitVariable(VariableTree t, MethodFacts m) {
                if (symbols.get(t) instanceof VariableElement e && e.getKind() != ElementKind.ENUM_CONSTANT) {
                    VarInfo v = new VarInfo();
                    v.scope = e.getKind() == ElementKind.FIELD || m == null ? typeName : m.name;
                    v.name = t.getName().toString();
                    v.type = clip(simple(e.asType()));
                    v.shape = shape(e.asType());
                    v.line = line(t);
                    if (!v.name.isEmpty()) vars.put(e, v);
                    if (m != null && t.getInitializer() != null) define(m, e, t.getInitializer());
                }
                return super.visitVariable(t, m);
            }

            @Override
            public Void visitAssignment(AssignmentTree t, MethodFacts m) {
                if (m != null && variable(t.getVariable()) instanceof Element e) define(m, e, t.getExpression());
                return super.visitAssignment(t, m);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree t, MethodFacts m) {
                if (m != null && variable(t.getVariable()) instanceof Element e) define(m, e, t.getExpression());
                return super.visitCompoundAssignment(t, m);
            }

            @Override
            public Void visitUnary(UnaryTree t, MethodFacts m) {
                boolean steps = switch (t.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> true;
                    default -> false;
                };
                if (m != null && steps && variable(t.getExpression()) instanceof Element e) m.stepped.add(e);
                return super.visitUnary(t, m);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, MethodFacts m) {
                if (m != null && symbols.get(t) instanceof ExecutableElement callee) {
                    m.callees.add(callee);
                    if (callee.equals(m.element)) {
                        m.selfCalls.add(t);
                        if (loopDepth > 0) m.selfCallInLoop = true;
                    }
                }
                return super.visitMethodInvocation(t, m);
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree t, MethodFacts m) {
                if (m != null && symbols.get(t.getVariable()) instanceof Element e) m.elementOf.put(e, t.getExpression());
                loop("for each", t, t.getStatement(), t.getVariable().getName() + " : " + t.getExpression());
                loopDepth++;
                super.visitEnhancedForLoop(t, m);
                loopDepth--;
                return null;
            }

            @Override
            public Void visitForLoop(ForLoopTree t, MethodFacts m) {
                loop("for", t, t.getStatement(), t.getCondition() == null ? "forever" : t.getCondition().toString());
                loopDepth++;
                super.visitForLoop(t, m);
                loopDepth--;
                return null;
            }

            @Override
            public Void visitWhileLoop(WhileLoopTree t, MethodFacts m) {
                loop("while", t, t.getStatement(), strip(t.getCondition()).toString());
                loopDepth++;
                super.visitWhileLoop(t, m);
                loopDepth--;
                return null;
            }

            @Override
            public Void visitDoWhileLoop(DoWhileLoopTree t, MethodFacts m) {
                loop("do while", t, t.getStatement(), strip(t.getCondition()).toString());
                loopDepth++;
                super.visitDoWhileLoop(t, m);
                loopDepth--;
                return null;
            }

            @Override
            public Void visitIf(IfTree t, MethodFacts m) {
                StatementTree els = t.getElseStatement();
                branches.add(new Branch(line(t), clip(strip(t.getCondition()).toString()), firstLine(t.getThenStatement()),
                        endLine(t.getThenStatement()), els == null ? 0 : firstLine(els), els == null ? 0 : endLine(els)));
                return super.visitIf(t, m);
            }
        }.scan(unit, null);

        for (MethodFacts m : bodies.values()) {
            List<String> params = new ArrayList<>();
            for (VariableTree p : m.tree.getParameters()) params.add(p.getName().toString());
            boolean mutual = m.selfCalls.isEmpty() && reaches(m.element, m.element, new HashSet<>());
            methods.add(new MethodInfo(m.name, line(m.tree), endLine(m.tree), limit(params, CodeAnalysis.MAX_PER_ENTRY),
                    m.selfCalls.size(), m.selfCallInLoop, mutual));
        }
    }

    private static void define(MethodFacts m, Element e, ExpressionTree value) {
        m.defs.computeIfAbsent(e, k -> new ArrayList<>()).add(value);
    }

    private boolean reaches(Element from, Element target, Set<Element> seen) {
        MethodFacts m = bodies.get(from);
        if (m == null || !seen.add(from)) return false;
        return m.callees.contains(target) || m.callees.stream().anyMatch(c -> reaches(c, target, seen));
    }

    private void loop(String kind, Tree t, StatementTree body, String text) {
        loops.add(new Loop(kind, line(t), endLine(t), firstLine(body), clip(text)));
    }

    // ------------------------------------------------------------------ rules

    private void applyRules(MethodFacts m) {
        new TreeScanner<Void, List<ExpressionTree>>() {
            @Override
            public Void visitClass(ClassTree t, List<ExpressionTree> conds) {
                return null; // a class declared inside the method has its own methods
            }

            @Override
            public Void visitArrayAccess(ArrayAccessTree t, List<ExpressionTree> conds) {
                recordAccess(m, t);
                return super.visitArrayAccess(t, conds);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, List<ExpressionTree> conds) {
                recordAccess(m, t);
                textCall(m, t);
                collectionCall(m, t);
                return super.visitMethodInvocation(t, conds);
            }

            @Override
            public Void visitVariable(VariableTree t, List<ExpressionTree> conds) {
                if (t.getInitializer() != null && symbols.get(t) instanceof Element e) bitUpdate(m, t, e, null, t.getInitializer());
                return super.visitVariable(t, conds);
            }

            @Override
            public Void visitAssignment(AssignmentTree t, List<ExpressionTree> conds) {
                if (variable(t.getVariable()) instanceof Element e) bitUpdate(m, t, e, null, t.getExpression());
                write(m, t, t.getVariable(), t.getExpression(), false, conds);
                return super.visitAssignment(t, conds);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree t, List<ExpressionTree> conds) {
                if (variable(t.getVariable()) instanceof Element e) bitUpdate(m, t, e, t.getKind(), t.getExpression());
                write(m, t, t.getVariable(), t.getExpression(), true, conds);
                return super.visitCompoundAssignment(t, conds);
            }

            @Override
            public Void visitBinary(BinaryTree t, List<ExpressionTree> conds) {
                if (isComparison(t.getKind())) compare(m, t);
                bitOperands(m, t);
                if (t.getKind() == Tree.Kind.MINUS || t.getKind() == Tree.Kind.PLUS) m.differences.add(t);
                return super.visitBinary(t, conds);
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree t, List<ExpressionTree> conds) {
                neighbourLoop(m, t);
                characterLoop(t);
                return super.visitEnhancedForLoop(t, conds);
            }

            @Override
            public Void visitIf(IfTree t, List<ExpressionTree> conds) {
                List<ExpressionTree> inner = new ArrayList<>(conds);
                inner.add(t.getCondition());
                scan(t.getCondition(), conds);
                scan(t.getThenStatement(), inner);
                scan(t.getElseStatement(), inner);
                return null;
            }
        }.scan(m.tree.getBody(), List.of());
        for (BinaryTree t : m.differences) rangeSize(m, t);
        gridRules(m);
        matrixGraphRule(m);
        parentLinks(m);
        nodeRanges(m);
        for (BitUse u : m.lowbits) {
            for (VarInfo v : m.indexed.getOrDefault(u.of(), Set.of())) if (v.shape.equals("array")) fact(v, "lowbit", u.line(), u.text(), u.vars());
        }
        for (BitUse u : m.bits) {
            // p >>= 1 and i & 1 on a position in an array are ways to find another position, not work on bits.
            boolean position = m.indexed.containsKey(u.of()) && (u.plain() || m.lowbits.stream().anyMatch(l -> l.of().equals(u.of())));
            if (!position && vars.get(u.of()) instanceof VarInfo v) fact(v, "bits", u.line(), u.text(), u.vars());
        }
    }

    // ---- forests stored as links to parents: x moves to a[x] until it reaches a root ----

    private void parentLinks(MethodFacts m) {
        for (Map.Entry<Element, VarInfo> entry : vars.entrySet()) {
            Element links = entry.getKey();
            VarInfo v = entry.getValue();
            if (!Set.of("array", "list", "map").contains(v.shape)) continue;
            Map<Element, ExpressionTree> climbs = new LinkedHashMap<>();
            m.defs.forEach((x, defs) -> {
                for (ExpressionTree def : defs) if (follows(m, def, x, links, new HashSet<>())) climbs.putIfAbsent(x, def);
            });
            List<? extends VariableTree> params = m.tree.getParameters();
            for (int i = 0; i < params.size(); i++) {
                if (!(symbols.get(params.get(i)) instanceof Element x)) continue;
                for (MethodInvocationTree call : m.selfCalls) {
                    if (i < call.getArguments().size() && follows(m, call.getArguments().get(i), x, links, new HashSet<>())) climbs.putIfAbsent(x, call);
                }
            }
            climbs.forEach((x, step) -> {
                String root = rootTest(m, x, links);
                if (root != null) fact(v, "parentLink", line(step), step.toString(), List.of(x.getSimpleName().toString(), root));
            });
        }
    }

    /** a[x], a[a[x]], a[x] = a[a[x]], or a local that holds one of those. */
    private boolean follows(MethodFacts m, ExpressionTree e, Element x, Element links, Set<Element> seen) {
        ExpressionTree s = strip(e);
        if (s instanceof AssignmentTree a) return follows(m, a.getVariable(), x, links, seen) || follows(m, a.getExpression(), x, links, seen);
        Access a = access(m, s);
        if (a != null) {
            return a.base().equals(links) && a.index().size() == 1
                    && (x.equals(variable(a.index().getFirst())) || follows(m, a.index().getFirst(), x, links, seen));
        }
        Element v = variable(s);
        return v != null && !v.equals(x) && seen.add(v)
                && m.defs.getOrDefault(v, List.of()).stream().anyMatch(d -> follows(m, d, x, links, seen));
    }

    /** "self" if a root is its own parent (a[x] == x), "negative" if it holds a negative number; null if nothing asks. */
    private String rootTest(MethodFacts m, Element x, Element links) {
        String[] found = new String[1];
        contains(m.tree.getBody(), t -> {
            if (t instanceof BinaryTree b && isComparison(b.getKind())) {
                boolean left = follows(m, b.getLeftOperand(), x, links, new HashSet<>());
                boolean right = follows(m, b.getRightOperand(), x, links, new HashSet<>());
                ExpressionTree other = left ? b.getRightOperand() : b.getLeftOperand();
                boolean same = b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO;
                if (left == right) return false;
                if (same && x.equals(variable(other))) found[0] = "self";
                else if (same && isMinusOne(other) || !same && left && isLiteral(other, 0)) found[0] = "negative";
            } else if (t instanceof MethodInvocationTree c && c.getArguments().size() == 1 && c.getMethodSelect() instanceof MemberSelectTree s
                    && s.getIdentifier().contentEquals("equals")) {
                ExpressionTree arg = c.getArguments().getFirst();
                if (follows(m, s.getExpression(), x, links, new HashSet<>()) && x.equals(variable(arg))
                        || follows(m, arg, x, links, new HashSet<>()) && x.equals(variable(s.getExpression()))) found[0] = "self";
            }
            return found[0] != null;
        });
        return found[0];
    }

    // ---- trees stored by position: the children of node i are at 2i and 2i + 1, or at 2i + 1 and 2i + 2 ----

    /** of * times + plus */
    private record Linear(Element of, int times, int plus) {}

    private Linear linear(MethodFacts m, ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (e instanceof LiteralTree l) return l.getValue() instanceof Integer n ? new Linear(null, 0, n) : null;
        Element v = variable(e);
        if (v != null) {
            if (!isInteger(v.asType())) return null;
            List<ExpressionTree> defs = m.defs.getOrDefault(v, List.of());
            if (defs.size() == 1 && !m.stepped.contains(v) && v.getKind() == ElementKind.LOCAL_VARIABLE && !contains(defs.getFirst(), t -> v.equals(symbols.get(t)))) {
                Linear l = linear(m, defs.getFirst());
                if (l != null && l.of() != null && l.times() == 2) return l;
            }
            return new Linear(v, 1, 0);
        }
        if (!(e instanceof BinaryTree b)) return null;
        Linear l = linear(m, b.getLeftOperand());
        Linear r = linear(m, b.getRightOperand());
        if (l == null || r == null) return null;
        boolean number = r.of() == null;
        return switch (b.getKind()) {
            case PLUS -> number ? new Linear(l.of(), l.times(), l.plus() + r.plus()) : l.of() == null ? new Linear(r.of(), r.times(), r.plus() + l.plus()) : null;
            case MINUS -> number ? new Linear(l.of(), l.times(), l.plus() - r.plus()) : null;
            case MULTIPLY -> number ? new Linear(l.of(), l.times() * r.plus(), l.plus() * r.plus()) : l.of() == null ? new Linear(r.of(), r.times() * l.plus(), r.plus() * l.plus()) : null;
            case LEFT_SHIFT -> number && r.plus() >= 0 && r.plus() < 8 ? new Linear(l.of(), l.times() << r.plus(), l.plus() << r.plus()) : null;
            case OR -> number && r.plus() == 1 && l.times() % 2 == 0 && l.plus() % 2 == 0 ? new Linear(l.of(), l.times(), l.plus() + 1) : null;
            default -> null;
        };
    }

    /** Which of the two ways of numbering children these places use: the root's own place, or -1 if they are not both children. */
    private int rootOf(MethodFacts m, Element node, List<ExpressionTree> places) {
        Set<Integer> offsets = new HashSet<>();
        for (ExpressionTree p : places) {
            Linear l = linear(m, p);
            if (l != null && node.equals(l.of()) && l.times() == 2) offsets.add(l.plus());
        }
        return offsets.containsAll(Set.of(0, 1)) ? 1 : offsets.containsAll(Set.of(1, 2)) ? 0 : -1;
    }

    /** a[i] is made from both its children: their values, or what the calls for them return. */
    private void childPair(MethodFacts m, VarInfo v, Access a, ExpressionTree value, List<Access> reads, String text, Tree at) {
        if (!v.shape.equals("array") || a.index().size() != 1) return;
        ExpressionTree place = strip(a.index().getFirst());
        List<ExpressionTree> from = new ArrayList<>(reads.stream().filter(r -> r.index().size() == 1).map(r -> r.index().getFirst()).toList());
        // t[p / 2] = t[p] + t[p ^ 1]
        if (place instanceof BinaryTree b && (b.getKind() == Tree.Kind.DIVIDE && isLiteral(b.getRightOperand(), 2)
                || (b.getKind() == Tree.Kind.RIGHT_SHIFT || b.getKind() == Tree.Kind.UNSIGNED_RIGHT_SHIFT) && isLiteral(b.getRightOperand(), 1))
                && variable(b.getLeftOperand()) instanceof Element p) {
            boolean self = from.stream().anyMatch(i -> p.equals(variable(i)));
            boolean other = from.stream().anyMatch(i -> strip(i) instanceof BinaryTree x && x.getKind() == Tree.Kind.XOR
                    && p.equals(variable(x.getLeftOperand())) && isLiteral(x.getRightOperand(), 1));
            if (self && other) fact(v, "childPair", line(at), text, List.of(p.getSimpleName().toString(), "1"));
            return;
        }
        Element node = variable(place);
        if (node == null) return;
        int root = rootOf(m, node, from);
        int param = parameter(m, node);
        if (root < 0 && param >= 0) {
            List<ExpressionTree> passed = new ArrayList<>();
            contains(value, t -> {
                if (t instanceof MethodInvocationTree c && m.selfCalls.contains(c) && param < c.getArguments().size()) passed.add(c.getArguments().get(param));
                return false;
            });
            root = rootOf(m, node, passed);
        }
        if (root >= 0) fact(v, "childPair", line(at), text, List.of(node.getSimpleName().toString(), String.valueOf(root)));
    }

    /**
     * f(node, lo, hi) that calls f(left child, lo, mid) and f(right child, mid + 1, hi): node stands for the range lo..hi.
     * Both calls pass on one end of the range unchanged; other parameters are passed on by both or by neither.
     */
    private void nodeRanges(MethodFacts m) {
        List<? extends VariableTree> params = m.tree.getParameters();
        for (int n = 0; n < params.size(); n++) {
            if (!(symbols.get(params.get(n)) instanceof Element node) || !m.indexed.containsKey(node)) continue;
            int at = n;
            List<MethodInvocationTree> calls = m.selfCalls.stream().filter(c -> c.getArguments().size() == params.size()).toList();
            int root = rootOf(m, node, calls.stream().<ExpressionTree>map(c -> c.getArguments().get(at)).toList());
            if (root < 0) continue;
            MethodInvocationTree left = null;
            MethodInvocationTree right = null;
            for (MethodInvocationTree c : calls) {
                Linear l = linear(m, c.getArguments().get(n));
                if (l == null || l.times() != 2 || !node.equals(l.of())) continue;
                if (l.plus() == 1 - root) left = c;
                else right = c;
            }
            if (left == null || right == null) continue;
            int lo = -1;
            int hi = -1;
            for (int i = 0; i < params.size(); i++) {
                Element p = symbols.get(params.get(i));
                if (i == n || p == null || !isInteger(p.asType())) continue;
                boolean inLeft = p.equals(variable(left.getArguments().get(i)));
                boolean inRight = p.equals(variable(right.getArguments().get(i)));
                if (inLeft && !inRight) lo = i;
                if (inRight && !inLeft) hi = i;
            }
            if (lo < 0 || hi < 0) continue;
            boolean open = strip(left.getArguments().get(hi)).toString().equals(strip(right.getArguments().get(lo)).toString());
            for (VarInfo v : m.indexed.get(node)) {
                if (!v.shape.equals("array")) continue;
                fact(v, "nodeRange", line(left), left.toString(), List.of(m.name, params.get(n).getName().toString(),
                        params.get(lo).getName().toString(), params.get(hi).getName().toString(), open ? "open" : "closed"));
            }
        }
    }

    private int parameter(MethodFacts m, Element e) {
        List<? extends VariableTree> params = m.tree.getParameters();
        for (int i = 0; i < params.size(); i++) if (e.equals(symbols.get(params.get(i)))) return i;
        return -1;
    }

    // ---- numbers used as rows of bits ----

    /** x = value or x op= value (op is null for a plain assignment). */
    private void bitUpdate(MethodFacts m, Tree statement, Element x, Tree.Kind op, ExpressionTree value) {
        if (!isBitRow(x)) return;
        int line = line(statement);
        String name = statement.toString();
        ExpressionTree v = strip(value);
        Predicate<Tree> self = t -> x.equals(symbols.get(t));
        // Moving by the lowest set bit, and the same idea for positions that start at 0.
        String way = null;
        if (op == Tree.Kind.PLUS_ASSIGNMENT && isLowbit(m, v)) way = "up";
        else if (op == Tree.Kind.MINUS_ASSIGNMENT && isLowbit(m, v)) way = "down";
        else if (op == null && v instanceof BinaryTree b && b.getKind() == Tree.Kind.PLUS && (isLowbit(m, b.getRightOperand()) || isLowbit(m, b.getLeftOperand()))) way = "up";
        else if (op == null && v instanceof BinaryTree b && b.getKind() == Tree.Kind.MINUS && isLowbit(m, b.getRightOperand())) way = "down";
        if (way != null) m.lowbits.add(new BitUse(x, line, name, List.of(x.getSimpleName().toString(), way, "1"), false));
        boolean up = op == Tree.Kind.OR_ASSIGNMENT && isNext(v, x)
                || op == null && v instanceof BinaryTree b && b.getKind() == Tree.Kind.OR && withNext(b) != null;
        boolean down = op == null && v instanceof BinaryTree b && b.getKind() == Tree.Kind.MINUS && isLiteral(b.getRightOperand(), 1)
                && strip(b.getLeftOperand()) instanceof BinaryTree and && and.getKind() == Tree.Kind.AND && withNext(and) != null;
        if (up || down) m.lowbits.add(new BitUse(x, line, name, List.of(x.getSimpleName().toString(), up ? "up" : "down", "0"), false));

        if (op != null) {
            switch (op) {
                case AND_ASSIGNMENT, OR_ASSIGNMENT, XOR_ASSIGNMENT -> {
                    m.bits.add(new BitUse(x, line, name, List.of("update", shiftedBy(v)), false));
                    if (variable(v) instanceof Element y && isBitRow(y)) m.bits.add(new BitUse(y, line, name, List.of("operand", ""), false));
                }
                case LEFT_SHIFT_ASSIGNMENT, RIGHT_SHIFT_ASSIGNMENT, UNSIGNED_RIGHT_SHIFT_ASSIGNMENT ->
                        m.bits.add(new BitUse(x, line, name, List.of("shift", ""), true));
                case MINUS_ASSIGNMENT, PLUS_ASSIGNMENT -> {
                    if (isBitwise(v) && contains(v, self)) m.bits.add(new BitUse(x, line, name, List.of("update", ""), false));
                }
                default -> { }
            }
            return;
        }
        if (v instanceof UnaryTree u && u.getKind() == Tree.Kind.BITWISE_COMPLEMENT) {
            m.bits.add(new BitUse(x, line, name, List.of("update", ""), false));
            return;
        }
        if (!(v instanceof BinaryTree b)) return;
        switch (b.getKind()) {
            case AND, OR, XOR -> {
                // (n >> i) & 1 gives one bit, and i << 1 | 1 a position.
                boolean last = isLiteral(b.getRightOperand(), 1) || isLiteral(b.getLeftOperand(), 1);
                if (last && !contains(v, self)) return;
                String by = shiftedBy(b.getRightOperand());
                m.bits.add(new BitUse(x, line, name, List.of("update", by.isEmpty() ? shiftedBy(b.getLeftOperand()) : by), false));
            }
            case LEFT_SHIFT, RIGHT_SHIFT, UNSIGNED_RIGHT_SHIFT -> {
                if (isBitwise(b.getLeftOperand())) m.bits.add(new BitUse(x, line, name, List.of("update", ""), false));
                else if (x.equals(variable(b.getLeftOperand()))) m.bits.add(new BitUse(x, line, name, List.of("shift", ""), true));
            }
            case PLUS, MINUS -> {
                ExpressionTree l = strip(b.getLeftOperand());
                ExpressionTree r = strip(b.getRightOperand());
                boolean own = isBitwise(l) && contains(l, self) || isBitwise(r) && contains(r, self);
                boolean appended = isBitwise(r) && l instanceof BinaryTree s && contains(s, self)
                        && (s.getKind() == Tree.Kind.LEFT_SHIFT || s.getKind() == Tree.Kind.MULTIPLY && (isLiteral(s.getRightOperand(), 2) || isLiteral(s.getLeftOperand(), 2)));
                if (own || appended) m.bits.add(new BitUse(x, line, name, List.of("update", ""), false));
            }
            default -> { }
        }
    }

    /** The variables on either side of &, | and ^. */
    private void bitOperands(MethodFacts m, BinaryTree t) {
        if (!isBitwise(t)) return;
        for (ExpressionTree side : List.of(t.getLeftOperand(), t.getRightOperand())) {
            ExpressionTree other = side == t.getLeftOperand() ? t.getRightOperand() : t.getLeftOperand();
            ExpressionTree s = strip(side);
            boolean one = isLiteral(other, 1);
            String by = shiftedBy(other);
            if (s instanceof BinaryTree b && (b.getKind() == Tree.Kind.RIGHT_SHIFT || b.getKind() == Tree.Kind.UNSIGNED_RIGHT_SHIFT)) {
                s = strip(b.getLeftOperand());
                by = variable(b.getRightOperand()) instanceof Element i ? i.getSimpleName().toString() : "";
                one = false;
            }
            if (!(variable(s) instanceof Element x) || !isBitRow(x)) continue;
            String role = one && t.getKind() == Tree.Kind.AND ? "lastBit" : "test";
            m.bits.add(new BitUse(x, line(t), t.toString(), List.of(role, by), one));
        }
    }

    /** i in 1 << i, else "". */
    private String shiftedBy(ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (e instanceof UnaryTree u && u.getKind() == Tree.Kind.BITWISE_COMPLEMENT) return shiftedBy(u.getExpression());
        return e instanceof BinaryTree b && b.getKind() == Tree.Kind.LEFT_SHIFT && isLiteral(b.getLeftOperand(), 1)
                && variable(b.getRightOperand()) instanceof Element i ? i.getSimpleName().toString() : "";
    }

    private static boolean isBitwise(ExpressionTree x) {
        return switch (strip(x).getKind()) {
            case AND, OR, XOR -> true;
            default -> false;
        };
    }

    private boolean isBitRow(Element x) {
        return vars.containsKey(x) && isInteger(x.asType()) && x.asType().getKind() != TypeKind.CHAR;
    }

    /** i & -i, Integer.lowestOneBit(i), or a call to a method that returns one of them. */
    private boolean isLowbit(MethodFacts m, ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (e instanceof BinaryTree b && b.getKind() == Tree.Kind.AND) return isNegated(b.getLeftOperand(), b.getRightOperand()) || isNegated(b.getRightOperand(), b.getLeftOperand());
        if (!(e instanceof MethodInvocationTree c) || !(symbols.get(c) instanceof ExecutableElement callee)) return false;
        if (callee.getSimpleName().contentEquals("lowestOneBit")) return true;
        MethodFacts body = bodies.get(callee);
        return body != null && body != m && body.tree.getBody().getStatements().size() == 1
                && body.tree.getBody().getStatements().getFirst() instanceof ReturnTree r && r.getExpression() != null && isLowbit(body, r.getExpression());
    }

    private boolean isNegated(ExpressionTree x, ExpressionTree negative) {
        return variable(x) instanceof Element e && strip(negative) instanceof UnaryTree u && u.getKind() == Tree.Kind.UNARY_MINUS && e.equals(variable(u.getExpression()));
    }

    /** x + 1 */
    private boolean isNext(ExpressionTree e, Element x) {
        return strip(e) instanceof BinaryTree b && b.getKind() == Tree.Kind.PLUS && x.equals(variable(b.getLeftOperand())) && isLiteral(b.getRightOperand(), 1);
    }

    /** The variable of i | (i + 1) or i & (i + 1). */
    private Element withNext(BinaryTree b) {
        if (variable(b.getLeftOperand()) instanceof Element x && isNext(b.getRightOperand(), x)) return x;
        return variable(b.getRightOperand()) instanceof Element y && isNext(b.getLeftOperand(), y) ? y : null;
    }

    private static boolean isMinusOne(ExpressionTree x) {
        // javac reads -1 as one literal, but - 1 in brackets or after a cast can stay an operation.
        return isLiteral(x, -1) || strip(x) instanceof UnaryTree u && u.getKind() == Tree.Kind.UNARY_MINUS && isLiteral(u.getExpression(), 1);
    }

    /** Remembers which variables index which dimension, and index arithmetic typical of heaps and halving. */
    private void recordAccess(MethodFacts m, ExpressionTree t) {
        Access a = access(m, t);
        if (a == null) return;
        VarInfo v = vars.get(a.base());
        if (v == null) return;
        for (int d = 0; d < a.index().size(); d++) {
            while (v.indexes.size() <= d) v.indexes.add(new LinkedHashSet<>());
            for (Element e : integersIn(a.index().get(d))) {
                v.indexes.get(d).add(e.getSimpleName().toString());
                if (d == 0) m.indexed.computeIfAbsent(e, k -> new LinkedHashSet<>()).add(v);
                if (d > 0 || !v.shape.equals("array")) continue;
                for (ExpressionTree def : m.defs.getOrDefault(e, List.of())) halvingOrHeap(m, v, e, def, t);
            }
            if (d == 0 && v.shape.equals("array")) halvingOrHeap(m, v, null, a.index().get(d), t);
        }
    }

    /** Methods of a text that take positions in it. */
    private static final Set<String> TEXT_POSITIONS = Set.of("charAt", "codePointAt", "substring", "subSequence",
            "setCharAt", "deleteCharAt", "delete", "insert");

    /** s.charAt(i), s.substring(i, j), sb.deleteCharAt(i): i and j are positions in the text. */
    private void textCall(MethodFacts m, MethodInvocationTree t) {
        if (!(t.getMethodSelect() instanceof MemberSelectTree select)) return;
        String name = select.getIdentifier().toString();
        if (!TEXT_POSITIONS.contains(name)) return;
        Element base = variable(select.getExpression());
        VarInfo v = base == null ? null : vars.get(base);
        if (v == null || !v.shape.equals("text")) return;
        int positions = name.equals("insert") || name.equals("setCharAt") ? 1 : 2;
        for (ExpressionTree arg : t.getArguments().subList(0, Math.min(positions, t.getArguments().size()))) {
            if (v.indexes.isEmpty()) v.indexes.add(new LinkedHashSet<>());
            Element e = position(arg);
            if (e == null) continue;
            v.indexes.getFirst().add(e.getSimpleName().toString());
            m.indexed.computeIfAbsent(e, k -> new LinkedHashSet<>()).add(v);
        }
    }

    /** The variable that is a position in i, i + 1, i++ and start + length; none in n - 1 - i or 2 * i. */
    private Element position(ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (e instanceof UnaryTree u) return variable(u.getExpression());
        if (e instanceof BinaryTree b && (b.getKind() == Tree.Kind.PLUS || b.getKind() == Tree.Kind.MINUS)) {
            if (b.getKind() == Tree.Kind.MINUS && !integersIn(b.getRightOperand()).isEmpty()) return null;
            Element left = position(b.getLeftOperand());
            return left != null || b.getKind() == Tree.Kind.MINUS ? left : position(b.getRightOperand());
        }
        Element v = variable(e);
        return v != null && isInteger(v.asType()) ? v : null;
    }

    /** for (char c : s.toCharArray()) */
    private void characterLoop(EnhancedForLoopTree t) {
        if (strip(t.getExpression()) instanceof MethodInvocationTree call && call.getMethodSelect() instanceof MemberSelectTree s
                && s.getIdentifier().contentEquals("toCharArray") && variable(s.getExpression()) instanceof Element base
                && vars.get(base) instanceof VarInfo v && v.shape.equals("text")) {
            String name = t.getVariable().getName().toString();
            fact(v, "characters", line(t), name + " : " + t.getExpression(), List.of(name));
        }
    }

    /**
     * right - left, where right is a position and left is moved along by the method: left is a position too, the start
     * of a range that ends at right. With + 1 the range includes both: a window.
     */
    private void rangeSize(MethodFacts m, BinaryTree t) {
        boolean window = t.getKind() == Tree.Kind.PLUS;
        if (window && !isLiteral(t.getRightOperand(), 1)) return;
        if (!((window ? strip(t.getLeftOperand()) : t) instanceof BinaryTree minus) || minus.getKind() != Tree.Kind.MINUS) return;
        Element last = variable(minus.getLeftOperand());
        Element first = variable(minus.getRightOperand());
        if (last == null || first == null || last.equals(first) || first.getKind() != ElementKind.LOCAL_VARIABLE || !isInteger(first.asType())) return;
        if (!m.stepped.contains(first) && m.defs.getOrDefault(first, List.of()).size() < 2) return;
        for (VarInfo v : List.copyOf(m.indexed.getOrDefault(last, Set.of()))) {
            if (!v.shape.equals("text") && !v.shape.equals("array")) continue;
            v.indexes.getFirst().add(first.getSimpleName().toString());
            if (window) fact(v, "window", line(t), t.toString(), List.of(first.getSimpleName().toString(), last.getSimpleName().toString()));
        }
    }

    private void halvingOrHeap(MethodFacts m, VarInfo v, Element index, ExpressionTree def, Tree at) {
        Set<Element> from = integersIn(def);
        boolean halves = contains(def, x -> x instanceof BinaryTree b
                && (b.getKind() == Tree.Kind.DIVIDE && isLiteral(b.getRightOperand(), 2)
                || (b.getKind() == Tree.Kind.RIGHT_SHIFT || b.getKind() == Tree.Kind.UNSIGNED_RIGHT_SHIFT) && isLiteral(b.getRightOperand(), 1)));
        boolean doubles = contains(def, x -> x instanceof BinaryTree b
                && (b.getKind() == Tree.Kind.MULTIPLY && (isLiteral(b.getLeftOperand(), 2) || isLiteral(b.getRightOperand(), 2))
                || b.getKind() == Tree.Kind.LEFT_SHIFT && isLiteral(b.getRightOperand(), 1)));
        if (halves && from.size() >= 2 && index != null) {
            for (Element e : from) v.indexes.get(0).add(e.getSimpleName().toString());
            List<String> names = new ArrayList<>(List.of(index.getSimpleName().toString()));
            from.forEach(e -> names.add(e.getSimpleName().toString()));
            fact(v, "halving", line(def), def.toString(), names);
        } else if (from.size() == 1 && (doubles || halves)) {
            fact(v, "heapIndex", line(at), def.toString(), List.of(doubles ? "child" : "parent"));
        }
    }

    /** a[i] = value */
    private void write(MethodFacts m, ExpressionTree statement, ExpressionTree target, ExpressionTree value, boolean compound, List<ExpressionTree> conds) {
        Access a = access(m, target);
        if (a == null) return;
        VarInfo v = vars.get(a.base());
        if (v == null) return;
        String text = statement.toString();
        stored(m, v, a, value, compound, conds, text, target);
        Access moved = access(m, strip(value));
        if (!compound && v.shape.equals("array") && moved != null && moved.base().equals(a.base())) {
            fact(v, "swap", line(target), text, names(a.index()));
        }
    }

    /** The rules shared by array writes, list.set and map.put. */
    private void stored(MethodFacts m, VarInfo v, Access a, ExpressionTree value, boolean compound,
                        List<ExpressionTree> conds, String text, Tree at) {
        String own = a.index().toString();
        List<Access> reads = new ArrayList<>();
        readsOf(m, value, a.base(), reads, new HashSet<>());
        childPair(m, v, a, value, reads, text, at);
        boolean earlier = reads.stream().anyMatch(r -> r.index().size() == a.index().size() && !r.index().toString().equals(own));
        boolean combines = compound || combines(m, value, new HashSet<>());
        if (!earlier && strip(value) instanceof LiteralTree) {
            // if (dp[j] && ...) dp[i] = true
            List<Access> tested = new ArrayList<>();
            for (ExpressionTree c : conds) readsOf(m, c, a.base(), tested, new HashSet<>());
            earlier = tested.stream().anyMatch(r -> r.index().size() == a.index().size() && !r.index().toString().equals(own)
                    && !integersIn(r.index().getLast()).isEmpty());
            combines = earlier;
        }
        if (earlier && combines) fact(v, "recurrence", line(at), text, names(a.index()));
        if (!m.selfCalls.isEmpty() && dependsOnSelfCall(m, value, new HashSet<>())
                && m.selfCalls.stream().noneMatch(c -> c.getArguments().stream().anyMatch(arg -> {
                    // parent[x] = find(parent[x]) follows the array; it does not store answers in it
                    Access read = access(m, arg);
                    return read != null && read.base().equals(a.base());
                }))) {
            fact(v, "memo", line(at), text, names(a.index()));
        }
    }

    private void compare(MethodFacts m, BinaryTree t) {
        for (ExpressionTree side : List.of(t.getLeftOperand(), t.getRightOperand())) {
            Access a = access(m, strip(side));
            if (a == null) continue;
            VarInfo v = vars.get(a.base());
            if (v != null && v.shape.equals("array")) fact(v, "compare", line(t), t.toString(), names(a.index()));
        }
    }

    private void collectionCall(MethodFacts m, MethodInvocationTree t) {
        if (!(t.getMethodSelect() instanceof MemberSelectTree select)) return;
        String name = select.getIdentifier().toString();
        if ((name.equals("put") || name.equals("set") || name.equals("putIfAbsent")) && t.getArguments().size() == 2) {
            Element base = variable(select.getExpression());
            VarInfo v = base == null ? null : vars.get(base);
            if (v == null) return;
            Access a = new Access(base, List.of(t.getArguments().get(0)));
            stored(m, v, a, t.getArguments().get(1), false, List.of(), clip(t.toString()), t);
        }
        // adj.get(e[0]).add(e[1]): the rows of e's source are edges.
        if ((name.equals("add") || name.equals("addLast") || name.equals("offer")) && !t.getArguments().isEmpty()) {
            Access bucket = access(m, strip(select.getExpression()));
            if (bucket == null || bucket.index().size() != 1) return;
            Element from = rowSource(m, bucket.index().getFirst());
            Element to = t.getArguments().getFirst() instanceof NewArrayTree n && n.getInitializers() != null && !n.getInitializers().isEmpty()
                    ? rowSource(m, n.getInitializers().getFirst()) : rowSource(m, t.getArguments().getFirst());
            if (from != null && from.equals(to) && vars.get(from) != null) {
                fact(vars.get(from), "edgeList", line(t), t.toString(), List.of(bucket.base().getSimpleName().toString()));
            }
        }
    }

    /** For e[0], or a local set from it, where e is a row of a 2D array: that array. */
    private Element rowSource(MethodFacts m, ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (e instanceof IdentifierTree && symbols.get(e) instanceof Element v) {
            for (ExpressionTree def : m.defs.getOrDefault(v, List.of())) {
                if (!(strip(def) instanceof IdentifierTree) && rowSource(m, def) instanceof Element s) return s;
            }
            return null;
        }
        Access a = access(m, e);
        if (a == null) return null;
        VarInfo v = vars.get(a.base());
        return v != null && (v.shape.equals("array2d") || v.shape.equals("nestedList")) && a.index().size() == 2 ? a.base() : null;
    }

    // ---- graphs: something is looked up by a node, and what is found is used as the next node ----

    /** for (int v : adj.get(u)) */
    private void neighbourLoop(MethodFacts m, EnhancedForLoopTree t) {
        Access a = lookup(m, t.getExpression());
        if (a == null || a.index().size() != 1) return;
        VarInfo g = vars.get(a.base());
        if (g == null || !Set.of("nestedList", "array2d", "map").contains(g.shape)) return;
        Element item = symbols.get(t.getVariable());
        if (item == null) return;
        // v may be the item itself, or a local read out of it: for (int[] e : adj.get(u)) { int v = e[0]; ... }
        Map<Element, String> candidates = new LinkedHashMap<>();
        candidates.put(item, "");
        m.defs.forEach((local, defs) -> {
            for (ExpressionTree def : defs) {
                if (strip(def) instanceof ArrayAccessTree at && item.equals(symbols.get(strip(at.getExpression())))) {
                    candidates.put(local, at.getIndex().toString());
                }
            }
        });
        for (Map.Entry<Element, String> c : candidates.entrySet()) {
            boolean direct = usedAsNextNode(m, c.getKey(), a.index().getFirst());
            boolean part = !direct && c.getValue().isEmpty() && partUsedAsNextNode(m, item, a.index().getFirst());
            if (!direct && !part) continue;
            List<String> names = adjacencyVars(m, a.index().getFirst(), c.getKey().getSimpleName().toString(), part ? "0" : c.getValue());
            fact(g, "adjacency", line(t), "for (" + t.getVariable().getName() + " : " + t.getExpression() + ")", names);
            return;
        }
    }

    /** The node, its neighbour, where the neighbour sits in a bucket's entries, and the collections nodes wait in. */
    private List<String> adjacencyVars(MethodFacts m, ExpressionTree u, String v, String position) {
        List<String> names = new ArrayList<>(List.of(u.toString(), v, position));
        Set<Element> waiting = new LinkedHashSet<>();
        takenFrom(m, u, waiting, new HashSet<>());
        waiting.forEach(w -> names.add(w.getSimpleName().toString()));
        return names;
    }

    private boolean partUsedAsNextNode(MethodFacts m, Element item, ExpressionTree u) {
        return contains(m.tree.getBody(), x -> x instanceof MethodInvocationTree call && isInsertOrSelf(m, call)
                && call.getArguments().stream().anyMatch(arg -> contains(arg, y -> y instanceof ArrayAccessTree at
                && item.equals(symbols.get(strip(at.getExpression()))))));
    }

    /** g[u][v] tested in a condition, where v becomes the next node. */
    private void matrixGraphRule(MethodFacts m) {
        new TreeScanner<Void, Boolean>() {
            @Override
            public Void visitClass(ClassTree t, Boolean tested) {
                return null;
            }

            @Override
            public Void visitIf(IfTree t, Boolean tested) {
                scan(t.getCondition(), true);
                scan(t.getThenStatement(), tested);
                scan(t.getElseStatement(), tested);
                return null;
            }

            @Override
            public Void visitArrayAccess(ArrayAccessTree t, Boolean tested) {
                Access a = tested ? access(m, t) : null;
                VarInfo g = a == null ? null : vars.get(a.base());
                if (g != null && g.shape.equals("array2d") && a.index().size() == 2
                        && strip(a.index().get(1)) instanceof IdentifierTree second && symbols.get(second) instanceof Element v
                        && strip(a.index().get(0)) instanceof IdentifierTree first && !v.equals(symbols.get(first))
                        && !steppedByTable(m, v) && !(symbols.get(first) instanceof Element f && steppedByTable(m, f))
                        && usedAsNextNode(m, v, first)) {
                    fact(g, "adjacency", line(t), t.toString(), adjacencyVars(m, first, second.toString(), "matrix"));
                }
                return super.visitArrayAccess(t, tested);
            }
        }.scan(m.tree.getBody(), false);
    }

    /**
     * Whether v takes u's place later: it is passed to the recursive call in u's position, it joins
     * the collection u is taken from, or both index the same per-node array.
     */
    private boolean usedAsNextNode(MethodFacts m, Element v, ExpressionTree u) {
        Element ue = symbols.get(strip(u));
        if (ue != null) {
            List<? extends VariableTree> params = m.tree.getParameters();
            for (int i = 0; i < params.size(); i++) {
                if (!ue.equals(symbols.get(params.get(i)))) continue;
                for (MethodInvocationTree call : m.selfCalls) {
                    if (i < call.getArguments().size() && v.equals(symbols.get(strip(call.getArguments().get(i))))) return markVisited(m, v, ue);
                }
            }
        }
        // u = queue.poll(); ... queue.add(v)
        Set<Element> sources = new HashSet<>();
        takenFrom(m, u, sources, new HashSet<>());
        boolean queued = contains(m.tree.getBody(), x -> x instanceof MethodInvocationTree call
                && call.getMethodSelect() instanceof MemberSelectTree s && isInsert(s.getIdentifier().toString())
                && sources.contains(variable(s.getExpression()))
                && call.getArguments().stream().anyMatch(arg -> contains(arg, y -> v.equals(symbols.get(y)))));
        if (queued) return markVisited(m, v, ue);
        // visited[u] and visited[v], dist[u] and dist[v]
        if (ue == null) return false;
        for (Map.Entry<Element, VarInfo> e : vars.entrySet()) {
            if (!e.getValue().shape.equals("array")) continue;
            boolean both = indexedBy(m, e.getKey(), ue) && indexedBy(m, e.getKey(), v);
            if (both) return markVisited(m, v, ue);
        }
        return false;
    }

    /** Notes arrays of booleans and sets that are asked about a node. Always true, for use in a return. */
    private boolean markVisited(MethodFacts m, Element v, Element u) {
        for (Map.Entry<Element, VarInfo> e : vars.entrySet()) {
            VarInfo x = e.getValue();
            boolean array = x.shape.equals("array") && x.type.startsWith("boolean") && (indexedBy(m, e.getKey(), v) || u != null && indexedBy(m, e.getKey(), u));
            boolean set = x.shape.equals("set") && contains(m.tree.getBody(), t -> t instanceof MethodInvocationTree c
                    && c.getMethodSelect() instanceof MemberSelectTree s && e.getKey().equals(variable(s.getExpression()))
                    && c.getArguments().stream().anyMatch(a -> v.equals(symbols.get(strip(a))) || u != null && u.equals(symbols.get(strip(a)))));
            if (array || set) fact(x, "visited", x.line, x.name, List.of(v.getSimpleName().toString()));
        }
        return true;
    }

    private boolean indexedBy(MethodFacts m, Element array, Element index) {
        return contains(m.tree.getBody(), x -> x instanceof ArrayAccessTree at && array.equals(symbols.get(strip(at.getExpression())))
                && index.equals(symbols.get(strip(at.getIndex()))));
    }

    /** The collections an expression's value was taken out of with poll, pop or remove. */
    private void takenFrom(MethodFacts m, ExpressionTree x, Set<Element> out, Set<Element> seen) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void p) {
                if (t.getMethodSelect() instanceof MemberSelectTree s
                        && Set.of("poll", "pop", "remove", "pollFirst", "pollLast", "removeFirst", "removeLast").contains(s.getIdentifier().toString())
                        && variable(s.getExpression()) instanceof Element e) out.add(e);
                return super.visitMethodInvocation(t, p);
            }

            @Override
            public Void visitIdentifier(IdentifierTree t, Void p) {
                Element e = symbols.get(t);
                if (e != null && seen.add(e)) {
                    for (ExpressionTree def : m.defs.getOrDefault(e, List.of())) takenFrom(m, def, out, seen);
                }
                return null;
            }
        }.scan(x, null);
    }

    private boolean isInsertOrSelf(MethodFacts m, MethodInvocationTree call) {
        return m.selfCalls.contains(call) || call.getMethodSelect() instanceof MemberSelectTree s && isInsert(s.getIdentifier().toString());
    }

    private static boolean isInsert(String name) {
        return Set.of("add", "offer", "push", "addLast", "addFirst", "offerLast", "offerFirst").contains(name);
    }

    // ---- grids: cells are reached from their neighbours ----

    private void gridRules(MethodFacts m) {
        // dfs(grid, r + 1, c): the parameters that index the grid are stepped in the recursive call.
        Map<Element, Integer> position = new HashMap<>();
        List<? extends VariableTree> params = m.tree.getParameters();
        for (int i = 0; i < params.size(); i++) if (symbols.get(params.get(i)) instanceof Element e) position.put(e, i);

        Map<Element, List<Access>> byArray = new LinkedHashMap<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitArrayAccess(ArrayAccessTree t, Void p) {
                Access a = access(m, t);
                if (a != null && a.index().size() == 2) byArray.computeIfAbsent(a.base(), k -> new ArrayList<>()).add(a);
                return super.visitArrayAccess(t, p);
            }
        }.scan(m.tree.getBody(), null);

        byArray.forEach((array, accesses) -> {
            VarInfo g = vars.get(array);
            if (g == null || !g.shape.equals("array2d")) return;
            Set<String> steps = new HashSet<>();
            for (Access a : accesses) {
                Element r = symbols.get(strip(a.index().get(0)));
                Element c = symbols.get(strip(a.index().get(1)));
                if (r != null && c != null) {
                    if (position.containsKey(r) && position.containsKey(c)) {
                        Set<String> moves = new HashSet<>();
                        for (MethodInvocationTree call : m.selfCalls) {
                            offset(m, call.getArguments(), position.get(r), r, "r", moves);
                            offset(m, call.getArguments(), position.get(c), c, "c", moves);
                        }
                        if (moves.size() >= 3 || moves.contains("r*") && moves.contains("c*")) {
                            fact(g, "neighbours", line(a.index().getFirst()),
                                    m.selfCalls.getFirst().toString(), List.of(r.getSimpleName().toString(), c.getSimpleName().toString()));
                        }
                    }
                    // int nr = r + dr[k], nc = c + dc[k]; grid[nr][nc]
                    if (steppedByTable(m, r) && steppedByTable(m, c)) {
                        fact(g, "neighbours", line(a.index().getFirst()), g.name + "[" + r.getSimpleName() + "][" + c.getSimpleName() + "]",
                                List.of(r.getSimpleName().toString(), c.getSimpleName().toString()));
                    }
                }
                sign(a.index().get(0), "r", steps);
                sign(a.index().get(1), "c", steps);
            }
            // grid[r+1][c], grid[r-1][c], ... : reads on both sides of a cell, which no table filled in order can do.
            if (steps.contains("r+") && steps.contains("r-") && steps.contains("c+") && steps.contains("c-")) {
                fact(g, "neighbours", line(accesses.getFirst().index().getFirst()), g.name + "[r±1][c±1]", List.of());
            }
        });
    }

    private void offset(MethodFacts m, List<? extends ExpressionTree> args, int at, Element own, String dim, Set<String> out) {
        if (at >= args.size()) return;
        ExpressionTree arg = strip(args.get(at));
        sign(arg, dim, out);
        boolean table = contains(arg, x -> x instanceof ArrayAccessTree) || symbols.get(arg) instanceof Element e && !e.equals(own) && steppedByTable(m, e);
        if (table) out.add(dim + "*");
    }

    private void sign(ExpressionTree index, String dim, Set<String> out) {
        if (strip(index) instanceof BinaryTree b && strip(b.getRightOperand()) instanceof LiteralTree) {
            if (b.getKind() == Tree.Kind.PLUS) out.add(dim + "+");
            if (b.getKind() == Tree.Kind.MINUS) out.add(dim + "-");
        }
    }

    /** x = something + table[...], the usual way to step in each direction. */
    private boolean steppedByTable(MethodFacts m, Element x) {
        for (ExpressionTree def : m.defs.getOrDefault(x, List.of())) {
            if (strip(def) instanceof BinaryTree b && (b.getKind() == Tree.Kind.PLUS || b.getKind() == Tree.Kind.MINUS)
                    && (contains(b.getRightOperand(), y -> y instanceof ArrayAccessTree) || contains(b.getLeftOperand(), y -> y instanceof ArrayAccessTree))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ data flow helpers

    /** Reads of {@code base} an expression depends on, directly or through locals. */
    private void readsOf(MethodFacts m, ExpressionTree x, Element base, List<Access> out, Set<Element> seen) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitArrayAccess(ArrayAccessTree t, Void p) {
                Access a = access(m, t);
                if (a != null && a.base().equals(base)) out.add(a);
                return super.visitArrayAccess(t, p);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void p) {
                Access a = access(m, t);
                if (a != null && a.base().equals(base)) out.add(a);
                return super.visitMethodInvocation(t, p);
            }

            @Override
            public Void visitIdentifier(IdentifierTree t, Void p) {
                Element e = symbols.get(t);
                if (e != null && !e.equals(base) && seen.add(e)) {
                    for (ExpressionTree def : m.defs.getOrDefault(e, List.of())) readsOf(m, def, base, out, seen);
                }
                return null;
            }
        }.scan(x, null);
    }

    /** False for a value that is only moved: a literal, a variable, one element. */
    private boolean combines(MethodFacts m, ExpressionTree x, Set<Element> seen) {
        ExpressionTree e = strip(x);
        if (e instanceof BinaryTree || e instanceof ConditionalExpressionTree || e instanceof UnaryTree) return true;
        if (e instanceof MethodInvocationTree t) return access(m, t) == null;
        Element v = symbols.get(e);
        if (v == null || !seen.add(v)) return false;
        return m.defs.getOrDefault(v, List.of()).stream().anyMatch(d -> combines(m, d, seen));
    }

    private boolean dependsOnSelfCall(MethodFacts m, ExpressionTree x, Set<Element> seen) {
        return contains(x, t -> t instanceof MethodInvocationTree c && m.selfCalls.contains(c)
                || t instanceof IdentifierTree && symbols.get(t) instanceof Element e && m.defs.containsKey(e) && seen.add(e)
                && m.defs.get(e).stream().anyMatch(d -> dependsOnSelfCall(m, d, seen)));
    }

    /** a[i][j], rows[j] where rows = a[i], list.get(i), map.get(k), map.getOrDefault(k, d); null for anything else. */
    private Access access(MethodFacts m, ExpressionTree x) {
        ExpressionTree e = strip(x);
        ExpressionTree inner;
        ExpressionTree index;
        if (e instanceof ArrayAccessTree a) {
            inner = strip(a.getExpression());
            index = a.getIndex();
        } else if (e instanceof MethodInvocationTree t && t.getMethodSelect() instanceof MemberSelectTree s && !t.getArguments().isEmpty()
                && (s.getIdentifier().contentEquals("get") || s.getIdentifier().contentEquals("getOrDefault"))) {
            inner = strip(s.getExpression());
            index = t.getArguments().getFirst();
        } else {
            return null;
        }
        Element base = variable(inner);
        if (base != null) {
            List<ExpressionTree> idx = new ArrayList<>();
            // for (int[] row : grid) row[c], or int[] row = grid[r]; row[c]: an access to grid.
            ExpressionTree rows = m.elementOf.get(base);
            List<ExpressionTree> defs = m.defs.getOrDefault(base, List.of());
            VarInfo self = vars.get(base);
            if (self != null && (self.shape.equals("array") || self.shape.equals("list"))) {
                if (rows != null && variable(strip(rows)) instanceof Element source && vars.get(source) != null) {
                    idx.add(inner);
                    idx.add(index);
                    return new Access(source, idx);
                }
                if (defs.size() == 1 && strip(defs.getFirst()) instanceof ArrayAccessTree) {
                    Access row = access(m, defs.getFirst());
                    if (row != null && row.index().size() == 1) return new Access(row.base(), List.of(row.index().getFirst(), index));
                }
            }
            return new Access(base, List.of(index));
        }
        Access outer = access(m, inner);
        if (outer == null) return null;
        List<ExpressionTree> idx = new ArrayList<>(outer.index());
        idx.add(index);
        return new Access(outer.base(), idx);
    }

    /** The bucket a loop runs over: g[u], g.get(u), g.getOrDefault(u, ...), or a local holding one of those. */
    private Access lookup(MethodFacts m, ExpressionTree x) {
        ExpressionTree e = strip(x);
        Access a = access(m, e);
        if (a != null) return a;
        Element v = symbols.get(e);
        if (v == null) return null;
        for (ExpressionTree def : m.defs.getOrDefault(v, List.of())) {
            Access d = access(m, def);
            if (d != null) return d;
        }
        return null;
    }

    /** The variable an expression names: x, this.x, obj.x; null for anything else. */
    private Element variable(ExpressionTree x) {
        ExpressionTree e = strip(x);
        if (!(e instanceof IdentifierTree) && !(e instanceof MemberSelectTree)) return null;
        return symbols.get(e) instanceof VariableElement v ? v : null;
    }

    private Set<Element> integersIn(ExpressionTree x) {
        Set<Element> out = new LinkedHashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree t, Void p) {
                if (symbols.get(t) instanceof VariableElement v && isInteger(v.asType())) out.add(v);
                return null;
            }

            @Override
            public Void visitArrayAccess(ArrayAccessTree t, Void p) {
                return null; // an index read from another array is not a pointer into this one
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void p) {
                return null;
            }
        }.scan(x, null);
        return out;
    }

    private static boolean contains(Tree root, Predicate<Tree> test) {
        boolean[] found = new boolean[1];
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void p) {
                if (t == null || found[0]) return null;
                if (test.test(t)) {
                    found[0] = true;
                    return null;
                }
                return super.scan(t, p);
            }
        }.scan(root, null);
        return found[0];
    }

    private static List<String> names(Collection<ExpressionTree> index) {
        return index.stream().map(i -> clip(i.toString())).toList();
    }

    private static void fact(VarInfo v, String kind, int line, String text, List<String> vars) {
        if (v.facts.size() < MAX_FACTS * 4 && v.facts.values().stream().filter(f -> f.kind().equals(kind)).count() < MAX_FACTS) {
            v.facts.putIfAbsent(kind + line, new Fact(kind, line, clip(text), vars.stream().map(SourceAnalyzer::clip).toList()));
        }
    }

    private static boolean isComparison(Tree.Kind k) {
        return switch (k) {
            case LESS_THAN, GREATER_THAN, LESS_THAN_EQUAL, GREATER_THAN_EQUAL, EQUAL_TO, NOT_EQUAL_TO -> true;
            default -> false;
        };
    }

    private static boolean isLiteral(ExpressionTree x, int n) {
        return strip(x) instanceof LiteralTree l && l.getValue() instanceof Number v && v.intValue() == n;
    }

    private static ExpressionTree strip(ExpressionTree x) {
        while (true) {
            if (x instanceof ParenthesizedTree p) x = p.getExpression();
            else if (x instanceof TypeCastTree c) x = c.getExpression();
            else return x;
        }
    }

    // ------------------------------------------------------------------ types and positions

    private static boolean isInteger(TypeMirror t) {
        return switch (t.getKind()) {
            case INT, LONG, SHORT, BYTE, CHAR -> true;
            case DECLARED -> Set.of("java.lang.Integer", "java.lang.Long").contains(t.toString());
            default -> false;
        };
    }

    private String shape(TypeMirror t) {
        if (t instanceof ArrayType a) {
            TypeMirror c = a.getComponentType();
            if (c instanceof ArrayType inner) return inner.getComponentType() instanceof ArrayType ? "arrayNd" : "array2d";
            return isBucket(c) ? "nestedList" : "array";
        }
        if (t.getKind().isPrimitive()) return "scalar";
        if (!(t instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement te)) return "object";
        String name = te.getQualifiedName().toString();
        switch (name) {
            case "java.lang.String", "java.lang.StringBuilder", "java.lang.StringBuffer" -> {
                return "text";
            }
            case "java.util.Stack" -> {
                return "stack";
            }
            case "java.util.PriorityQueue" -> {
                return "heap";
            }
            case "java.util.LinkedList" -> {
                return "linkedList";
            }
            case "java.util.Queue" -> {
                return "queue";
            }
            case "java.util.Deque", "java.util.ArrayDeque" -> {
                return "deque";
            }
            default -> { }
        }
        if (isInteger(t) || name.startsWith("java.lang.")) return "scalar";
        if (is(te, "java.util.Map")) return "map";
        if (is(te, "java.util.Set")) return "set";
        if (is(te, "java.util.Collection")) {
            return !d.getTypeArguments().isEmpty() && (isBucket(d.getTypeArguments().getFirst())
                    || d.getTypeArguments().getFirst() instanceof ArrayType) ? "nestedList" : "list";
        }
        for (Element member : te.getEnclosedElements()) {
            if (member.getKind() == ElementKind.FIELD && link(member.asType(), te) != null
                    && !member.getModifiers().contains(javax.lang.model.element.Modifier.STATIC)) return "node";
        }
        return "object";
    }

    private static boolean isBucket(TypeMirror t) {
        return t instanceof DeclaredType d && d.asElement() instanceof TypeElement te && is(te, "java.util.Collection");
    }

    /** Whether a class is, extends or implements the named type. */
    private static boolean is(TypeElement te, String name) {
        if (te.getQualifiedName().contentEquals(name)) return true;
        List<TypeMirror> up = new ArrayList<>(te.getInterfaces());
        if (te.getSuperclass().getKind() == TypeKind.DECLARED) up.add(te.getSuperclass());
        for (TypeMirror s : up) if (s instanceof DeclaredType d && d.asElement() instanceof TypeElement e && is(e, name)) return true;
        return false;
    }

    private static String link(TypeMirror field, TypeElement owner) {
        if (field instanceof ArrayType a) return link(a.getComponentType(), owner) == null ? null : "many";
        if (!(field instanceof DeclaredType d)) return null;
        if (d.asElement().equals(owner)) return "one";
        if (d.asElement() instanceof TypeElement te && (is(te, "java.util.Collection") || is(te, "java.util.Map"))) {
            for (TypeMirror arg : d.getTypeArguments()) if (arg instanceof DeclaredType x && x.asElement().equals(owner)) return "many";
        }
        return null;
    }

    private static String simple(TypeMirror t) {
        return t.toString().replaceAll("\\b(?:[a-z_]\\w*\\.)+", "");
    }

    private static String clip(String s) {
        String one = s.replaceAll("\\s+", " ").strip();
        return one.length() <= 120 ? one : one.substring(0, 119) + "…";
    }

    private int line(Tree t) {
        return lineAt(trees.getSourcePositions().getStartPosition(unit, t));
    }

    private int endLine(Tree t) {
        return lineAt(trees.getSourcePositions().getEndPosition(unit, t));
    }

    /** The first line of a statement that runs: a block's first statement. 0 for an empty block. */
    private int firstLine(StatementTree t) {
        if (t instanceof BlockTree b) return b.getStatements().isEmpty() ? 0 : firstLine(b.getStatements().getFirst());
        return line(t);
    }

    private int lineAt(long pos) {
        return pos < 0 ? 0 : (int) unit.getLineMap().getLineNumber(pos);
    }
}
