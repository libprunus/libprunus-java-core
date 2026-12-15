package org.libprunus.core.plugin.aot.log;

import java.util.HashSet;
import java.util.Set;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.ParameterDescription;
import net.bytebuddy.description.type.TypeDescription;

final class MethodOverloadResolver {

    private MethodOverloadResolver() {
        throw new UnsupportedOperationException();
    }

    static Set<String> detectOverloadedNames(RegistryRouteGraph graph, TypeDescription instrumentedType) {
        Set<String> seen = null;
        Set<String> overloaded = null;
        for (MethodNode node : graph.nodeOf(instrumentedType).declaredMethods()) {
            if (!node.methodLoggingShapeEligible() || node.hasMethodLevelIgnore()) {
                continue;
            }
            if (seen == null) {
                seen = new HashSet<>();
            }
            if (!seen.add(node.methodName())) {
                if (overloaded == null) {
                    overloaded = new HashSet<>();
                }
                overloaded.add(node.methodName());
            }
        }
        return overloaded == null ? Set.of() : overloaded;
    }

    static String buildOverloadSuffix(MethodDescription method) {
        StringBuilder suffixBuilder = new StringBuilder();
        for (ParameterDescription param : method.getParameters()) {
            suffixBuilder.append('$');
            TypeDescription erasure = param.getType().asErasure();
            suffixBuilder.append(sanitizeTypeName(erasure.getName()));
        }
        if (method.getParameters().isEmpty()) {
            suffixBuilder.append("$void");
        }
        suffixBuilder.append('$');
        suffixBuilder.append(sanitizeTypeName(method.getReturnType().asErasure().getName()));
        return suffixBuilder.toString();
    }

    private static String sanitizeTypeName(String typeName) {
        StringBuilder sanitizedName = new StringBuilder(typeName.length());
        for (int i = 0; i < typeName.length(); i++) {
            char c = typeName.charAt(i);
            sanitizedName.append(
                    switch (c) {
                        case '.', '[', ']', ';', '$' -> '_';
                        default -> c;
                    });
        }
        return sanitizedName.toString();
    }
}
