package com.dsaviz.runner;

import com.dsaviz.trace.RunResult.CompileError;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Compiles a single source file with javac, keeping debug tables (-g) so the agent can name local
 * variables, and with annotation processors off (-proc:none) so compiling never runs submitted code.
 */
public final class SourceCompiler {

    private static final int MAX_ERRORS = 50;

    public record Result(boolean ok, String fileName, List<CompileError> errors) {}

    public Result compile(String code, Path srcDir, Path classesDir) throws IOException {
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) throw new IllegalStateException("no Java compiler: run the runner on a JDK, not a JRE");
        Files.createDirectories(srcDir);
        Files.createDirectories(classesDir);

        String typeName = publicTypeName(javac, code);
        Path source = srcDir.resolve(typeName + ".java");
        Files.writeString(source, code, StandardCharsets.UTF_8);

        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = javac.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8)) {
            List<String> options = List.of(
                    "-g", "-proc:none", "-implicit:none",
                    "--release", Integer.toString(Runtime.version().feature()),
                    "-encoding", "UTF-8",
                    "-Xmaxerrs", Integer.toString(MAX_ERRORS),
                    "-nowarn", "-Xlint:none",
                    "-d", classesDir.toString());
            boolean ok = javac.getTask(null, fm, diags, options, null, fm.getJavaFileObjects(source)).call();
            List<CompileError> errors = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                errors.add(new CompileError(d.getLineNumber(), d.getColumnNumber(), d.getMessage(Locale.ROOT)));
            }
            if (!ok && errors.isEmpty()) errors.add(new CompileError(0, 0, "compilation failed"));
            return new Result(ok, source.getFileName().toString(), errors);
        }
    }

    /**
     * The file must be named after its public top-level type. Parsing (not regex) finds it; a
     * file with none, including a compact source file with a bare main method, becomes Main.java.
     */
    static String publicTypeName(JavaCompiler javac, String code) {
        JavaFileObject src = new SimpleJavaFileObject(URI.create("string:///Main.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
        try {
            JavacTask task = (JavacTask) javac.getTask(null, null, d -> { }, List.of("-proc:none"), null, List.of(src));
            for (CompilationUnitTree cu : task.parse()) {
                for (Tree t : cu.getTypeDecls()) {
                    if (t instanceof ClassTree ct && ct.getModifiers().getFlags().contains(Modifier.PUBLIC)
                            && !ct.getSimpleName().isEmpty()) {
                        return ct.getSimpleName().toString();
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // fall back to Main; the real compile reports the errors
        }
        return "Main";
    }
}
