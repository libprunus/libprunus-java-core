package org.libprunus.core.plugin.weaving;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

public final class WeaveRegistration {

    public enum Point {
        ENTRY,
        RETURN,
        FAILURE
    }

    @FunctionalInterface
    public interface Selection extends Predicate<MethodModel> {
        static Selection annotated(ClassDesc annotation) {
            return method -> method.findAttribute(Attributes.runtimeInvisibleAnnotations()).stream()
                            .flatMap(attribute -> attribute.annotations().stream())
                            .anyMatch(value -> value.classSymbol().equals(annotation))
                    || method.findAttribute(Attributes.runtimeVisibleAnnotations()).stream()
                            .flatMap(attribute -> attribute.annotations().stream())
                            .anyMatch(value -> value.classSymbol().equals(annotation));
        }
    }

    /** The stack is empty on entry. A non-void result or escaping throwable is saved in valueSlot. */
    public record Site(MethodModel method, Point point, int valueSlot) {}

    @FunctionalInterface
    public interface Emitter {
        void emit(CodeBuilder code, Site site);
    }

    public sealed interface Action permits Insert, Around, Selected {}

    public record Insert(Point point, Emitter emitter) implements Action {}

    /** Static target taking the invocation carrier and a Supplier, or a Runnable for a void method. */
    public record Around(
            ClassDesc owner, String name, @Nullable ClassDesc declaration) implements Action {
        public Around(ClassDesc owner, String name) {
            this(owner, name, null);
        }
    }

    private record Selected(Selection selection, Action action) implements Action {}

    private final List<Action> actions = new ArrayList<>();
    private final ClassFile classFile;

    public WeaveRegistration(ClassFile classFile) {
        this.classFile = classFile;
    }

    public void register(Selection selection, Action action) {
        actions.add(new Selected(selection, action));
    }

    public void insert(Selection selection, Point point, Action action) {
        if (!(action instanceof Insert insert) || point != insert.point()) {
            throw new IllegalArgumentException("Insertion must use its selected point");
        }
        register(selection, action);
    }

    public void wrap(Selection selection, Action action) {
        if (!(action instanceof Around)) {
            throw new IllegalArgumentException("Whole-method registration needs a wrapper target");
        }
        register(selection, action);
    }

    public List<Action> actions() {
        return List.copyOf(actions);
    }

    public byte[] transform(ClassModel model, List<Action> ordered) {
        return classFile.transformClass(model, (builder, element) -> {
            if (!(element instanceof MethodModel method)
                    || method.code().isEmpty()
                    || (method.flags().flagsMask() & ClassFile.ACC_BRIDGE) != 0
                    || method.methodName().stringValue().startsWith("<")) {
                builder.with(element);
                return;
            }
            var insertions = new ArrayList<Insert>();
            var wrappers = new ArrayList<Around>();
            for (Action action : ordered) {
                select(method, action, insertions, wrappers);
            }
            if (insertions.isEmpty() && wrappers.isEmpty()) {
                builder.with(method);
                return;
            }
            rewrite(builder, method, insertions, wrappers);
        });
    }

    private static void select(MethodModel method, Action action, List<Insert> insertions, List<Around> wrappers) {
        switch (action) {
            case Selected(var selection, var nested) -> {
                if (selection.test(method)) {
                    select(method, nested, insertions, wrappers);
                }
            }
            case Insert insert -> insertions.add(insert);
            case Around around -> wrappers.add(around);
        }
    }

    private static void rewrite(ClassBuilder builder, MethodModel method, List<Insert> inserts, List<Around> wrappers) {
        var points = new Points(method, inserts);
        if (wrappers.isEmpty()) {
            builder.transformMethod(method, MethodTransform.transformingCode(points));
            return;
        }
        var chain = new WrapperChain(method, wrappers);
        builder.transformMethod(method, (target, element) -> {
            if (element instanceof CodeModel) {
                target.withCode(code -> emitWrapCall(chain, code, 0));
            } else {
                target.with(element);
            }
        });
        chain.writeBodies(builder, points);
    }

    static void emitWrapCall(WrapperChain chain, CodeBuilder code, int index) {
        chain.invoke(code, index);
    }

    private static void emitInsertCall(Insert insert, CodeBuilder code, Site site) {
        insert.emitter().emit(code, site);
    }

    private static final class Points implements CodeTransform {
        private final MethodModel method;
        private final List<Insert> inserts;
        private final TypeKind result;
        private final boolean observeFailures;
        private @Nullable Label start;
        private int resultSlot = -1;

        Points(MethodModel method, List<Insert> inserts) {
            this.method = method;
            this.inserts = inserts;
            this.result = TypeKind.from(method.methodTypeSymbol().returnType());
            this.observeFailures = inserts.stream().anyMatch(insert -> insert.point() == Point.FAILURE);
        }

        @Override
        public void atStart(CodeBuilder code) {
            if (result != TypeKind.VOID && inserts.stream().anyMatch(insert -> insert.point() == Point.RETURN)) {
                resultSlot = code.allocateLocal(result);
            }
            emit(code, Point.ENTRY, -1);
            if (observeFailures) {
                start = code.newBoundLabel();
            }
        }

        @Override
        public void accept(CodeBuilder code, CodeElement element) {
            if (element instanceof ReturnInstruction) {
                if (resultSlot >= 0) {
                    code.storeLocal(result, resultSlot);
                }
                emit(code, Point.RETURN, resultSlot);
                if (resultSlot >= 0) {
                    code.loadLocal(result, resultSlot);
                }
            }
            code.with(element);
        }

        @Override
        public void atEnd(CodeBuilder code) {
            var begin = start;
            if (begin != null) {
                // Original catch handlers precede this one. Only uncaught exceptions reach it.
                Label handler = code.newBoundLabel();
                int failure = code.allocateLocal(TypeKind.REFERENCE);
                code.exceptionCatchAll(begin, handler, handler).astore(failure);
                emit(code, Point.FAILURE, failure);
                code.aload(failure).athrow();
            }
        }

        private void emit(CodeBuilder code, Point point, int slot) {
            var site = new Site(method, point, slot);
            for (Insert insert : inserts) {
                if (insert.point() == point) {
                    emitInsertCall(insert, code, site);
                }
            }
        }
    }
}
