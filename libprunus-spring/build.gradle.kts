plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-core"))
    compileOnly(project(":libprunus-ai"))
    runtimeOnly(project(":libprunus-ai-http"))

    // compileOnly on purpose: the application's Spring Boot BOM picks these versions, and an
    // auto-configuration that needs an optional library backs off through @ConditionalOnClass.
    compileOnly(platform(libs.spring.boot.bom))
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.jackson.databind)
    compileOnly(libs.spring.boot.jackson)
    compileOnly(libs.spring.boot.webmvc)
    compileOnly(libs.spring.webmvc)
    compileOnly("jakarta.servlet:jakarta.servlet-api")
    compileOnly("commons-logging:commons-logging")
    compileOnly(libs.spring.security.core)

    annotationProcessor(platform(libs.spring.boot.bom))
    annotationProcessor(libs.spring.boot.autoconfigure.processor)
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(project(":libprunus-ai"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.actuator)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.spring.boot.jackson)
    testImplementation(libs.spring.boot.starter.webmvc)
    testImplementation(libs.spock.spring)
    testImplementation(libs.spring.boot.starter.security)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.spring.boot.starter.validation)
    testImplementation(gradleTestKit())
    testImplementation(project(":libprunus-ai-openai"))
    testImplementation(testFixtures(project(":libprunus-ai")))
    testImplementation(testFixtures(project(":libprunus-ai-openai")))
}

val modelRepository = org.libprunus.buildlogic.ConsumerRepository.stage(project, listOf(
    ":libprunus-spring", ":libprunus-ai-openai"
))
pitest {
    // The external process resolves published jars outside the mutation class loader.
    excludedTestClasses.add("org.libprunus.spring.ai.ModelPublicationIntegrationSpec")
}
sourceSets.test { java.srcDir("src/test/consumer/src/main/java") }
tasks.test {
    inputs.files(modelRepository).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/test/consumer").withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("candidateRepository", layout.buildDirectory.dir("consumer-repository").get().asFile.toURI())
    systemProperty("candidateVersion", project.version.toString())
    systemProperty("bootVersion", libs.versions.spring.boot.get())
}
