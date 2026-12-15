package org.libprunus.core.plugin;

import java.util.HashMap;
import java.util.Map;
import javax.inject.Inject;
import org.gradle.api.Action;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;
import org.libprunus.core.plugin.aot.AotExtension;
import org.libprunus.core.plugin.buildlogic.JavaBuildExtension;

public abstract class PrunusExtension {

    private final ObjectFactory objects;
    private final JavaBuildExtension javaBuild;
    private final AotExtension aot;

    private final Map<String, Property<Boolean>> guardSwitches = new HashMap<>();

    public Property<Boolean> guard(String id) {
        return guardSwitches.computeIfAbsent(
                id, ignored -> objects.property(Boolean.class).convention(true));
    }

    boolean guardEnabled(String id) {
        var property = guard(id);
        property.finalizeValue();
        return property.get();
    }

    @Inject
    public PrunusExtension(ObjectFactory objectFactory) {
        this.objects = objectFactory;
        this.javaBuild = objectFactory.newInstance(JavaBuildExtension.class);
        this.aot = objectFactory.newInstance(AotExtension.class);
        guardSwitches.put(
                "release-artifact-data", getReleaseArtifactDataEnabled().convention(true));
        guardSwitches.put(
                "production-static-state", getProductionStaticStateEnabled().convention(true));
        guardSwitches.put(
                "array-signature-boundary", getArraySignatureBoundaryEnabled().convention(true));
        guardSwitches.put(
                "json-entry-visibility", getJsonEntryVisibilityEnabled().convention(true));
        guardSwitches.put(
                "production-fixture-references",
                getProductionFixtureReferencesEnabled().convention(true));
    }

    public JavaBuildExtension getJavaBuild() {
        return javaBuild;
    }

    public void javaBuild(Action<? super JavaBuildExtension> action) {
        action.execute(javaBuild);
    }

    public abstract Property<Boolean> getReleaseArtifactDataEnabled();

    public abstract Property<Boolean> getProductionStaticStateEnabled();

    public abstract Property<Boolean> getArraySignatureBoundaryEnabled();

    public abstract Property<Boolean> getJsonEntryVisibilityEnabled();

    public abstract Property<Boolean> getProductionFixtureReferencesEnabled();

    public AotExtension getAot() {
        return aot;
    }

    public void aot(Action<? super AotExtension> action) {
        action.execute(aot);
    }
}
