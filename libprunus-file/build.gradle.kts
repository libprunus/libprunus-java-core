plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    implementation(project(":libprunus-core"))
    implementation(libs.jackson.core)
    implementation(libs.commons.compress)

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.byte.buddy)
}
