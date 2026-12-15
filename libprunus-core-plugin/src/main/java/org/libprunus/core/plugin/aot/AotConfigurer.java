package org.libprunus.core.plugin.aot;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import net.bytebuddy.build.gradle.AbstractByteBuddyTask;
import net.bytebuddy.build.gradle.Adjustment;
import net.bytebuddy.build.gradle.ByteBuddyTaskExtension;
import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.type.ArtifactTypeDefinition;
import org.gradle.api.attributes.LibraryElements;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.specs.Spec;
import org.gradle.api.tasks.ClasspathNormalizer;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.TaskCollection;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.AbstractArchiveTask;
import org.gradle.language.base.plugins.LifecycleBasePlugin;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.wiring.CheckPublicationContents;
import org.libprunus.core.plugin.aot.binding.BindingIdGenerator;
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants;
import org.libprunus.core.plugin.aot.task.AbstractAotActionTask;
import org.libprunus.core.plugin.aot.task.BindingClassSelector;
import org.libprunus.core.plugin.aot.task.GenerateAotBindingTask;
import org.libprunus.core.plugin.aot.task.GenerateLibraryWhitelistTask;
import org.libprunus.core.plugin.aot.task.ResolveLogConfigProviderConflictTask;
import org.libprunus.core.plugin.aot.task.VerifyPackagedLibraryWhitelistTask;
import org.libprunus.core.plugin.aot.task.VerifyPackagedProviderBindingTask;
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension;

public final class AotConfigurer {

    // Byte Buddy 1.18.17's ByteBuddyPlugin.JavaPluginConfigurationAction.execute
    // uses the same name for the extension and task.
    static final String MAIN_BYTE_BUDDY_TASK_NAME = "byteBuddy";
    private static final String ONLY_IF_APPLICATION_MODE = "AOT enabled in application mode";
    private static final String ONLY_IF_LIBRARY_MODE = "AOT enabled in library mode";
    private static final String ONLY_IF_AOT_ENABLED = "AOT enabled";

    private static final List<PackagingHook> PACKAGING_HOOKS = List.of(
            new PackagingHook(
                    PrunusPluginConstants.SPRING_BOOT_PLUGIN_ID,
                    "bootJar",
                    PrunusPluginConstants.VERIFY_BOOT_JAR_PROVIDER_BINDING_TASK),
            new PackagingHook(
                    "com.gradleup.shadow", "shadowJar", PrunusPluginConstants.VERIFY_SHADOW_JAR_PROVIDER_BINDING_TASK));

    private final Project project;
    private final AotExtension aot;
    private final JavaBuildExtension javaBuild;
    private final Provider<String> mainBindingIdProvider;
    private final Provider<Boolean> enabledInLibraryMode;
    private final Spec<Task> applicationModeOnlyIf;
    private final Spec<Task> libraryModeOnlyIf;
    private final Spec<Task> enabledOnlyIf;
    private final Path projectDirPath;
    private final FileCollection emptyFiles;

    public AotConfigurer(Project project, AotExtension aot, JavaBuildExtension javaBuild) {
        this.project = project;
        this.aot = aot;
        this.javaBuild = javaBuild;
        this.projectDirPath = project.getProjectDir().toPath();
        this.emptyFiles = project.files();
        this.mainBindingIdProvider = project.provider(() -> new BindingIdGenerator()
                .generate(
                        resolveCoordinate(project.getGroup()),
                        resolveCoordinate(project.getName()),
                        resolveCoordinate(project.getVersion()),
                        project.getPath(),
                        SourceSet.MAIN_SOURCE_SET_NAME));
        Provider<Boolean> enabledInApplicationMode = aot.getEnabledInApplicationMode();
        Provider<Boolean> enabledInLibraryMode = aot.getEnabledInLibraryMode();
        Provider<Boolean> enabled = aot.getEnabled();
        this.enabledInLibraryMode = enabledInLibraryMode;
        this.applicationModeOnlyIf = task -> enabledInApplicationMode.getOrElse(false);
        this.libraryModeOnlyIf = task -> enabledInLibraryMode.getOrElse(false);
        this.enabledOnlyIf = task -> enabled.getOrElse(false);
    }

