package org.libprunus.buildlogic;

import java.util.List;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.component.AdhocComponentWithVariants;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.plugins.MavenPublishPlugin;

public final class MavenJavaPublishPlugin implements Plugin<Project> {

    public static final String PUBLICATION_NAME = "mavenJava";

    private static final String JAVA_COMPONENT = "java";

    private static final String TEST_FIXTURES_PLUGIN = "java-test-fixtures";

    private static final List<String> TEST_FIXTURE_VARIANTS =
            List.of("testFixturesApiElements", "testFixturesRuntimeElements");

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(MavenPublishPlugin.class);
        var fixtures = project.getExtensions()
                .create(PublishedTestFixturesExtension.NAME, PublishedTestFixturesExtension.class);
        fixtures.getEnabled().convention(false);
        fixtures.getEnabled().finalizeValueOnRead();
        project.getPluginManager().withPlugin("java", ignored -> {
            var publishing = project.getExtensions().getByType(PublishingExtension.class);
            publishing.getPublications().register(PUBLICATION_NAME, MavenPublication.class, publication ->
                    publication.from(project.getComponents().getByName(JAVA_COMPONENT)));
        });
        project.getPluginManager().withPlugin(TEST_FIXTURES_PLUGIN, ignored -> {
            var component = (AdhocComponentWithVariants) project.getComponents().getByName(JAVA_COMPONENT);
            for (String variant : TEST_FIXTURE_VARIANTS) {
                component.withVariantsFromConfiguration(
                        project.getConfigurations().getByName(variant), details -> {
                            if (!fixtures.getEnabled().get()) {
                                details.skip();
                            }
                        });
            }
        });
    }
}
