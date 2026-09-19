plugins {
    alias(libs.plugins.libprunus.core.plugin)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.dependency.analysis)
}

dependencies {
    implementation(platform(libs.spring.boot.dependencies))
    implementation(platform(libs.libprunus.bom))
    implementation(libs.spring.boot.starter.flyway)
    // Supplies prunus.flyway.command; nothing in this project compiles against it.
    runtimeOnly(libs.libprunus.flyway)
    // DB-SPECIFIC: swap together with the two aliases in libs.versions.toml.
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)
    testImplementation(libs.spring.boot.starter.test)
}

prunus {
    // libprunus toolchain + quality gates (JaCoCo coverage, PIT mutation). Tune per
    // project, but keep them strict enough to matter — tests grow with the code.
    javaBuild {
        targetJavaVersion = 25
        instructionCoverageThreshold = 0.7
        lineCoverageThreshold = 0.7
        branchCoverageThreshold = 0.7
        spockEnabled = false
        // Nothing to mutate: the logic lives in libprunus-flyway, mutation-tested there.
        pitestEnabled = false
    }
}

dependencyAnalysis {
    structure {
        // Treat each ecosystem starter as a bundle so the analysis does not
        // advise exploding a coarse-grained starter into its transitives.
        bundle("spring") {
            includeGroup("org.springframework.boot")
            includeGroup("org.springframework")
            includeGroup("org.flywaydb")
        }
        bundle("junit") { includeGroup("org.junit.jupiter") }
    }
}
