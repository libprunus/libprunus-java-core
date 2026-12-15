package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import org.gradle.api.DefaultTask;
import org.gradle.api.Project;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.GroovyCompile;
import org.gradle.work.DisableCachingByDefault;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.text.GuardGroovyCustomizer;

public final class GroovyCompilerInputAdapter extends CompilerInputAdapter {
    private static final String FRAGMENT = "groovyc.json";

    @DisableCachingByDefault(because = "The script is a few lines written from its inputs")
    public abstract static class CompilerScript extends DefaultTask {
        @Input
        public abstract Property<String> getModuleUri();

        @Input
        public abstract Property<String> getFragmentUri();

        @Input
        public abstract Property<String> getCompilerTaskIdentity();

        @OutputFile
        public abstract RegularFileProperty getScript();

        @TaskAction
        public void write() {
            var text = "configuration.addCompilationCustomizers(new " + GuardGroovyCustomizer.class.getName() + "("
                    + literal(getModuleUri().get()) + ", "
                    + literal(getFragmentUri().get()) + ", "
                    + literal(getCompilerTaskIdentity().get()) + "))\n";
            try {
                var target = getScript().get().getAsFile().toPath();
                Files.createDirectories(target.getParent());
                Files.writeString(target, text);
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot write the Groovy compiler script", failure);
            }
        }

        private static String literal(String value) {
            return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
        }
    }

    public GroovyCompilerInputAdapter() {
        super(CompilerFacts.GROOVY, FRAGMENT);
    }

    static void install(Project project, ModuleRuleBindings.Manifest manifest, TaskProvider<ModuleGuardHost> host) {
        var directory = project.getLayout().getProjectDirectory().getAsFile().toPath();
        for (var row :
                validatedBindings(directory, manifest, CompilerFacts.GROOVY, "Invalid Groovy compiler input binding")) {
            var compiler = project.getTasks().named(row.task(), GroovyCompile.class);
            var build = project.getLayout().getBuildDirectory();
            var fragment = build.file(fragmentPath(row.partitionKey(), FRAGMENT));
            var scriptFile = build.file("build-guards/compiler-scripts/" + row.partitionKey() + "/guard.groovy");
            var script = project.getTasks()
                    .register("writeGuardCompilerScript" + capitalized(row.task()), CompilerScript.class, task -> {
                        task.getModuleUri().set(directory.toUri().toASCIIString());
                        task.getFragmentUri()
                                .set(fragment.map(
                                        file -> file.getAsFile().toURI().toASCIIString()));
                        task.getCompilerTaskIdentity().set(taskIdentity(manifest, row.task()));
                        task.getScript().set(scriptFile);
                    });
            var toolFiles = project.files(implementationFiles(GuardGroovyCustomizer.class));
            compiler.configure(task -> {
                var options = task.getGroovyOptions();
                if (options.getConfigurationScriptFile().isPresent()) {
                    throw new IllegalStateException(
                            "The Groovy compiler configuration script of " + task.getPath() + " is already in use");
                }
                options.getConfigurationScriptFile().set(script.flatMap(CompilerScript::getScript));
                // The script is evaluated in the compiler's own class loader, which sees only this classpath.
                task.setGroovyClasspath(task.getGroovyClasspath().plus(toolFiles));
                // An incremental invocation cannot attest to untouched compilation units.
                task.getOptions().setIncremental(false);
                task.getOutputs().file(fragment);
            });
            var sources = project.getObjects().newInstance(GuardInputFiles.class);
            sources.getFiles()
                    .from(compiler.map(task -> task.getSource().matching(pattern -> pattern.include("**/*.groovy"))));
            host.configure(task -> {
                task.getGroovySources().put(row.partitionKey(), sources);
                task.getInputs().files(fragment);
                task.dependsOn(compiler);
            });
        }
    }

    private static String capitalized(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
