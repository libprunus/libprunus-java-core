package org.libprunus.buildguard.report;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.libprunus.buildguard.rule.StaticCheckSeverity;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;
import org.libprunus.buildguard.table.ModuleRole;
import org.libprunus.buildguard.table.TableKind;
import org.libprunus.buildguard.table.TableRole;

public final class GuardVocabulary {
    private GuardVocabulary() {}

    public static void main(String[] arguments) {
        if (arguments.length != 2 || arguments[0].isBlank()) {
            throw new IllegalArgumentException("Expected artifact version and vocabulary destination");
        }
        var vocabularies = new TreeMap<String, List<String>>();
        for (Class<? extends Enum<?>> type : List.<Class<? extends Enum<?>>>of(
                InputKind.class,
                ModuleRole.class,
                SourceSetRole.class,
                Origin.class,
                TaskRole.class,
                SymbolKind.class,
                StaticCheckSeverity.class,
                TableRole.class,
                TableKind.class)) {
            vocabularies.put(
                    type.getSimpleName(),
                    Arrays.stream(type.getEnumConstants()).map(Enum::name).toList());
        }
        GuardReportJson.write(
                Path.of(arguments[1]),
                Map.of("schemaVersion", 1, "artifactVersion", arguments[0], "vocabularies", vocabularies));
    }
}