    public void apply() {
        project.afterEvaluate(unused -> {
            if (aot.getEnabled().getOrElse(false)) {
                wireAotPipeline();
            }
        });
        project.afterEvaluate(unused -> validateAotConfiguration());
    }

    private void wireAotPipeline() {
        configureByteBuddy();
        project.afterEvaluate(AotSnapshot::bind);

        SourceSet mainSourceSet = getMainSourceSet();
        FileCollection runtimeArtifacts = AotRuntimeArtifacts.select(project, mainSourceSet);
        TaskProvider<ResolveLogConfigProviderConflictTask> resolveLogConfigProviderConflictTask =
                registerResolveLogConfigProviderConflictTask(runtimeArtifacts);
        TaskProvider<GenerateAotBindingTask> generateAotBindingTask =
                registerGenerateAotBindingTask(mainSourceSet, runtimeArtifacts);
        bindLogConfigProviderConflictTaskLifecycle(resolveLogConfigProviderConflictTask);
        bindPackagingTaskLifecycle(resolveLogConfigProviderConflictTask, generateAotBindingTask);
        registerPackagingVerificationTasks(resolveLogConfigProviderConflictTask, generateAotBindingTask);
        registerGenerateLibraryWhitelistTask();
        registerLibraryJarVerifyTask();

        resolveLogConfigProviderConflictTask.configure(
                task -> task.onlyIf(ONLY_IF_APPLICATION_MODE, applicationModeOnlyIf));
        generateAotBindingTask.configure(task -> {
            if (aot.getEnabledInApplicationMode().getOrElse(false)) {
                task.dependsOn(resolveLogConfigProviderConflictTask);
            }
            task.onlyIf(ONLY_IF_APPLICATION_MODE, applicationModeOnlyIf);
        });
        project.getTasks()
                .named(PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK)
                .configure(task -> task.onlyIf(ONLY_IF_LIBRARY_MODE, libraryModeOnlyIf));
    }

    private void validateAotConfiguration() {
        if (!aot.getEnabled().getOrElse(false)) {
            return;
        }
        if (aot.getLogRegistryClass().getOrElse("").isBlank()) {
            throw new GradleException("prunus.aot.logRegistryClass must be set when prunus.aot.enabled is true. "
                    + "Either set logRegistryClass to a fully-qualified @LogRegistry class name, "
                    + "or leave enabled at its default (false) to disable AOT entirely.");
        }
    }

    void configureByteBuddy() {
        project.getPluginManager().apply("net.bytebuddy.byte-buddy-gradle-plugin");

        SourceSet mainSourceSet = getMainSourceSet();
        registerByteBuddyForMain(mainSourceSet);
        bindByteBuddyTaskDependencies(mainSourceSet);
    }

    private void registerByteBuddyForMain(SourceSet mainSourceSet) {
        project.getTasks()
                .named(mainSourceSet.getClassesTaskName())
                .configure(classesTask -> classesTask.dependsOn(mainByteBuddyTasks()));

        // JavaBasePlugin declares classesDirs as built by compileJava, but byte-buddy rewrites that directory:
        // tasks reading classesDirs without going through classes (dependency-analysis) would fail validation.
        if (mainSourceSet.getOutput().getClassesDirs() instanceof ConfigurableFileCollection classesDirs) {
            classesDirs.builtBy(mainByteBuddyTasks());
        } else {
            throw new GradleException(
                    "Cannot declare the byteBuddy task as producer of " + mainSourceSet.getName() + " classesDirs");
        }

        Object extension = project.getExtensions().findByName(MAIN_BYTE_BUDDY_TASK_NAME);
        if (!(extension instanceof ByteBuddyTaskExtension byteBuddyExtension)) {
            throw new GradleException("The '" + MAIN_BYTE_BUDDY_TASK_NAME + "' extension is missing or is not a "
                    + "ByteBuddyTaskExtension, which byte-buddy registers only on Gradle 6 and newer. "
                    + "AOT would weave nothing.");
        }
        byteBuddyExtension.setAdjustment(Adjustment.NONE);
        // Byte Buddy snapshots the resolver onto the task but shares each transformation object.
        byteBuddyExtension.setIncrementalResolver(new RegistryAwareIncrementalResolver(aot.getLogRegistryClass()));
        Provider<String> moduleBindingClass = generatedApplicationBindingClass();
        byteBuddyExtension.transformation(transformation -> {
            transformation.setPlugin(AotClassFileDispatcher.class);
            transformation
                    .getArguments()
                    .add(new ProviderPluginArgument(0, aot.getLogRegistryClass().orElse("")));
            transformation.getArguments().add(new ProviderPluginArgument(3, moduleBindingClass));
        });
        mainByteBuddyTasks()
                .configureEach(task -> task.getInputs()
                        .property(PrunusPluginConstants.AOT_INPUT_MODULE_BINDING_CLASS, moduleBindingClass));
    }

