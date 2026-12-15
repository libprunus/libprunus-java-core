package org.libprunus.core.plugin.aot.log;

import net.bytebuddy.build.Plugin;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.dynamic.DynamicType;
import net.bytebuddy.pool.TypePool;
import org.jspecify.annotations.Nullable;
import org.libprunus.core.plugin.aot.classfile.AotCompileContext;

public final class AotLogByteBuddyPlugin implements Plugin {

    private final AotCompileContext compileContext;
    private final RegistryRouteGraph routeGraph;
    private final RegisteredActions actions;

    public AotLogByteBuddyPlugin(
            String registryClassName, ClassFileLocator classFileLocator, AotCompileContext compileContext) {
        this.compileContext = compileContext;
        var pool = compileContext.sharedTypePool(classFileLocator);
        this.routeGraph = new RegistryRouteGraphBuilder().build(registryClassName, pool);
        this.actions = RegisteredActions.from(pool.describe(registryClassName).resolve());
    }

    @Override
    public boolean matches(@Nullable TypeDescription target) {
        if (target == null || target.isInterface() || target.isEnum() || target.isAnnotation()) {
            return false;
        }
        return routeGraph.isRouteRelevant(target) || actions.matches(target);
    }

    @Override
    public DynamicType.Builder<?> apply(
            DynamicType.Builder<?> builder, TypeDescription typeDescription, ClassFileLocator classFileLocator) {
        DynamicType.Builder<?> transformed = builder;
        boolean logging = routeGraph.methodEligible(typeDescription);
        if (logging || actions.matches(typeDescription)) {
            transformed = transformed.visit(new MethodPipeline(logging ? routeGraph : null, actions));
        }
        if (routeGraph.toStringEligible(typeDescription)) {
            TypePool sharedTypePool = compileContext.sharedTypePool(classFileLocator);
            TypeDescription interfaceType = sharedTypePool
                    .describe(WeavingInternalNames.AOT_LOGGABLE_BINARY_NAME)
                    .resolve();
            transformed =
                    transformed.implement(interfaceType).visit(new AotPojoTransformer(typeDescription, routeGraph));
        }
        return transformed;
    }

    @Override
    public void close() {
        compileContext.clear();
    }
}
