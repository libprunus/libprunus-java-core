import org.gradle.api.publish.PublishingExtension

subprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            publications.withType<MavenPublication>().configureEach {
                pom {
                    licenses {
                        license {
                            name = "The Apache License, Version 2.0"
                            url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                        }
                    }
                }
            }
        }
    }
}

dependencyAnalysis {
    structure {
        bundle("spring") {
            includeGroup("org.springframework.boot")
            includeGroup("org.springframework")
        }
    }
}
