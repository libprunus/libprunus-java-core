plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    implementation(libs.jackson.core)

    testImplementation(libs.byte.buddy)
}
