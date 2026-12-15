plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-core"))
    implementation(libs.bcprov)
    testImplementation(project(":libprunus-dependency-test"))
}