    private Provider<String> generatedApplicationBindingClass() {
        Provider<String> bindingClass = mainBindingIdProvider.zip(
                providerBindingClass().orElse(""), BindingClassSelector::generatedBindingClass);
        Provider<String> noBinding = project.getProviders().provider(() -> "");
        return aot.getEnabledInApplicationMode()
                .orElse(false)
                .flatMap(applicationMode -> applicationMode ? bindingClass : noBinding);
    }

    private void bindByteBuddyTaskDependencies(SourceSet mainSourceSet) {
        mainByteBuddyTasks().configureEach(task -> bindSingleByteBuddyTask(task, mainSourceSet));
    }

    // byte-buddy 1.18.12+ creates no task for a source set without Java sources: every reference goes through
    // this collection, since a by-name dependsOn fails the build while an empty collection contributes nothing.
    private TaskCollection<AbstractByteBuddyTask> mainByteBuddyTasks() {
        return project.getTasks()
                .withType(AbstractByteBuddyTask.class)
                .matching(task -> MAIN_BYTE_BUDDY_TASK_NAME.equals(task.getName()));
    }

    private void bindSingleByteBuddyTask(AbstractByteBuddyTask task, SourceSet sourceSet) {
        FileCollection actualRuntimeClasspath = resolveRuntimeClasspath(sourceSet);
        Provider<String> classesOutputDirPath = sourceSet
                .getJava()
                .getDestinationDirectory()
                .map(dir -> portableRelativePath(projectDirPath, dir.getAsFile().toPath()));

        registerByteBuddyTaskInputs(task, aot.getLogRegistryClass(), classesOutputDirPath, actualRuntimeClasspath);
        task.onlyIf(ONLY_IF_AOT_ENABLED, enabledOnlyIf);
    }

    private FileCollection resolveRuntimeClasspath(SourceSet sourceSet) {
        FileCollection applicationClasspath =
                project.getConfigurations().getByName(sourceSet.getRuntimeClasspathConfigurationName());
        FileCollection applicationClasspathWithoutProjectOutputs = applicationClasspath.minus(sourceSet.getOutput());
        return project.files(aot.getMode()
                .map(mode -> mode == AotMode.APPLICATION ? applicationClasspathWithoutProjectOutputs : emptyFiles));
    }

    private void registerByteBuddyTaskInputs(
            AbstractByteBuddyTask task,
            Provider<String> registryClass,
            Provider<String> classesOutputDirPath,
            FileCollection actualRuntimeClasspath) {
        task.getInputs().property(PrunusPluginConstants.AOT_INPUT_REGISTRY_CLASS, registryClass);
        task.getInputs().property(PrunusPluginConstants.AOT_INPUT_CLASSES_OUTPUT_DIR, classesOutputDirPath);
        task.getInputs()
                .files(actualRuntimeClasspath)
                .withPropertyName(PrunusPluginConstants.AOT_INPUT_RUNTIME_CLASSPATH)
                .withNormalizer(ClasspathNormalizer.class);
    }

