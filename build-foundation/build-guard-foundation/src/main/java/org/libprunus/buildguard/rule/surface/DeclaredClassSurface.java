package org.libprunus.buildguard.rule.surface;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.rule.FindingSink;
import org.libprunus.buildguard.rule.ManagedCheck;
import org.libprunus.buildguard.rule.SettlementContext;
import org.libprunus.buildguard.source.ClassSurface;
import org.libprunus.buildguard.source.InputKind;
import org.libprunus.buildguard.source.SymbolKind;
import org.libprunus.buildguard.source.TaskRole;

@NullMarked
public abstract class DeclaredClassSurface extends ManagedCheck {
    DeclaredClassSurface(String id) {
        super(
                id,
                declaration(
                        InputKind.CLASS_FILES,
                        PRODUCTION,
                        Set.of(RULE_DATA),
                        Set.of(ClassSurface.CLASSES),
                        Set.of(TaskRole.COMPILE),
                        Set.of(SymbolKind.TYPE, SymbolKind.MEMBER)));
    }

    final <T> T settings(SettlementContext context, Class<T> type) {
        var data = context.input().tables().require(RULE_DATA.role(), Map.class);
        return GuardReportJson.decode(Objects.requireNonNull(data.get(id()), "Missing class surface selection"), type);
    }

    static Set<String> required(Set<String> targets) {
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("Empty class surface selection");
        }
        return Set.copyOf(targets);
    }

    private record Types(Set<String> types) {
        private Types {
            types = required(types);
        }
    }

    public static final class StaticState extends DeclaredClassSurface {
        public StaticState() {
            super("production-static-state");
        }

        @Override
        public void finish(SettlementContext context, FindingSink sink) {
            var classes = context.fact(ClassSurface.CLASSES);
            for (var name : settings(context, Types.class).types()) {
                for (var field : classes.get(name).getFields()) {
                    var flags = field.getModifiers();
                    if (!flags.contains(JavaModifier.SYNTHETIC)
                            && flags.contains(JavaModifier.STATIC)
                            && !flags.contains(JavaModifier.FINAL)) {
                        reject(sink, ClassSurface.symbol(field), "mutable-static", "Static field can be reassigned.");
                    }
                }
            }
        }
    }

    private enum Visibility {
        PUBLIC,
        PROTECTED,
        PACKAGE,
        PRIVATE;

        static Visibility of(JavaMember member) {
            var modifiers = member.getModifiers();
            if (modifiers.contains(JavaModifier.PUBLIC)) {
                return PUBLIC;
            }
            if (modifiers.contains(JavaModifier.PROTECTED)) {
                return PROTECTED;
            }
            return modifiers.contains(JavaModifier.PRIVATE) ? PRIVATE : PACKAGE;
        }
    }

    private record Entry(boolean finalType, Visibility constructorVisibility) {}

    private record Entries(Map<String, Entry> types) {
        private Entries {
            required(types.keySet());
            types = Map.copyOf(types);
        }
    }

    public static final class JsonEntry extends DeclaredClassSurface {
        public JsonEntry() {
            super("json-entry-visibility");
        }

        @Override
        public void finish(SettlementContext context, FindingSink sink) {
            var classes = context.fact(ClassSurface.CLASSES);
            settings(context, Entries.class).types().forEach((name, expected) -> {
                var type = classes.get(name);
                if (type.getModifiers().contains(JavaModifier.FINAL) != expected.finalType()) {
                    reject(
                            sink,
                            ClassSurface.symbol(type),
                            "entry-finality",
                            "Entry finality differs from its contract.");
                }
                for (var constructor : type.getConstructors()) {
                    if (Visibility.of(constructor) != expected.constructorVisibility()) {
                        reject(
                                sink,
                                ClassSurface.symbol(constructor),
                                "constructor-visibility",
                                "Constructor visibility differs from its contract.");
                    }
                }
            });
        }
    }

    private record ArraySignatureSettings(Set<String> types, Set<String> characterArrayMembers) {
        private ArraySignatureSettings {
            types = required(types);
            characterArrayMembers = Set.copyOf(characterArrayMembers);
        }
    }

    public static final class ArraySignature extends DeclaredClassSurface {
        public ArraySignature() {
            super("array-signature-boundary");
        }

        @Override
        public void finish(SettlementContext context, FindingSink sink) {
            var classes = context.fact(ClassSurface.CLASSES);
            var settings = settings(context, ArraySignatureSettings.class);
            for (var name : settings.types()) {
                for (var member : classes.get(name).getMembers()) {
                    if (!ClassSurface.exposed(member)) {
                        continue;
                    }
                    var symbol = ClassSurface.symbol(member);
                    for (var type : signatureClasses(member)) {
                        if (!type.isArray()) {
                            continue;
                        }
                        switch (type.getBaseComponentType().getName()) {
                            case "byte" ->
                                reject(sink, symbol, "byte-array", "Managed signature exposes a byte array.");
                            case "char" -> {
                                if (!settings.characterArrayMembers().contains(symbol.canonicalKey())) {
                                    reject(sink, symbol, "char-array", "Character array outside its declared entry.");
                                }
                            }
                            default -> {}
                        }
                    }
                }
            }
        }
    }

    private static Set<JavaClass> signatureClasses(JavaMember member) {
        var types = new HashSet<JavaClass>();
        var visitor = new JavaType.SignatureVisitor() {
            @Override
            public Result visitClass(JavaClass type) {
                types.add(type);
                return Result.CONTINUE;
            }
        };
        if (member instanceof JavaField field) {
            field.getType().traverseSignature(visitor);
        } else if (member instanceof JavaCodeUnit code) {
            code.getReturnType().traverseSignature(visitor);
            code.getParameterTypes().forEach(parameter -> parameter.traverseSignature(visitor));
            code.getTypeParameters().forEach(parameter -> parameter.traverseSignature(visitor));
        }
        return types;
    }
}
