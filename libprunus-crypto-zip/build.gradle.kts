plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.python-test")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-crypto"))
    implementation(project(":libprunus-core"))

    testImplementation(project(":libprunus-dependency-test"))
    testImplementation(libs.groovy.json)
    testImplementation(libs.zip4j)
    testImplementation(libs.commons.compress)
}

pitest {
    // Streams a very large entry: affordable once in test, not once per mutant.
    excludedTestClasses.add("org.libprunus.crypto.zip.EncryptedZipWriterLargeEntryIntegrationSpec")
    // Starts one Python process per case: too slow to repeat per mutant.
    excludedTestClasses.add("org.libprunus.crypto.zip.EncryptedZipWriterPythonInteropIntegrationSpec")
}
