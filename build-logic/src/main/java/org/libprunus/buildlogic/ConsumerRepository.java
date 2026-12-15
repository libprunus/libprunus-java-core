package org.libprunus.buildlogic;

import info.solidsoft.gradle.pitest.PitestPluginExtension;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ProjectDependency;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.tasks.GenerateMavenPom;
import org.gradle.api.publish.tasks.GenerateModuleMetadata;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.testing.Test;

public final class ConsumerRepository {
    private static final String LOGGING_PROVIDER_PROPERTY = "slf4j.provider";
    private static final String TEST_FIXTURES_CLASSIFIER = "test-fixtures";
    private static final String LOGBACK_PROVIDER = "ch.qos.logback.classic.spi.LogbackServiceProvider";

    private ConsumerRepository() {}

    public static TaskProvider<Sync> stage(Project consumer, List<String> modulePaths) {
        // TestKit adds Gradle's logging provider to the application test classpath.
        consumer.getTasks().named(JavaPlugin.TEST_TASK_NAME, Test.class)
                .configure(test -> test.systemProperty(LOGGING_PROVIDER_PROPERTY, LOGBACK_PROVIDER));
        consumer.getExtensions().getByType(PitestPluginExtension.class)
                .getJvmArgs().add("-D" + LOGGING_PROVIDER_PROPERTY + "=" + LOGBACK_PROVIDER);
        var destination = consumer.getLayout().getBuildDirectory().dir("consumer-repository");
        var stage = consumer.getTasks().register("stageConsumerRepository", Sync.class, task -> task.into(destination));
        stage.configure(task -> {
            var pending = new ArrayDeque<>(modulePaths);
            var staged = new HashSet<String>();
            while (!pending.isEmpty()) {
                var path = pending.remove();
                if (staged.add(path)) {
                    var producer = consumer.project(path);
                    var publications = producer.getExtensions().getByType(PublishingExtension.class)
                            .getPublications().withType(MavenPublication.class);
                    if (publications.size() != 1) {
                        throw new IllegalStateException("Expected one Maven publication for " + path);
                    }
                    addPublication(task, producer, publications.iterator().next());
                    var runtime = producer.getConfigurations().findByName(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME);
                    if (runtime != null) {
                        runtime.getAllDependencies().withType(ProjectDependency.class)
                                .forEach(dependency -> pending.add(dependency.getPath()));
                    }
                }
            }
        });
        return stage;
    }

    private static void addPublication(Sync stage, Project producer, MavenPublication publication) {
        var directory = publication.getGroupId().replace('.', '/') + "/" + publication.getArtifactId() + "/"
                + publication.getVersion();
        var name = publication.getArtifactId() + "-" + publication.getVersion();
        var tasks = producer.getTasks();
        String publicationName = publication.getName();
        String suffix = Character.toUpperCase(publicationName.charAt(0)) + publicationName.substring(1) + "Publication";
        var pom = tasks.named("generatePomFileFor" + suffix, GenerateMavenPom.class);
        var metadata = tasks.named("generateMetadataFileFor" + suffix, GenerateModuleMetadata.class);
        stage.dependsOn(pom, metadata);
        stage.into(directory, files -> {
            files.from(pom.map(GenerateMavenPom::getDestination), copy -> copy.rename(ignored -> name + ".pom"));
            files.from(metadata.flatMap(GenerateModuleMetadata::getOutputFile),
                    copy -> copy.rename(ignored -> name + ".module"));
            for (var artifact : publication.getArtifacts()) {
                if (artifact.getClassifier() == null || TEST_FIXTURES_CLASSIFIER.equals(artifact.getClassifier())) {
                    stage.dependsOn(artifact.getBuildDependencies());
                    files.from(artifact.getFile());
                }
            }
        });
    }
}
