package org.libprunus.buildguard.classfile.fixture;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

@AttributedSites.Live(
        types = {AttributedSites.ClassLiteral.class},
        mode = AttributedSites.Mode.SELECTED,
        nested = @AttributedSites.Nested(AttributedSites.NestedLiteral.class))
@AttributedSites.ClassOnly(AttributedSites.ClassDeclaration.class)
public abstract class AttributedSites<Parameter extends AttributedSites.ClassBound & AttributedSites.InterfaceBound>
        implements Comparable<AttributedSites.InterfaceArgument> {
    public List<? extends @LiveType(TypeUse.class) @ClassType(ClassTypeUse.class) FieldArgument[]> field;

    public abstract <Failure extends MethodBound> List<ResultArgument> transform(
            @LiveParameter(LiveParameterArgument.class) @ClassParameter(ClassParameterArgument.class)
                    List<MethodArgument> input)
            throws Failure, DeclaredFailure;

    public Object[][] allocate(Object input) {
        if (input instanceof CastTarget item) return new CastTarget[][] {{item}};
        try {
            return new Allocation[2][2];
        } catch (CaughtFailure ignored) {
            return new CastTarget[0][];
        }
    }

    public static class ClassBound {}

    public interface InterfaceBound {}

    public static class InterfaceArgument {}

    public static class FieldArgument {}

    public static class ResultArgument {}

    public static class MethodArgument {}

    public static class MethodBound extends Exception {}

    public static class DeclaredFailure extends Exception {}

    public static class CastTarget {}

    public static class Allocation {}

    public static class CaughtFailure extends RuntimeException {}

    public static class ClassLiteral {}

    public static class NestedLiteral {}

    public static class ClassDeclaration {}

    public static class TypeUse {}

    public static class ClassTypeUse {}

    public static class LiveParameterArgument {}

    public static class ClassParameterArgument {}

    public static class DefaultLiteral {}

    public enum Mode {
        SELECTED
    }

    @Retention(RetentionPolicy.RUNTIME)
    public @interface Live {
        Class<?>[] types();

        Mode mode();

        Nested nested();
    }

    public @interface Nested {
        Class<?> value();
    }

    public @interface ClassOnly {
        Class<?> value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE_USE)
    public @interface LiveType {
        Class<?> value();
    }

    @Target(ElementType.TYPE_USE)
    public @interface ClassType {
        Class<?> value();
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.PARAMETER)
    public @interface LiveParameter {
        Class<?> value();
    }

    @Target(ElementType.PARAMETER)
    public @interface ClassParameter {
        Class<?> value();
    }

    public @interface DefaultBinding {
        Class<?> value() default DefaultLiteral.class;
    }

    public sealed interface Variant permits Selected {}

    public record Selected(List<FieldArgument> value) implements Variant {}
}