    private static String portableRelativePath(Path projectDirPath, Path target) {
        String relativePath = projectDirPath.relativize(target).toString();
        return File.separatorChar == '/' ? relativePath : relativePath.replace('\\', '/');
    }

    private <T extends AbstractAotActionTask> void bindCommonAotProperties(T task) {
        task.onlyIf(ONLY_IF_AOT_ENABLED, enabledOnlyIf);
        task.getRegistryClass().set(aot.getLogRegistryClass());
        task.getTargetCompatibility().set(javaBuild.getTargetJavaVersion().map(String::valueOf));
    }

    private Provider<String> providerBindingClass() {
        return project.getProviders().gradleProperty(PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY);
    }

    private void registerGenerateLibraryWhitelistTask() {
        SourceSet mainSourceSet = getMainSourceSet();
        FileCollection safeClasspath = mainSourceSet.getCompileClasspath();

        var generateWhitelistTask = project.getTasks()
                .register(
                        PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK,
                        GenerateLibraryWhitelistTask.class,
                        task -> {
                            bindCommonAotProperties(task);
                            task.dependsOn(mainByteBuddyTasks());
                            task.getRuntimeClasspath().from(safeClasspath);
                            task.getMainClassesDirs().from(AotSnapshot.compilerOutput(project, mainSourceSet));
                            task.getOutputDirectory()
                                    .set(project.getLayout()
                                            .getBuildDirectory()
                                            .dir(PrunusPluginConstants.GENERATED_LIBRARY_WHITELIST_DIR));
                        });

        Provider<Directory> whitelistOutput =
                generateWhitelistTask.flatMap(GenerateLibraryWhitelistTask::getOutputDirectory);
        project.getTasks()
                .named(mainSourceSet.getJarTaskName(), AbstractArchiveTask.class)
                .configure(jar -> jar.from(whitelistOutput));
        project.getConfigurations()
                .named(JavaPlugin.RUNTIME_ELEMENTS_CONFIGURATION_NAME)
                .configure(runtimeElements -> runtimeElements
                        .getOutgoing()
                        .getVariants()
                        .named(LibraryElements.RESOURCES)
                        .configure(resources -> {
                            if (enabledInLibraryMode.getOrElse(false)) {
                                resources.artifact(whitelistOutput, artifact -> {
                                    artifact.setName("aot-whitelist");
                                    artifact.setType(ArtifactTypeDefinition.JVM_RESOURCES_DIRECTORY);
                                });
                            }
                        }));
    }

    private TaskProvider<GenerateAotBindingTask> registerGenerateAotBindingTask(
            SourceSet mainSourceSet, FileCollection runtimeArtifacts) {
        Provider<String> generatedBindingClass = generatedApplicationBindingClass();
        FileCollection noRuntimeArtifacts = emptyFiles;
        // The callable lets Gradle visit the selected collection's producer tasks.
        Provider<FileCollection> bindingClasspath = project.getProviders()
                .provider(() -> generatedBindingClass.get().isEmpty() ? noRuntimeArtifacts : runtimeArtifacts);

        var generateAotBindingTask = project.getTasks()
                .register(
                        PrunusPluginConstants.GENERATE_AOT_BINDING_TASK,
                        GenerateAotBindingTask.class,
                        providerBindingClass());
        generateAotBindingTask.configure(task -> {
            bindCommonAotProperties(task);
            task.dependsOn(mainByteBuddyTasks());
            task.getRuntimeClasspath().from(bindingClasspath);
            task.getMainClassesDirs().from(AotSnapshot.compilerOutput(project, mainSourceSet));
            task.getBindingId().set(mainBindingIdProvider);
            task.getOutputDirectory()
                    .set(project.getLayout().getBuildDirectory().dir(PrunusPluginConstants.GENERATED_AOT_BINDING_DIR));
        });

        Provider<Directory> bindingOutput = generateAotBindingTask.flatMap(GenerateAotBindingTask::getOutputDirectory);
        Provider<List<Directory>> noOutput = project.getProviders().provider(List::of);
        Provider<Object> modeOutput = aot.getEnabledInApplicationMode()
                .orElse(false)
                .flatMap(applicationMode -> applicationMode ? bindingOutput : noOutput);
        mainSourceSet.getOutput().dir(modeOutput);
        project.getTasks()
                .named(mainSourceSet.getClassesTaskName())
                .configure(classesTask -> classesTask.dependsOn(generateAotBindingTask));
        return generateAotBindingTask;
    }

