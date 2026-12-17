package com.dsaviz.agent;

import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * Runtime half of the agent. Instrumented user code calls these static methods.
 *
 * <p>Rules: objects are identified with an {@link IdentityHashMap}; user {@code hashCode},
 * {@code equals} and {@code toString} are never called; only JDK collections are iterated and user
 * objects are read field by field. Events are written as they happen. Only the thread that ran
 * {@code premain} (the main thread) is recorded; programs are assumed single-threaded.
 */
public final class Probe {

    /** Set by instrumented code after calls into JDK code that may change arrays or collections. */
    public static boolean dirty;

    static final int LIMIT_EXIT_CODE = 86;
    private static final int MAX_SHOWN = 1_000;
    private static final int TRACK_MAX_LENGTH = 10_000;
    private static final long SHADOW_BUDGET = 1_000_000;
    private static final int MAX_STRING = 10_000;
    /** Array reads reported between two other events; a tight one-line loop can make thousands. */
    private static final int MAX_READS = 64;

    private static final Object LOCK = new Object();
    private static volatile Thread owner;
    private static boolean disabled = true;
    private static boolean busy;
    private static AgentConfig cfg;
    private static TraceWriter out;
    private static OutputCapture capture;
    private static long seq;

    // methods, registered while classes are transformed
    private static final List<String> METHOD_NAMES = new ArrayList<>();
    private static final List<String[]> METHOD_PARAMS = new ArrayList<>();
    private static final Set<String> HAS_CLINIT = new HashSet<>();
    private static final Set<String> CLINIT_STARTED = new HashSet<>();

    // call stack
    private static int[] frameMethod = new int[64];
    private static int[] frameIds = new int[64];
    private static int depth;
    private static int nextFrame;
    private static int lastLineFrame = -1;
    private static int lastLine = -1;
    private static long lineSteps;

    // heap
    private static final IdentityHashMap<Object, Integer> IDS = new IdentityHashMap<>();
    private static final ArrayDeque<Object> PENDING = new ArrayDeque<>();
    private static final IdentityHashMap<Object, Tracked> TRACKED = new IdentityHashMap<>();
    private static final List<Tracked> TRACKED_ORDER = new ArrayList<>();
    private static long shadowElements;
    private static final StringBuilder READS = new StringBuilder();
    private static int readCount;
    private static Object lastReadArray;
    private static int lastReadIndex;
    private static final Map<Class<?>, Boolean> READABLE = new HashMap<>();
    private static final IdentityHashMap<Throwable, Boolean> REPORTED = new IdentityHashMap<>();
    private static final Map<Class<?>, Field[]> INSTANCE_FIELDS = new HashMap<>();
    private static final Map<String, Field> FIELD_CACHE = new HashMap<>();

    private enum TrackKind { ARRAY, COLLECTION, TEXT }

    private static final class Tracked {
        final Object obj;
        final int id;
        final TrackKind kind;
        Object shadow;

        Tracked(Object obj, int id, TrackKind kind, Object shadow) {
            this.obj = obj;
            this.id = id;
            this.kind = kind;
            this.shadow = shadow;
        }
    }

    private Probe() {}

    // ------------------------------------------------------------------ setup

    static void init(AgentConfig config) throws IOException {
        synchronized (LOCK) {
            cfg = config;
            out = new TraceWriter(config.traceFile);
            capture = new OutputCapture(System.out, config.maxOutput);
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            Runtime.getRuntime().addShutdownHook(new Thread(Probe::finish, "dsaviz-finish"));
            owner = Thread.currentThread();
            disabled = false;
        }
    }

    public static int registerMethod(String name, String[] params) {
        synchronized (LOCK) {
            METHOD_NAMES.add(name);
            METHOD_PARAMS.add(params);
            if (name.endsWith(".<clinit>")) HAS_CLINIT.add(name.substring(0, name.length() - 9));
            return METHOD_NAMES.size() - 1;
        }
    }

    // ------------------------------------------------------------------ probes

