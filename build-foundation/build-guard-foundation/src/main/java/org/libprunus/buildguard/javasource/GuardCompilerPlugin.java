package org.libprunus.buildguard.javasource;

import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.CompilerFragment;

public final class GuardCompilerPlugin implements Plugin {
    public static final String NAME = "LibprunusCompilerFacts";

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public void init(JavacTask compilation, String... arguments) {
        if (arguments.length != 3) {
            throw new IllegalArgumentException("Expected module directory, fragment and task identity");
        }
        var directory = Path.of(URI.create(arguments[0]));
        var fragment = Path.of(URI.create(arguments[1]));
        String task = arguments[2];
        var sources = new TreeMap<String, List<CompilerFacts>>();
        JavaSourceFacts.observe(
                compilation,
                directory,
                (file, facts) -> sources.computeIfAbsent(file, ignored -> new ArrayList<>())
                        .add(facts));
        compilation.addTaskListener(new TaskListener() {
            @Override
            public void finished(TaskEvent event) {
                if (event.getKind() == TaskEvent.Kind.PARSE) {
                    var file = Path.of(event.getSourceFile().toUri());
                    if (!file.startsWith(directory)) {
                        throw new IllegalArgumentException("Compiler source outside the enrolled module");
                    }
                    sources.computeIfAbsent(
                            directory.relativize(file).toString().replace(java.io.File.separatorChar, '/'),
                            ignored -> new ArrayList<>());
                }
                if (event.getKind() == TaskEvent.Kind.COMPILATION) {
                    var merged = new TreeMap<String, CompilerFacts>();
                    sources.forEach((name, parts) -> merged.put(name, CompilerFacts.merge(parts)));
                    GuardReportJson.write(fragment, new CompilerFragment(CompilerFacts.JAVA.schemaId(), task, merged));
                }
            }
        });
    }
}
