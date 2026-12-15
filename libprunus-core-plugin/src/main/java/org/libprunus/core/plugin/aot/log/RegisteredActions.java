package org.libprunus.core.plugin.aot.log;

import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.List;
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.description.enumeration.EnumerationDescription;
import net.bytebuddy.description.type.TypeDescription;
import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.runtime.LogLevel;
import org.libprunus.core.plugin.weaving.WeaveRegistration;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Action;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Around;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Point;
import org.libprunus.core.plugin.weaving.WeaveRegistration.Selection;

record RegisteredActions(List<Binding> bindings) {
    record Binding(String marker, Action action) {}

    boolean selectsLogger(TypeDescription type) {
        return type.getDeclaredMethods().stream()
                .anyMatch(
                        method -> method.getDeclaredAnnotations().isAnnotationPresent(LogRegistry.LoggerSource.class));
    }

    static RegisteredActions from(TypeDescription registry) {
        var declarations = registry.getDeclaredAnnotations().ofType(LogRegistry.Actions.class);
        if (declarations == null) {
            return new RegisteredActions(List.of());
        }
        var bindings = new ArrayList<Binding>();
        for (var binding : declarations.getValue("value").resolve(AnnotationDescription[].class)) {
            var annotation = binding.getValue("annotation").resolve(TypeDescription.class);
            var owner = ClassDesc.of(binding.getValue("owner").resolve(String.class));
            String method = binding.getValue("method").resolve(String.class);
            var point = LogRegistry.Point.valueOf(binding.getValue("point")
                    .resolve(EnumerationDescription.class)
                    .getValue());
            var level = LogLevel.valueOf(binding.getValue("level")
                    .resolve(EnumerationDescription.class)
                    .getValue());
            var facts = ClassDesc.of(binding.getValue("facts").resolve(String.class));
            Action action = switch (point) {
                case WRAP ->
                    binding.getValue("declaration").resolve(Boolean.class)
                            ? new Around(owner, method, ClassDesc.of(annotation.getName()))
                            : new Around(owner, method);
                case ENTRY -> MethodLoggingInsertions.event(Point.ENTRY, level, owner, method, facts);
                case RETURN -> MethodLoggingInsertions.event(Point.RETURN, level, owner, method, facts);
                case FAILURE -> MethodLoggingInsertions.event(Point.FAILURE, level, owner, method, facts);
            };
            bindings.add(new Binding(annotation.getName(), action));
        }
        return new RegisteredActions(List.copyOf(bindings));
    }

    boolean matches(TypeDescription type) {
        if (selectsLogger(type)) {
            return true;
        }
        if (bindings.isEmpty()) {
            return false;
        }
        for (var method : type.getDeclaredMethods()) {
            for (var annotation : method.getDeclaredAnnotations()) {
                String name = annotation.getAnnotationType().getName();
                if (bindings.stream().anyMatch(binding -> binding.marker().equals(name))) {
                    return true;
                }
            }
        }
        return false;
    }

    void register(WeaveRegistration registration) {
        for (Binding binding : bindings) {
            var selection = Selection.annotated(ClassDesc.of(binding.marker()));
            if (binding.action() instanceof Around wrapper) {
                registration.wrap(selection, wrapper);
            } else if (binding.action() instanceof WeaveRegistration.Insert insertion) {
                registration.insert(selection, insertion.point(), insertion);
            }
        }
    }
}
