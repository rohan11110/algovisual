package com.dsaviz.runner;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Finds the class to launch: one declaring {@code main(String[])} or, since Java 25, an instance or
 * no-argument {@code main()}. Reads class files only; nothing is loaded or run.
 */
public final class MainClassFinder {

    private MainClassFinder() {}

    public static Optional<String> find(Path classesDir, String preferredSimpleName) throws IOException {
        List<String> candidates = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classesDir)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                try (InputStream in = Files.newInputStream(p)) {
                    ClassReader r = new ClassReader(in);
                    if (hasMain(r)) candidates.add(r.getClassName().replace('/', '.'));
                }
            }
        }
        return candidates.stream()
                .filter(c -> c.equals(preferredSimpleName) || c.endsWith("." + preferredSimpleName))
                .findFirst()
                .or(() -> candidates.stream().filter(c -> !c.contains("$")).findFirst())
                .or(() -> candidates.stream().findFirst());
    }

    private static boolean hasMain(ClassReader r) {
        boolean[] found = new boolean[1];
        r.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                boolean shape = desc.equals("([Ljava/lang/String;)V") || desc.equals("()V");
                if (name.equals("main") && shape && (access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_ABSTRACT)) == 0) {
                    found[0] = true;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }
}
