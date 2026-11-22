plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-core"))

    // compileOnly on purpose: the application's Spring Boot BOM picks these versions, and an
    // auto-configuration that needs an optional library backs off through @ConditionalOnClass.
    compileOnly(platform(libs.spring.boot.bom))
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.jackson.databind)
    compileOnly(libs.spring.boot.jackson)
    compileOnly(libs.spring.boot.webmvc)
    compileOnly(libs.spring.webmvc)
    compileOnly(libs.spring.security.core)

    annotationProcessor(platform(libs.spring.boot.bom))
    annotationProcessor(libs.spring.boot.autoconfigure.processor)
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.spring.boot.jackson)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spock.spring)
    testImplementation(libs.spring.boot.starter.security)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.spring.boot.starter.validation)
}
