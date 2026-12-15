package org.libprunus.buildguard.text;

import groovy.transform.CompilationUnitAware;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.classgen.GeneratorContext;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.customizers.CompilationCustomizer;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.CompilerFragment;

public final class GuardGroovyCustomizer extends CompilationCustomizer implements CompilationUnitAware {
    private final Path module;
    private final Path fragment;
    private final String task;
    private final TreeMap<String, List<CompilerFacts>> sources = new TreeMap<>();
    private boolean written;

    public GuardGroovyCustomizer(String moduleUri, String fragmentUri, String task) {
        super(CompilePhase.INSTRUCTION_SELECTION);
        this.module = Path.of(URI.create(moduleUri));
        this.fragment = Path.of(URI.create(fragmentUri));
        this.task = task;
    }

    @Override
    public void setCompilationUnit(CompilationUnit unit) {
        GroovySourceFacts.observe(
                unit,
                module,
                (file, facts) -> sources.computeIfAbsent(file, ignored -> new ArrayList<>())
                        .add(facts));
        // Every source has reported by the first class-generation call: phases run to completion in turn.
        unit.addPhaseOperation((CompilationUnit.ISourceUnitOperation) ignored -> write(), Phases.CLASS_GENERATION);
    }

    @Override
    public void call(SourceUnit source, GeneratorContext context, ClassNode classNode) {}

    private void write() {
        if (written) {
            return;
        }
        written = true;
        var merged = new TreeMap<String, CompilerFacts>();
        sources.forEach((name, parts) -> merged.put(name, CompilerFacts.merge(parts)));
        GuardReportJson.write(fragment, new CompilerFragment(CompilerFacts.GROOVY.schemaId(), task, merged));
    }
}