    public static void enter(int mid, Object self, Object[] args) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                String name = METHOD_NAMES.get(mid);
                if (name.endsWith(".<clinit>")) CLINIT_STARTED.add(name.substring(0, name.length() - 9));
                if (depth >= cfg.maxDepth) halt("depth");
                if (depth == frameMethod.length) {
                    frameMethod = Arrays.copyOf(frameMethod, depth * 2);
                    frameIds = Arrays.copyOf(frameIds, depth * 2);
                }
                frameMethod[depth] = mid;
                frameIds[depth] = ++nextFrame;
                depth++;
                lastLineFrame = -1;

                StringBuilder b = new StringBuilder(96);
                frameField(b, nextFrame);
                b.append(",\"method\":");
                str(b, name);
                b.append(",\"depth\":").append(depth);
                if (args != null) {
                    String[] params = METHOD_PARAMS.get(mid);
                    b.append(",\"args\":{");
                    for (int i = 0; i < args.length; i++) {
                        if (i > 0) b.append(',');
                        str(b, i < params.length ? params[i] : "arg" + i);
                        b.append(':');
                        encode(b, args[i]);
                    }
                    b.append('}');
                }
                if (self != null) {
                    b.append(",\"this\":");
                    encode(b, self);
                }
                emit("call", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    public static void line(int line, int mid) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                heal(mid);
                if (++lineSteps > cfg.maxSteps) halt("steps");
                if (!onTop(mid)) return;
                int frame = frameIds[depth - 1];
                // Consecutive line-table entries for the same line in the same frame are one step.
                if (frame == lastLineFrame && line == lastLine) return;
                lastLineFrame = frame;
                lastLine = line;
                StringBuilder b = new StringBuilder(48);
                frameField(b, frame);
                b.append(",\"line\":").append(line);
                emit("line", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    public static void local(Object value, String name, int mid) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                heal(mid);
                if (!onTop(mid)) return;
                StringBuilder b = new StringBuilder(64);
                frameField(b, frameIds[depth - 1]);
                b.append(",\"name\":");
                str(b, name);
                b.append(",\"value\":");
                encode(b, value);
                emit("local", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    public static void ctorReady(Object self, int mid) {
        local(self, "this", mid);
    }

    public static void ret(Object value, int mid) {
        exit(mid, value, false, null);
    }

    public static void retVoid(int mid) {
        exit(mid, null, false, null);
    }

    public static void thrown(Throwable t, int mid) {
        exit(mid, null, true, t);
    }

    private static void exit(int mid, Object value, boolean threw, Throwable t) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                heal(mid);
                if (!onTop(mid)) return;
                if (threw) report(t);
                popFrame(threw, value);
                if (depth == 0) settle(); // main (or a static initialiser) finished
            } catch (Throwable e) {
                fail(e);
            } finally {
                busy = false;
            }
        }
    }

