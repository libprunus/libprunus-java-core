package org.libprunus.buildguard.wiring;

import org.gradle.api.Project;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;
import org.libprunus.buildguard.javasource.GuardCompilerPlugin;
import org.libprunus.buildguard.source.CompilerFacts;

public final class JavaCompilerInputAdapter extends CompilerInputAdapter {
    private static final String FRAGMENT = "javac.json";

    public JavaCompilerInputAdapter() {
        super(CompilerFacts.JAVA, FRAGMENT);
    }

    static void install(Project project, ModuleRuleBindings.Manifest manifest, TaskProvider<ModuleGuardHost> host) {
        var directory = project.getLayout().getProjectDirectory().getAsFile().toPath();
        for (var row :
                validatedBindings(directory, manifest, CompilerFacts.JAVA, "Invalid Java compiler input binding")) {
            var compiler = project.getTasks().named(row.task(), JavaCompile.class);
            var fragment = project.getLayout().getBuildDirectory().file(fragmentPath(row.partitionKey(), FRAGMENT));
            var toolFiles = project.files(implementationFiles(GuardCompilerPlugin.class));
            compiler.configure(task -> {
                var options = task.getOptions();
                var processors = options.getAnnotationProcessorPath();
                options.setAnnotationProcessorPath(processors == null ? toolFiles : processors.plus(toolFiles));
                // An incremental invocation cannot attest to untouched compilation units.
                options.setIncremental(false);
                options.getCompilerArgs()
                        .add("-Xplugin:" + GuardCompilerPlugin.NAME + " "
                                + directory.toUri().toASCIIString() + " "
                                + fragment.get().getAsFile().toURI().toASCIIString() + " " + task.getPath());
                task.getOutputs().file(fragment);
            });
            var sources = project.getObjects().newInstance(GuardInputFiles.class);
            sources.getFiles().from(compiler.map(JavaCompile::getSource));
            host.configure(task -> {
                task.getCompilerSources().put(row.partitionKey(), sources);
                task.getInputs().files(fragment);
                task.dependsOn(compiler);
            });
        }
    }
}
