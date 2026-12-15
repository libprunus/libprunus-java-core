package org.libprunus.buildguard.wiring;

import com.sun.source.tree.ClassTree;
import com.sun.source.util.JavacTask;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

final class PublicationJavaObjects {
    private PublicationJavaObjects() {}

    static void read(Path root, Collection<File> sources, PublicationObjectSources objects) throws IOException {
        if (sources.isEmpty()) return;
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var units = manager.getJavaFileObjectsFromFiles(sources);
            var parser = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null, units);
            for (var unit : parser.parse()) {
                String source = root.relativize(Path.of(unit.getSourceFile().toUri()))
                        .toString()
                        .replace(File.separatorChar, '/');
                String prefix = unit.getPackageName() == null ? "" : unit.getPackageName() + ".";
                for (var declaration : unit.getTypeDecls())
                    if (declaration instanceof ClassTree type) define(objects, type, source, prefix);
            }
            if (diagnostics.getDiagnostics().stream()
                    .anyMatch(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR))
                throw new IllegalStateException("Incomplete Java publication definitions");
        }
    }

    private static void define(PublicationObjectSources objects, ClassTree type, String source, String prefix) {
        String name = prefix + type.getSimpleName();
        objects.define(name, source);
        for (var member : type.getMembers())
            if (member instanceof ClassTree nested) define(objects, nested, source, name + "$");
    }
}