    public static void caught(Throwable t, int mid) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                report(t); // before heal: a frame left open by a pre-super() throw is where it came from
                heal(mid);
            } catch (Throwable e) {
                fail(e);
            } finally {
                busy = false;
            }
        }
    }

    public static void field(Object obj, Object value, String ownerClass, String name) {
        if (obj == null || Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                Field f = findField(obj.getClass(), ownerClass, name);
                if (f == null) return;
                Object old = f.get(obj);
                StringBuilder b = new StringBuilder(96);
                idField(b, obj);
                b.append(",\"class\":");
                str(b, ownerClass);
                b.append(",\"field\":");
                str(b, name);
                b.append(",\"old\":");
                encode(b, old);
                b.append(",\"value\":");
                encode(b, value);
                emit("fieldWrite", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    public static void staticField(Object value, String ownerClass, String name) {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                Class<?> c = Class.forName(ownerClass, false, ClassLoader.getSystemClassLoader());
                Field f = findField(c, null, name);
                if (f == null) return;
                // Reading a static field initialises its class. If that class's static initialiser
                // has not started yet, its fields still hold default values, so report those
                // instead of running user code from inside a probe.
                Object old = HAS_CLINIT.contains(ownerClass) && !CLINIT_STARTED.contains(ownerClass)
                        ? defaultValue(f.getType())
                        : f.get(null);
                StringBuilder b = new StringBuilder(96);
                b.append(",\"class\":");
                str(b, ownerClass);
                b.append(",\"field\":");
                str(b, name);
                b.append(",\"old\":");
                encode(b, old);
                b.append(",\"value\":");
                encode(b, value);
                emit("staticWrite", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    public static void arrayStore(Object arr, int index, Object value) {
        if (arr == null || Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                if (dirty) rescan();
                int len = Array.getLength(arr);
                if (index < 0 || index >= len) return; // the store itself will throw
                Class<?> comp = arr.getClass().getComponentType();
                Object v = value;
                if (comp == boolean.class) {
                    v = (((Integer) value) & 1) != 0;
                } else if (comp == byte.class) {
                    v = (byte) (int) (Integer) value;
                } else if (!comp.isPrimitive() && value != null && !comp.isInstance(value)) {
                    return; // ArrayStoreException follows
                }
                Object old = Array.get(arr, index);
                StringBuilder b = new StringBuilder(64);
                idField(b, arr);
                b.append(",\"index\":").append(index).append(",\"old\":");
                encode(b, old);
                b.append(",\"value\":");
                encode(b, v);
                emit("arrayWrite", b);
                Tracked t = TRACKED.get(arr);
                if (t != null) Array.set(t.shadow, index, v);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    /**
     * An array element is about to be read. Reads are collected and written as one event before the
     * next change. Reading a row of a 2D array only leads to the element, so it is left out.
     */
    public static void arrayLoad(Object arr, int index) {
        if (arr == null || Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy || readCount >= MAX_READS || arr == lastReadArray && index == lastReadIndex) return;
            busy = true;
            try {
                if (index < 0 || index >= Array.getLength(arr) || arr.getClass().getComponentType().isArray()) return;
                if (readCount++ > 0) READS.append(',');
                READS.append("[\"o").append(idOf(arr)).append("\",").append(index).append(']');
                lastReadArray = arr;
                lastReadIndex = index;
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    /** A collection method returned. Its effect on the contents is a separate event, written first. */
    public static void operation(Object result, Object target, Object[] args, String name) {
        if (target == null || Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                dirty = true;
                rescan();
                if (!isContainer(target)) return;
                StringBuilder b = new StringBuilder(96);
                idField(b, target);
                b.append(",\"method\":");
                str(b, name);
                b.append(",\"args\":[");
                for (int i = 0; i < args.length; i++) {
                    if (i > 0) b.append(',');
                    encode(b, args[i]);
                }
                b.append("],\"result\":");
                encode(b, result);
                emit("op", b);
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    // ------------------------------------------------------------------ frames

    /**
     * Makes the frame of method {@code mid} the top frame. Frames above it were left without an
     * exit event (an exception thrown before a constructor's super call is not covered by the
     * exit handler), so they are closed as having thrown.
     */
    private static void heal(int mid) {
        if (depth == 0 || frameMethod[depth - 1] == mid) return;
        int k = depth - 1;
        while (k >= 0 && frameMethod[k] != mid) k--;
        if (k < 0) return;
        while (depth - 1 > k) popFrame(true, null);
    }

    /** False when this method's entry was not recorded, e.g. it ran inside a probe. */
    private static boolean onTop(int mid) {
        return depth > 0 && frameMethod[depth - 1] == mid;
    }

    private static void popFrame(boolean threw, Object value) {
        StringBuilder b = new StringBuilder(48);
        frameField(b, frameIds[depth - 1]);
        if (threw) {
            b.append(",\"threw\":true");
        } else {
            b.append(",\"value\":");
            encode(b, value);
        }
        emit("return", b);
        depth--;
        lastLineFrame = -1;
    }

    private static void report(Throwable t) {
        if (t == null || REPORTED.containsKey(t) || depth == 0) return;
        if (REPORTED.size() < 10_000) REPORTED.put(t, Boolean.TRUE);
        StringBuilder b = new StringBuilder(96);
        frameField(b, frameIds[depth - 1]);
        b.append(",\"class\":");
        str(b, t.getClass().getName());
        b.append(",\"message\":");
        String msg = safeMessage(t);
        if (msg == null) b.append("null"); else str(b, cap(msg));
        emit("exception", b);
    }

    /** Calls getMessage only if the JDK implements it, so no user code runs. */
    private static String safeMessage(Throwable t) {
        try {
            Method m = t.getClass().getMethod("getMessage");
            if (m.getDeclaringClass().getClassLoader() == null) return t.getMessage();
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // fall through
        }
        return null;
    }

    // ------------------------------------------------------------------ heap

    private static int idOf(Object o) {
        Integer id = IDS.get(o);
        if (id == null) {
            if (IDS.size() >= cfg.maxObjects) halt("objects");
            id = IDS.size() + 1;
            IDS.put(o, id);
            PENDING.add(o);
        }
        return id;
    }

    /** Writes a "new" event for every object that was given an id but not yet described. */
    private static void flushPending() {
        Object o;
        while ((o = PENDING.poll()) != null) {
            describe(o, IDS.get(o));
        }
    }

    private static void describe(Object o, int id) {
        StringBuilder b = new StringBuilder(128);
        b.append(",\"id\":\"o").append(id).append('"');
        Class<?> c = o.getClass();
        boolean jdk = c.getClassLoader() == null;
        if (c.isArray()) {
            int len = Array.getLength(o);
            b.append(",\"kind\":\"array\",\"class\":");
            str(b, c.getTypeName());
            b.append(",\"length\":").append(len).append(",\"values\":[");
            int shown = Math.min(len, MAX_SHOWN);
            for (int i = 0; i < shown; i++) {
                if (i > 0) b.append(',');
                encode(b, Array.get(o, i));
            }
            b.append(']');
            if (shown < len) b.append(",\"truncated\":true");
            if (len <= TRACK_MAX_LENGTH && shadowElements + len <= SHADOW_BUDGET) {
                Object copy = Array.newInstance(c.getComponentType(), len);
                System.arraycopy(o, 0, copy, 0, len);
                shadowElements += len;
                track(o, id, TrackKind.ARRAY, copy);
            }
        } else if (isContainer(o)) {
            int size = o instanceof Collection<?> col ? col.size() : ((Map<?, ?>) o).size();
            b.append(",\"kind\":\"").append(collectionKind(o)).append("\",\"class\":");
            str(b, c.getName());
            b.append(",\"size\":").append(size);
            String contents = contents(o);
            b.append(o instanceof Map<?, ?> ? ",\"entries\":" : ",\"values\":").append(contents);
            if (size > MAX_SHOWN) b.append(",\"truncated\":true");
            if (!jdk && instanceFields(c).length > 0) {
                b.append(",\"fields\":");
                fields(b, o, c);
            }
            track(o, id, TrackKind.COLLECTION, contents);
        } else if (o instanceof StringBuilder || o instanceof StringBuffer) {
            String text = cap(o.toString());
            b.append(",\"kind\":\"text\",\"class\":");
            str(b, c.getName());
            b.append(",\"value\":");
            str(b, text);
            track(o, id, TrackKind.TEXT, text);
        } else if (c.isHidden() || c.isSynthetic()) {
            String name = c.getName();
            int cut = name.indexOf("$$Lambda");
            b.append(",\"kind\":\"lambda\",\"class\":");
            str(b, cut > 0 ? name.substring(0, cut) + "$$Lambda" : name);
        } else if (!jdk) {
            b.append(",\"kind\":\"object\",\"class\":");
            str(b, c.getTypeName());
            b.append(",\"fields\":");
            fields(b, o, c);
        } else {
            b.append(",\"kind\":\"opaque\",\"class\":");
            str(b, c.getTypeName());
        }
        writeEvent("new", b);
    }

    private static void fields(StringBuilder b, Object o, Class<?> c) {
        b.append('{');
        boolean first = true;
        for (Field f : instanceFields(c)) {
            if (!first) b.append(',');
            first = false;
            str(b, f.getName());
            b.append(':');
            try {
                encode(b, f.get(o));
            } catch (IllegalAccessException e) {
                b.append("null");
            }
        }
        b.append('}');
    }

    /**
     * A collection or map whose contents can be read without running user code: a JDK one, or a
     * user class that extends a concrete java.util class and keeps its way of listing contents
     * (class LRUCache extends LinkedHashMap).
     */
    private static boolean isContainer(Object o) {
        if (!(o instanceof Collection<?>) && !(o instanceof Map<?, ?>)) return false;
        Class<?> c = o.getClass();
        if (c.getClassLoader() == null) return true;
        return READABLE.computeIfAbsent(c, k -> {
            while (k.getClassLoader() != null) {
                for (String name : List.of("iterator", "toArray", "size", "entrySet")) {
                    try {
                        k.getDeclaredMethod(name);
                        return false;
                    } catch (NoSuchMethodException expected) {
                        // inherited
                    }
                }
                k = k.getSuperclass();
            }
            return k.getPackageName().equals("java.util") && !Modifier.isAbstract(k.getModifiers());
        });
    }

    private static void track(Object o, int id, TrackKind kind, Object shadow) {
        Tracked t = new Tracked(o, id, kind, shadow);
        TRACKED.put(o, t);
        TRACKED_ORDER.add(t);
    }

    private static String collectionKind(Object o) {
        if (o instanceof Map<?, ?>) return "map";
        if (o instanceof List<?>) return "list";
        if (o instanceof Deque<?>) return "deque";
        if (o instanceof Queue<?>) return "queue";
        if (o instanceof Set<?>) return "set";
        return "collection";
    }

    /** JSON array of a JDK collection's elements, or of [key, value] pairs for a map. */
    private static String contents(Object o) {
        StringBuilder b = new StringBuilder(64).append('[');
        int n = 0;
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (n == MAX_SHOWN) break;
                if (n++ > 0) b.append(',');
                b.append('[');
                encode(b, e.getKey());
                b.append(',');
                encode(b, e.getValue());
                b.append(']');
            }
        } else {
            for (Object e : ((Collection<?>) o).toArray()) {
                if (n == MAX_SHOWN) break;
                if (n++ > 0) b.append(',');
                encode(b, e);
            }
        }
        return b.append(']').toString();
    }

    /**
     * Rechecks tracked arrays, collections and string builders after calls into JDK code, which
     * the probes cannot see into (Arrays.sort, System.arraycopy, list.add, map.put, ...).
     */
    private static void rescan() {
        dirty = false;
        for (int i = 0; i < TRACKED_ORDER.size(); i++) {
            Tracked t = TRACKED_ORDER.get(i);
            switch (t.kind) {
                case ARRAY -> diffArray(t);
                case TEXT -> {
                    String now = cap(t.obj.toString());
                    if (!now.equals(t.shadow)) {
                        StringBuilder b = new StringBuilder(64);
                        b.append(",\"id\":\"o").append(t.id).append("\",\"old\":");
                        str(b, (String) t.shadow);
                        b.append(",\"value\":");
                        str(b, now);
                        t.shadow = now;
                        emit("textChange", b);
                    }
                }
                case COLLECTION -> {
                    String now = contents(t.obj);
                    if (!now.equals(t.shadow)) {
                        StringBuilder b = new StringBuilder(64 + now.length() * 2);
                        b.append(",\"id\":\"o").append(t.id).append("\",\"old\":").append((String) t.shadow)
                                .append(",\"value\":").append(now);
                        t.shadow = now;
                        emit("collectionChange", b);
                    }
                }
            }
        }
    }

    private static void diffArray(Tracked t) {
        Object a = t.obj;
        Object s = t.shadow;
        if (sameContents(a, s)) return;
        boolean primitive = a.getClass().getComponentType().isPrimitive();
        int len = Array.getLength(a);
        for (int i = 0; i < len; i++) {
            Object now = Array.get(a, i);
            Object was = Array.get(s, i);
            boolean same = primitive ? now.equals(was) : now == was;
            if (!same) {
                StringBuilder b = new StringBuilder(64);
                b.append(",\"id\":\"o").append(t.id).append("\",\"index\":").append(i).append(",\"old\":");
                encode(b, was);
                b.append(",\"value\":");
                encode(b, now);
                Array.set(s, i, now);
                emit("arrayWrite", b);
            }
        }
    }

    private static boolean sameContents(Object a, Object s) {
        return switch (a) {
            case int[] x -> Arrays.equals(x, (int[]) s);
            case long[] x -> Arrays.equals(x, (long[]) s);
            case double[] x -> Arrays.equals(x, (double[]) s);
            case float[] x -> Arrays.equals(x, (float[]) s);
            case char[] x -> Arrays.equals(x, (char[]) s);
            case byte[] x -> Arrays.equals(x, (byte[]) s);
            case short[] x -> Arrays.equals(x, (short[]) s);
            case boolean[] x -> Arrays.equals(x, (boolean[]) s);
            default -> {
                Object[] x = (Object[]) a;
                Object[] y = (Object[]) s;
                for (int i = 0; i < x.length; i++) {
                    if (x[i] != y[i]) yield false; // identity: never call user equals
                }
                yield true;
            }
        };
    }

    /** Instance fields of user classes, superclass fields first. JDK superclasses are not read. */
    private static Field[] instanceFields(Class<?> c) {
        Field[] cached = INSTANCE_FIELDS.get(c);
        if (cached != null) return cached;
        List<Class<?>> chain = new ArrayList<>();
        for (Class<?> k = c; k != null && k.getClassLoader() != null; k = k.getSuperclass()) chain.add(0, k);
        List<Field> fields = new ArrayList<>();
        for (Class<?> k : chain) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    fields.add(f);
                } catch (RuntimeException ignored) {
                    // not readable; leave it out
                }
            }
        }
        Field[] result = fields.toArray(new Field[0]);
        INSTANCE_FIELDS.put(c, result);
        return result;
    }

    /** Finds field {@code name} declared in class {@code ownerClass} (or anywhere up the chain if null). */
    private static Field findField(Class<?> start, String ownerClass, String name) {
        String key = (ownerClass == null ? start.getName() : ownerClass) + "#" + name;
        Field f = FIELD_CACHE.get(key);
        if (f != null) return f;
        for (Class<?> k = start; k != null; k = k.getSuperclass()) {
            if (ownerClass != null && !k.getName().equals(ownerClass)) continue;
            try {
                f = k.getDeclaredField(name);
                f.setAccessible(true);
                FIELD_CACHE.put(key, f);
                return f;
            } catch (NoSuchFieldException e) {
                if (ownerClass != null) return null;
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private static Object defaultValue(Class<?> t) {
        if (!t.isPrimitive()) return null;
        if (t == boolean.class) return Boolean.FALSE;
        if (t == char.class) return '\0';
        if (t == long.class) return 0L;
        if (t == float.class) return 0f;
        if (t == double.class) return 0d;
        if (t == byte.class) return (byte) 0;
        if (t == short.class) return (short) 0;
        return 0;
    }

    // ------------------------------------------------------------------ encoding

    /**
     * Encodes one value. Primitives and boxed values are written inline; long, NaN and infinite
     * values are tagged strings because JSON and JavaScript numbers cannot hold them exactly.
     * Strings are inline (they are immutable). Every other object is a reference.
     */
    private static void encode(StringBuilder b, Object v) {
        if (v == null) {
            b.append("null");
        } else if (v instanceof Integer || v instanceof Short || v instanceof Byte || v instanceof Boolean) {
            b.append(v);
        } else if (v instanceof Character ch) {
            b.append("{\"char\":");
            str(b, String.valueOf(ch.charValue()));
            b.append('}');
        } else if (v instanceof Long l) {
            b.append("{\"long\":\"").append(l.longValue()).append("\"}");
        } else if (v instanceof Double d) {
            if (Double.isFinite(d)) b.append(d.doubleValue());
            else b.append("{\"double\":\"").append(d.doubleValue()).append("\"}");
        } else if (v instanceof Float f) {
            if (Float.isFinite(f)) b.append(f.floatValue());
            else b.append("{\"float\":\"").append(f.floatValue()).append("\"}");
        } else if (v instanceof String s) {
            str(b, cap(s));
        } else if (v instanceof Enum<?> e) {
            b.append("{\"enum\":");
            str(b, e.getDeclaringClass().getTypeName());
            b.append(",\"name\":");
            str(b, e.name());
            b.append('}');
        } else {
            b.append("{\"ref\":\"o").append(idOf(v)).append("\"}");
        }
    }

    private static String cap(String s) {
        return s.length() <= MAX_STRING ? s : s.substring(0, MAX_STRING);
    }

    static void str(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20 || Character.isSurrogate(c) || c == ' ' || c == ' ') {
                        b.append(String.format("\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        b.append('"');
    }

    private static void frameField(StringBuilder b, int frame) {
        b.append(",\"frame\":\"f").append(frame).append('"');
    }

    private static void idField(StringBuilder b, Object o) {
        b.append(",\"id\":\"o").append(idOf(o)).append('"');
    }

    // ------------------------------------------------------------------ writing

    /** Writes pending output, then descriptions of newly seen objects, then the event itself. */
    private static void emit(String type, CharSequence body) {
        flushOutput();
        flushPending();
        flushReads();
        writeEvent(type, body);
    }

    private static void writeEvent(String type, CharSequence body) {
        StringBuilder line = new StringBuilder(40 + body.length());
        line.append("{\"seq\":").append(++seq).append(",\"type\":\"").append(type).append('"').append(body).append('}');
        if (out.bytes() + line.length() > cfg.maxBytes) halt("traceSize");
        out.writeLine(line);
    }

    private static void flushReads() {
        if (readCount == 0) return;
        String reads = READS.toString();
        READS.setLength(0);
        readCount = 0;
        lastReadArray = null;
        writeEvent("reads", ",\"cells\":[" + reads + "]");
    }

    private static void flushOutput() {
        String text = capture.drain();
        if (text != null) {
            StringBuilder b = new StringBuilder(text.length() + 16).append(",\"text\":");
            str(b, text);
            writeEvent("output", b);
        }
    }

    /** Ends the run at a limit: records what is pending, marks the trace, and stops the JVM. */
    private static void halt(String reason) {
        disabled = true;
        String text = capture.drain();
        if (text != null) {
            StringBuilder b = new StringBuilder();
            str(b, text);
            out.writeLine("{\"seq\":" + (++seq) + ",\"type\":\"output\",\"text\":" + b + "}");
        }
        out.writeLine("{\"marker\":\"limit\",\"limit\":\"" + reason + "\"}");
        out.close();
        capture.real().flush();
        System.err.flush();
        Runtime.getRuntime().halt(LIMIT_EXIT_CODE);
    }

    /** A probe failed. Stop recording; the program itself keeps running. */
    private static void fail(Throwable t) {
        disabled = true;
        writeAgentError("probe failed: " + t);
        out.close();
    }

    static void agentError(String message) {
        synchronized (LOCK) {
            writeAgentError(message);
        }
    }

    private static void writeAgentError(String message) {
        if (out == null) return;
        StringBuilder b = new StringBuilder("{\"marker\":\"agentError\",\"message\":");
        str(b, message.length() > 400 ? message.substring(0, 400) : message);
        out.writeLine(b.append('}'));
    }

    /**
     * Called by instrumented code just before System.exit, Runtime.exit or Runtime.halt. Records
     * everything pending without relying on the shutdown hook, which needs a new thread and so
     * cannot run when the process limit is exhausted.
     */
    public static void beforeExit() {
        if (Thread.currentThread() != owner) return;
        synchronized (LOCK) {
            if (disabled || busy) return;
            busy = true;
            try {
                settle();
            } catch (Throwable t) {
                fail(t);
            } finally {
                busy = false;
            }
        }
    }

    /** Records pending changes and output and pushes everything to disk. */
    private static void settle() {
        if (dirty) rescan();
        flushOutput();
        flushPending();
        flushReads();
        out.flush();
    }

    /** Shutdown hook (backup): System.exit from JDK code, uncaught exception, or SIGTERM from the runner. */
    private static void finish() {
        synchronized (LOCK) {
            if (disabled) return;
            disabled = true;
            try {
                if (dirty) rescan();
                flushOutput();
                flushPending();
                flushReads();
            } catch (Throwable t) {
                writeAgentError("finish failed: " + t);
            }
            out.close();
            capture.real().flush();
        }
    }
}
