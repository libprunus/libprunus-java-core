package org.libprunus.dependency.test;

import static java.util.Comparator.comparing;

import com.tngtech.archunit.ArchConfiguration;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.library.cycle_detection.CycleDetector;
import com.tngtech.archunit.library.cycle_detection.Edge;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.libprunus.dependency.test.DependencyTable.Unit;

final class SourceSetDependencies {

    private SourceSetDependencies() {}

    static void check(Context context, Map<Unit, List<Unit>> declared, JavaClasses classes, List<String> failures) {
        var packageClasses = new LinkedHashMap<Unit, String>();
        var references = new LinkedHashMap<Edge<Unit>, String>();
        classes.stream().sorted(comparing(JavaClass::getName)).forEach(origin -> {
            Unit unit = context.unitOf(origin.getPackageName());
            packageClasses.putIfAbsent(unit, origin.getName());
            origin.getDirectDependenciesFromSelf().forEach(dependency -> {
                JavaClass target = dependency.getTargetClass().getBaseComponentType();
                if (!target.getPackageName().equals(origin.getPackageName()) && classes.contain(target.getName())) {
                    references.putIfAbsent(
                            Edge.create(unit, context.unitOf(target.getPackageName())), origin.getName());
                }
            });
        });

        packageClasses.forEach((unit, className) -> {
            if (!declared.containsKey(unit)) {
                failures.add("Unlisted unit " + unit + " (class " + className + ")");
            }
        });
        references.forEach((edge, originClass) -> {
            if (!declared.getOrDefault(edge.getOrigin(), List.of()).contains(edge.getTarget())) {
                failures.add("Undeclared edge " + describe(edge, originClass));
            }
        });

        var declaredEdges = new ArrayList<Edge<Unit>>();
        declared.forEach((unit, targets) -> targets.forEach(target -> {
            var edge = Edge.create(unit, target);
            if (!references.containsKey(edge)) {
                failures.add("Unused edge " + edge.getOrigin() + " -> " + edge.getTarget()
                        + " (no referring class; origin class " + packageClasses.getOrDefault(unit, "absent") + ")");
            }
            // The cycle detector skips single-node components.
            if (unit.equals(target)) {
                failures.add("Declared cycle " + describe(edge, "none"));
            } else {
                declaredEdges.add(edge);
            }
        }));
        ArchConfiguration.withThreadLocalScope(configuration -> {
            configuration.setProperty("cycles.maxNumberToDetect", "1");
            CycleDetector.detectCycles(declared.keySet(), declaredEdges).stream()
                    .findFirst()
                    .ifPresent(cycle -> {
                        failures.add("Declared cycle:");
                        cycle.getEdges()
                                .forEach(edge ->
                                        failures.add("  " + describe(edge, references.getOrDefault(edge, "none"))));
                    });
        });
    }

    private static String describe(Edge<Unit> edge, String originClass) {
        return edge.getOrigin() + " -> " + edge.getTarget() + " (referring class " + originClass + ")";
    }

    record Context(String projectPath, String sourceSet) {

        Unit unitOf(String packageName) {
            return new Unit(projectPath, sourceSet, packageName.isEmpty() ? "<default>" : packageName);
        }
    }
}
