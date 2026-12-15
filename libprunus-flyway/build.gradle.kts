import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    implementation(libs.slf4j.api)

    // The host supplies optional libraries. Class conditions keep their auto-configurations inactive when absent.
    compileOnly(platform(libs.spring.boot.bom))
    compileOnly(libs.spring.boot.autoconfigure)
    compileOnly(libs.spring.boot.flyway)
    compileOnly(libs.flyway.core)

    annotationProcessor(platform(libs.spring.boot.bom))
    annotationProcessor(libs.spring.boot.autoconfigure.processor)
    annotationProcessor(libs.spring.boot.configuration.processor)

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(platform(libs.spring.boot.bom))
    testImplementation(libs.spring.boot.flyway)
    testImplementation(libs.flyway.core)
    testImplementation(libs.h2)
    testImplementation(libs.logback.classic)
    testImplementation(libs.spring.boot.starter.test)
}

// Flyway publishes no module descriptor or automatic module name.
tasks.compileJava {
    modularity.inferModulePath.set(false)
    val dependencies = classpath
    options.compilerArgumentProviders.add(CommandLineArgumentProvider {
        listOf("--module-path", dependencies.asPath)
    })
    classpath = files()
    inputs.files(dependencies).withNormalizer(ClasspathNormalizer::class.java)
}


tasks.javadoc {
    val dependencies = sourceSets.main.get().compileClasspath
    modularity.inferModulePath.set(false)
    inputs.files(dependencies).withNormalizer(ClasspathNormalizer::class.java)
    classpath = files()
    doFirst {
        (this as Javadoc).options.modulePath(dependencies.files.toList())
    }
}
