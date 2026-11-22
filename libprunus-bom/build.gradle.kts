plugins {
    `java-platform`
    `maven-publish`
}

dependencies {
    constraints {
        api(project(":libprunus-core"))
        api(project(":libprunus-crypto"))
        api(project(":libprunus-crypto-zip"))
        api(project(":libprunus-document"))
        api(project(":libprunus-file"))
        api(project(":libprunus-flyway"))
        api(project(":libprunus-spring"))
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
