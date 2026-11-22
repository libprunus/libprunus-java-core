plugins {
    id("org.libprunus.build-logic")
    id("org.libprunus.python-test")
    id("org.libprunus.maven-java-publish")
}

dependencies {
    api(project(":libprunus-crypto"))

    testImplementation(libs.groovy.json)
    testImplementation(libs.zip4j)
}

pitest {
    // Streams a very large entry: affordable once in test, not once per mutant.
    excludedTestClasses.add("org.libprunus.crypto.zip.EncryptedZipWriterLargeEntryIntegrationSpec")
    // Starts one Python process per case: too slow to repeat per mutant.
    excludedTestClasses.add("org.libprunus.crypto.zip.EncryptedZipWriterPythonInteropIntegrationSpec")
}