    private TaskProvider<ResolveLogConfigProviderConflictTask> registerResolveLogConfigProviderConflictTask(
            FileCollection runtimeArtifacts) {
        var resolveTask = project.getTasks()
                .register(
                        PrunusPluginConstants.RESOLVE_LOG_CONFIG_PROVIDER_CONFLICT_TASK,
                        ResolveLogConfigProviderConflictTask.class,
                        providerBindingClass());
        resolveTask.configure(task -> {
            task.getRuntimeClasspath().from(runtimeArtifacts);
            task.getBindingId().set(mainBindingIdProvider);
            task.onlyIf(ONLY_IF_AOT_ENABLED, enabledOnlyIf);
        });
        return resolveTask;
    }

    private void bindLogConfigProviderConflictTaskLifecycle(
            TaskProvider<ResolveLogConfigProviderConflictTask> taskProvider) {
        project.getTasks().named("check").configure(task -> task.dependsOn(taskProvider));
        project.getPluginManager()
                .withPlugin(
                        PrunusPluginConstants.APPLICATION_PLUGIN_ID,
                        plugin -> project.getTasks().named("run").configure(task -> task.dependsOn(taskProvider)));
        project.getPluginManager()
                .withPlugin(
                        PrunusPluginConstants.SPRING_BOOT_PLUGIN_ID,
                        plugin -> project.getTasks().named("bootRun").configure(task -> task.dependsOn(taskProvider)));
    }

    private void bindPackagingTaskLifecycle(
            TaskProvider<ResolveLogConfigProviderConflictTask> resolveLogConfigProviderConflictTask,
            TaskProvider<GenerateAotBindingTask> generateAotBindingTask) {
        bindArchiveTaskToLifecycle(
                getMainSourceSet().getJarTaskName(), resolveLogConfigProviderConflictTask, generateAotBindingTask);
        for (PackagingHook hook : PACKAGING_HOOKS) {
            project.getPluginManager()
                    .withPlugin(
                            hook.pluginId(),
                            plugin -> bindArchiveTaskToLifecycle(
                                    hook.archiveTaskName(),
                                    resolveLogConfigProviderConflictTask,
                                    generateAotBindingTask));
        }
    }

    private void bindArchiveTaskToLifecycle(
            String archiveTaskName,
            TaskProvider<ResolveLogConfigProviderConflictTask> resolveLogConfigProviderConflictTask,
            TaskProvider<GenerateAotBindingTask> generateAotBindingTask) {
        project.getTasks().named(archiveTaskName).configure(task -> {
            task.dependsOn(resolveLogConfigProviderConflictTask);
            task.dependsOn(generateAotBindingTask);
        });
    }

    private void registerPackagingVerificationTasks(
            TaskProvider<ResolveLogConfigProviderConflictTask> resolveLogConfigProviderConflictTask,
            TaskProvider<GenerateAotBindingTask> generateAotBindingTask) {
        if (PACKAGING_HOOKS.stream()
                .noneMatch(hook -> project.getPluginManager().hasPlugin(hook.pluginId()))) {
            registerJarVerifyTask(
                    new PackagingHook(
                            PrunusPluginConstants.APPLICATION_PLUGIN_ID,
                            getMainSourceSet().getJarTaskName(),
                            PrunusPluginConstants.VERIFY_JAR_PROVIDER_BINDING_TASK),
                    resolveLogConfigProviderConflictTask,
                    generateAotBindingTask);
        }
        for (PackagingHook hook : PACKAGING_HOOKS) {
            registerJarVerifyTask(hook, resolveLogConfigProviderConflictTask, generateAotBindingTask);
        }
    }

