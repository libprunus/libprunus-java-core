package org.libprunus.buildlogic;

import org.gradle.api.provider.Property;

public abstract class PublishedTestFixturesExtension {

    public static final String NAME = "publishedTestFixtures";

    public abstract Property<Boolean> getEnabled();
}
