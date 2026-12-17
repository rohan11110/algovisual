package com.dsaviz.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** The classes compiled from the submission: their superclasses and the methods each declares. */
final class UserClasses {

    private record Info(String superName, Set<String> methods) {}

    private final Map<String, Info> classes = new HashMap<>();

    static UserClasses scan(Path classesDir) throws IOException {
        UserClasses out = new UserClasses();
        try (Stream<Path> files = Files.walk(classesDir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                try (InputStream in = Files.newInputStream(p)) {
                    ClassReader r = new ClassReader(in);
                    Set<String> methods = new HashSet<>();
                    r.accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                            methods.add(name + desc);
                            return null;
                        }
                    }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    out.classes.put(r.getClassName(), new Info(r.getSuperName(), methods));
                }
            }
        }
        return out;
    }

    boolean contains(String internalName) {
        return classes.containsKey(internalName);
    }

    /**
     * The JDK class that supplies a method called on {@code owner}, or null if the submission does.
     * For class LRUCache extends LinkedHashMap, cache.put(...) runs JDK code although its owner is
     * a user class.
     */
    String jdkSupplier(String owner, String name, String desc) {
        String c = owner;
        while (c != null) {
            Info i = classes.get(c);
            if (i == null) return c;
            if (i.methods.contains(name + desc)) return null;
            c = i.superName;
        }
        return null;
    }
}