    private void registerJarVerifyTask(
            PackagingHook hook,
            TaskProvider<ResolveLogConfigProviderConflictTask> resolveLogConfigProviderConflictTask,
            TaskProvider<GenerateAotBindingTask> generateAotBindingTask) {
        project.getPluginManager().withPlugin(hook.pluginId(), appliedPlugin -> {
            TaskProvider<VerifyPackagedProviderBindingTask> verifyTask = project.getTasks()
                    .register(hook.verifyTaskName(), VerifyPackagedProviderBindingTask.class, providerBindingClass());
            verifyTask.configure(task -> {
                task.dependsOn(resolveLogConfigProviderConflictTask);
                task.dependsOn(generateAotBindingTask);
                task.getBindingId().set(mainBindingIdProvider);
                task.getRuntimeClasspath()
                        .from(resolveLogConfigProviderConflictTask.map(
                                ResolveLogConfigProviderConflictTask::getRuntimeClasspath));
                task.getArchiveFile()
                        .set(project.getTasks()
                                .named(hook.archiveTaskName(), AbstractArchiveTask.class)
                                .flatMap(AbstractArchiveTask::getArchiveFile));
            });
            verifyTask.configure(task -> task.onlyIf(ONLY_IF_APPLICATION_MODE, applicationModeOnlyIf));
            project.getTasks().named("check").configure(checkTask -> checkTask.dependsOn(verifyTask));
            project.getTasks()
                    .withType(CheckPublicationContents.class)
                    .configureEach(task -> task.dependsOn(verifyTask));
        });
    }

    private void registerLibraryJarVerifyTask() {
        var tasks = project.getTasks();
        var archive = tasks.named(getMainSourceSet().getJarTaskName(), AbstractArchiveTask.class)
                .flatMap(AbstractArchiveTask::getArchiveFile);
        var verifyTask = tasks.register(
                PrunusPluginConstants.VERIFY_PACKAGED_LIBRARY_WHITELIST_TASK,
                VerifyPackagedLibraryWhitelistTask.class,
                task -> {
                    task.getArchiveFile().set(archive);
                    task.getGeneratedWhitelist()
                            .set(tasks.named(
                                            PrunusPluginConstants.GENERATE_LIBRARY_WHITELIST_TASK,
                                            GenerateLibraryWhitelistTask.class)
                                    .flatMap(generator -> generator
                                            .getOutputDirectory()
                                            .file(PrunusPluginConstants.WHITELIST_RESOURCE_PATH)));
                    task.getRuntimeClasspath().from(mainSafeRuntimeClasspath(getMainSourceSet()));
                    task.onlyIf(ONLY_IF_LIBRARY_MODE, libraryModeOnlyIf);
                });
        Provider<Boolean> libraryMode = enabledInLibraryMode;
        Callable<?> libraryVerification = () -> libraryMode.getOrElse(false) ? verifyTask : List.of();
        tasks.named(LifecycleBasePlugin.CHECK_TASK_NAME).configure(check -> check.dependsOn(libraryVerification));
        tasks.withType(CheckPublicationContents.class).configureEach(task -> task.dependsOn(libraryVerification));
    }

    private FileCollection mainSafeRuntimeClasspath(SourceSet mainSourceSet) {
        FileCollection runtimeClasspath =
                project.getConfigurations().getByName(mainSourceSet.getRuntimeClasspathConfigurationName());
        return runtimeClasspath.minus(mainSourceSet.getOutput());
    }

    private JavaPluginExtension getJavaExtension() {
        return project.getExtensions().getByType(JavaPluginExtension.class);
    }

    private SourceSet getMainSourceSet() {
        return getJavaExtension().getSourceSets().getByName(SourceSet.MAIN_SOURCE_SET_NAME);
    }

    private static @Nullable String resolveCoordinate(Object value) {
        if (value instanceof Provider<?> provider) {
            value = provider.getOrNull();
        }
        if (value == null) {
            return null;
        }
        return value.toString();
    }

    private record PackagingHook(String pluginId, String archiveTaskName, String verifyTaskName) {}
}
