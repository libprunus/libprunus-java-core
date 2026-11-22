package org.libprunus.buildlogic;

import org.gradle.api.attributes.Attribute;

public final class PythonEnvironment {

    public static final String PROJECT_PATH = ":python-test-environment";
    public static final Attribute<String> ATTRIBUTE = Attribute.of("org.libprunus.python-environment", String.class);
    public static final String TEST_VENV = "test-venv";

    private PythonEnvironment() {}
}
