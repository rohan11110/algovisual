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
    }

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
            public Void visitAssignment(AssignmentTree t, List<ExpressionTree> conds) {
                write(m, t, t.getVariable(), t.getExpression(), false, conds);
                return super.visitAssignment(t, conds);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree t, List<ExpressionTree> conds) {
                write(m, t, t.getVariable(), t.getExpression(), true, conds);
                return super.visitCompoundAssignment(t, conds);
            }

            @Override
            public Void visitBinary(BinaryTree t, List<ExpressionTree> conds) {
                if (isComparison(t.getKind())) compare(m, t);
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
