plugins {
    id("org.libprunus.build-logic")
    `maven-publish`
}

dependencies {
    implementation(libs.slf4j.api)

    compileOnly(platform(libs.spring.boot.bom))
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.spring.boot.flyway)
    compileOnly(libs.flyway.core)

    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(libs.spring.boot.flyway)
    testImplementation(libs.flyway.core)
    testImplementation(libs.h2)
    testImplementation(libs.logback.classic)
    testImplementation(libs.spring.boot.starter.test)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
