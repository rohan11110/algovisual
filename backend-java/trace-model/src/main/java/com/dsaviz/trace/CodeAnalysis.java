package com.dsaviz.trace;

import java.util.List;

/**
 * What static analysis of the source found, in terms that do not depend on the source language: the
 * shape of each variable and facts about how the code uses it. It says what the code does, never
 * which picture to draw; that decision belongs to the client, which also has the trace.
 */
public record CodeAnalysis(
        List<TypeInfo> types,
        List<MethodInfo> methods,
        List<Variable> variables,
        List<Loop> loops,
        List<Branch> branches) {

    public static final int MAX_ENTRIES = 1_000;
    public static final int MAX_PER_ENTRY = 60;
    public static final int MAX_TEXT = 400;

    public CodeAnalysis {
        types = copy(types);
        methods = copy(methods);
        variables = copy(variables);
        loops = copy(loops);
        branches = copy(branches);
    }

    /** A class declared by the program. {@code name} matches the class names in the trace. */
    public record TypeInfo(String name, int line, List<FieldInfo> fields) {
        public TypeInfo {
            fields = copy(fields);
        }
    }

    /** @param link "one" if the field refers to the declaring type itself, "many" for a collection of it, else null */
    public record FieldInfo(String name, String type, String link) {}

    /**
     * @param name       as in the trace's call events
     * @param selfCalls  how many places in the body call the method itself
     * @param callInLoop one of those places is inside a loop
     * @param mutual     the method reaches itself only through other methods
     */
    public record MethodInfo(String name, int startLine, int endLine, List<String> params, int selfCalls,
                             boolean callInLoop, boolean mutual) {
        public MethodInfo {
            params = copy(params);
        }
    }

    /**
     * @param scope   the method (locals and parameters) or class (fields) that declares it
     * @param shape   one of {@link #SHAPES}
     * @param indexes per dimension, the integer variables used to index it
     */
    public record Variable(String scope, String name, String type, String shape, int line,
                           List<List<String>> indexes, List<Fact> facts) {
        public Variable {
            indexes = copy(indexes);
            facts = copy(facts);
        }
    }

    /** @param vars the variables that play a part, in an order each kind of fact defines (see trace-format.md) */
    public record Fact(String kind, int line, String text, List<String> vars) {
        public Fact {
            vars = copy(vars);
        }
    }

    /** Lines are inclusive. {@code bodyLine} is the first line of the first statement in the body, or 0. */
    public record Loop(String kind, int startLine, int endLine, int bodyLine, String text) {}

    /** {@code elseStart} and {@code elseEnd} are 0 without an else. */
    public record Branch(int line, String text, int thenStart, int thenEnd, int elseStart, int elseEnd) {}

    public static final List<String> SHAPES = List.of("scalar", "text", "array", "array2d", "arrayNd", "list",
            "nestedList", "linkedList", "stack", "queue", "deque", "heap", "map", "set", "node", "object");

    public static final List<String> FACTS = List.of("recurrence", "memo", "neighbours", "adjacency", "edgeList",
            "visited", "heapIndex", "halving", "swap", "compare",
            "window", "characters", "parentLink", "childPair", "nodeRange", "lowbit", "bits");

    private static <T> List<T> copy(List<T> l) {
        return l == null ? List.of() : List.copyOf(l);
    }

    /** Checks the sizes and vocabulary of an analysis that came out of a sandbox. */
    public void validate() throws TraceFormatException {
        size(types.size());
        size(methods.size());
        size(variables.size());
        size(loops.size());
        size(branches.size());
        for (TypeInfo t : types) {
            text(t.name());
            few(t.fields().size());
            for (FieldInfo f : t.fields()) {
                text(f.name());
                text(f.type());
                if (f.link() != null && !f.link().equals("one") && !f.link().equals("many")) throw bad("link");
            }
        }
        for (MethodInfo m : methods) {
            text(m.name());
            texts(m.params());
        }
        for (Variable v : variables) {
            text(v.scope());
            text(v.name());
            text(v.type());
            if (!SHAPES.contains(v.shape())) throw bad("shape");
            few(v.indexes().size());
            for (List<String> dim : v.indexes()) texts(dim);
            few(v.facts().size());
            for (Fact f : v.facts()) {
                if (!FACTS.contains(f.kind())) throw bad("fact");
                text(f.text());
                texts(f.vars());
            }
        }
        for (Loop l : loops) {
            text(l.kind());
            text(l.text());
        }
        for (Branch b : branches) text(b.text());
    }

    private static void size(int n) throws TraceFormatException {
        if (n > MAX_ENTRIES) throw bad("too many entries");
    }

    private static void few(int n) throws TraceFormatException {
        if (n > MAX_PER_ENTRY) throw bad("too many entries");
    }

    private static void texts(List<String> l) throws TraceFormatException {
        few(l.size());
        for (String s : l) text(s);
    }

    private static void text(String s) throws TraceFormatException {
        if (s == null || s.length() > MAX_TEXT) throw bad("text");
    }

    private static TraceFormatException bad(String what) {
        return new TraceFormatException("invalid analysis: " + what);
    }
}
