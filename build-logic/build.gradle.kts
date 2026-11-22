plugins {
    `java-gradle-plugin`
}

dependencies {
    implementation(libs.cyclonedx.plugin)
    implementation(libs.errorprone.gradle.plugin)
    implementation(libs.license.report.plugin)
    implementation(libs.pitest.gradle.plugin)
    implementation(libs.spotless.plugin)
}

gradlePlugin {
    plugins {
        create("buildLogic") {
            id = "org.libprunus.build-logic"
            implementationClass = "org.libprunus.buildlogic.BuildLogicPlugin"
        }
        create("mavenJavaPublish") {
            id = "org.libprunus.maven-java-publish"
            implementationClass = "org.libprunus.buildlogic.MavenJavaPublishPlugin"
        }
        create("pythonTestEnvironment") {
            id = "org.libprunus.python-test-environment"
            implementationClass = "org.libprunus.buildlogic.PythonTestEnvironmentPlugin"
        }
        create("pythonTest") {
            id = "org.libprunus.python-test"
            implementationClass = "org.libprunus.buildlogic.PythonTestPlugin"
        }
    }
}
