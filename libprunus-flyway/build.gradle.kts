plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    implementation(libs.slf4j.api)

    // compileOnly on purpose: the application's Spring Boot BOM picks these versions, and each
    // auto-configuration backs off through @ConditionalOnClass when the library is absent.
    compileOnly(platform(libs.spring.boot.bom))
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.spring.boot.flyway)
    compileOnly(libs.flyway.core)

    annotationProcessor(platform(libs.spring.boot.bom))
    annotationProcessor(libs.spring.boot.autoconfigure.processor)
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(libs.spring.boot.flyway)
    testImplementation(libs.flyway.core)
    testImplementation(libs.h2)
    testImplementation(libs.logback.classic)
    testImplementation(libs.spring.boot.starter.test)
}
