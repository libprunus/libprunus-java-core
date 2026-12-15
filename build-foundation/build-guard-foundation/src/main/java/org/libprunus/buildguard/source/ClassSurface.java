package org.libprunus.buildguard.source;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import java.util.Set;

public final class ClassSurface {
    public static final FactKey<JavaClasses> CLASSES =
            new FactKey<>(InputKind.CLASS_FILES, "class-index", "production-classes/v1", JavaClasses.class);

    private ClassSurface() {}

    public static Symbol symbol(JavaClass type) {
        return new Symbol(SymbolKind.TYPE, type.getName());
    }

    public static Symbol symbol(JavaMember member) {
        return new Symbol(
                SymbolKind.MEMBER, member.getOwner().getName() + "#" + member.getName() + member.getDescriptor());
    }

    public static boolean exposed(JavaMember member) {
        Set<JavaModifier> modifiers = member.getModifiers();
        return !modifiers.contains(JavaModifier.SYNTHETIC)
                && (modifiers.contains(JavaModifier.PUBLIC) || modifiers.contains(JavaModifier.PROTECTED));
    }
}
