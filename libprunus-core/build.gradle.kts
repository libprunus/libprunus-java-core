plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(libs.slf4j.api)
    testRuntimeOnly(libs.logback.classic)
}
