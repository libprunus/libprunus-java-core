package org.libprunus.buildlogic;

import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.publish.maven.plugins.MavenPublishPlugin;

public final class MavenJavaPublishPlugin implements Plugin<Project> {

    private static final String PUBLICATION_NAME = "mavenJava";
    private static final String JAVA_COMPONENT = "java";

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(MavenPublishPlugin.class);
        project.getPluginManager().withPlugin("java", ignored -> {
            var publishing = project.getExtensions().getByType(PublishingExtension.class);
            publishing.getPublications().register(PUBLICATION_NAME, MavenPublication.class, publication ->
                    publication.from(project.getComponents().getByName(JAVA_COMPONENT)));
        });
    }
}
