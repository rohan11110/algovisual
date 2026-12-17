package com.dsaviz.runner;

import com.dsaviz.trace.CodeAnalysis;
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

    /** @param analysis null if the code did not compile or could not be analyzed */
    public record Result(boolean ok, String fileName, List<CompileError> errors, CodeAnalysis analysis) {}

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
            // The steps of task.call(), taken apart so the checked syntax tree can be read before
            // code generation rewrites it.
            JavacTask task = (JavacTask) javac.getTask(null, fm, diags, options, null, fm.getJavaFileObjects(source));
            CodeAnalysis analysis = null;
            List<CompilationUnitTree> units = new ArrayList<>();
            boolean ok;
            try {
                task.parse().forEach(units::add);
                ok = !hasErrors(diags);
                if (ok) {
                    task.analyze();
                    ok = !hasErrors(diags);
                }
                if (ok) {
                    analysis = units.isEmpty() ? null : analyze(task, units.getFirst());
                    task.generate();
                    ok = !hasErrors(diags);
                }
            } catch (IllegalStateException | StackOverflowError e) {
                // javac gave up, for example on code nested deeper than its stack allows.
                ok = false;
            }
            List<CompileError> errors = new ArrayList<>();
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
                if (d.getKind() != Diagnostic.Kind.ERROR) continue;
                errors.add(new CompileError(d.getLineNumber(), d.getColumnNumber(), d.getMessage(Locale.ROOT)));
            }
            if (!ok && errors.isEmpty()) errors.add(new CompileError(0, 0, "The compiler could not handle this program, perhaps because its code is nested too deeply."));
            return new Result(ok, source.getFileName().toString(), errors, analysis);
        }
    }

    private static boolean hasErrors(DiagnosticCollector<JavaFileObject> diags) {
        return diags.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR);
    }

    /** The program still runs if its analysis fails; the client then falls back to the memory view. */
    private static CodeAnalysis analyze(JavacTask task, CompilationUnitTree unit) {
        try {
            return SourceAnalyzer.analyze(task, unit);
        } catch (RuntimeException | StackOverflowError e) {
            return null;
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
