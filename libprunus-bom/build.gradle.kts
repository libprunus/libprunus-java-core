plugins {
    `java-platform`
    `maven-publish`
}

rootProject.allprojects.asSequence()
    .map { it.path }
    .filter { it != project.path }
    .sorted()
    .forEach { ownerPath ->
        val owner = if (ownerPath == rootProject.path) rootProject else evaluationDependsOn(ownerPath)
        if (owner.pluginManager.hasPlugin("org.libprunus.maven-java-publish")) {
            val publishing = owner.extensions.getByType(org.gradle.api.publish.PublishingExtension::class.java)
            val name = org.libprunus.buildlogic.MavenJavaPublishPlugin.PUBLICATION_NAME
            if (publishing.publications.findByName(name) is MavenPublication) {
                dependencies.constraints.add("api", dependencies.project(ownerPath))
            }
        }
    }

dependencies {
    constraints {
        api(libs.spock.core)
    }
}

publishing {
    publications {
        create<MavenPublication>("mavenBom") {
            from(components["javaPlatform"])

            // Suppress POM metadata warnings for Maven-incompatible version formats.
            suppressPomMetadataWarningsFor("apiElements")
            suppressPomMetadataWarningsFor("runtimeElements")
        }
    }
}
