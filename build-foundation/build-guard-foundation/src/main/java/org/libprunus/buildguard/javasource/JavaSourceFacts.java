package org.libprunus.buildguard.javasource;

import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.DefaultCaseLabelTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.PatternCaseLabelTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.SourcePosition;

public final class JavaSourceFacts extends TreePathScanner<@Nullable Void, @Nullable Void> {
    private final Trees trees;
    private final Types types;
    private final String relativePath;
    private final CompilerFacts.Builder facts = new CompilerFacts.Builder();

    private JavaSourceFacts(Trees trees, Types types, String relativePath) {
        this.trees = trees;
        this.types = types;
        this.relativePath = relativePath;
    }

    public static void observe(
            JavacTask compilation,
            java.nio.file.Path module,
            java.util.function.BiConsumer<String, CompilerFacts> sink) {
        var trees = Trees.instance(compilation);
        var types = compilation.getTypes();
        var root = module.toAbsolutePath().normalize();
        compilation.addTaskListener(new TaskListener() {
            @Override
            public void finished(TaskEvent event) {
                if (event.getKind() != TaskEvent.Kind.ANALYZE) {
                    return;
                }
                var symbol = java.util.Objects.requireNonNull(event.getTypeElement());
                var path = java.util.Objects.requireNonNull(trees.getPath(symbol), "Unattributed compile unit");
                var source = java.nio.file.Path.of(
                                path.getCompilationUnit().getSourceFile().toUri())
                        .toAbsolutePath()
                        .normalize();
                if (!source.startsWith(root)) {
                    throw new IllegalArgumentException("Compiler input is outside its module");
                }
                var relative = root.relativize(source).toString().replace(java.io.File.separatorChar, '/');
                sink.accept(relative, read(trees, types, relative, path));
            }
        });
    }

    public static CompilerFacts read(Trees trees, Types types, String relativePath, TreePath attributedType) {
        var scanner = new JavaSourceFacts(trees, types, relativePath);
        scanner.scan(attributedType, null);
        return scanner.facts.finish();
    }

    @Override
    public @Nullable Void visitMethodInvocation(MethodInvocationTree node, @Nullable Void unused) {
        call(node, node.getArguments(), trees.getTypeMirror(new TreePath(getCurrentPath(), node.getMethodSelect())));
        return super.visitMethodInvocation(node, unused);
    }

    @Override
    public @Nullable Void visitNewClass(NewClassTree node, @Nullable Void unused) {
        var member = trees.getElement(getCurrentPath());
        var owner = trees.getTypeMirror(getCurrentPath());
        call(
                node,
                node.getArguments(),
                owner instanceof DeclaredType declared && member != null ? types.asMemberOf(declared, member) : null);
        return super.visitNewClass(node, unused);
    }

    private void call(Tree node, List<? extends ExpressionTree> arguments, @Nullable TypeMirror methodType) {
        if (!(trees.getElement(getCurrentPath()) instanceof ExecutableElement target)) {
            throw new IllegalArgumentException("Unresolved call at " + position(node));
        }
        var parameters = methodType instanceof ExecutableType executable
                ? executable.getParameterTypes()
                : target.getParameters().stream().map(Element::asType).toList();
        var values = new java.util.ArrayList<CompilerFacts.Argument>();
        for (int index = 0; index < arguments.size(); index++) {
            var argument = arguments.get(index);
            var actual = trees.getTypeMirror(new TreePath(getCurrentPath(), argument));
            if (actual == null || actual.getKind() == TypeKind.ERROR || parameters.isEmpty()) {
                throw new IllegalArgumentException("Unresolved argument at " + position(argument));
            }
            var resolved =
                    actual.getKind() == TypeKind.NULL ? parameters.get(Math.min(index, parameters.size() - 1)) : actual;
            values.add(new CompilerFacts.Argument(
                    resolved.toString(),
                    argument.getKind() == Tree.Kind.NULL_LITERAL
                            ? CompilerFacts.ArgumentKind.BARE_NULL
                            : CompilerFacts.ArgumentKind.VALUE));
        }
        facts.calls.add(new CompilerFacts.Call(
                Objects.requireNonNull(target.getEnclosingElement()).toString(),
                target.toString(),
                values,
                position(node)));
    }

    @Override
    public @Nullable Void visitSwitch(SwitchTree node, @Nullable Void unused) {
        dispatch(node.getExpression(), node.getCases());
        return super.visitSwitch(node, unused);
    }

    @Override
    public @Nullable Void visitSwitchExpression(SwitchExpressionTree node, @Nullable Void unused) {
        dispatch(node.getExpression(), node.getCases());
        return super.visitSwitchExpression(node, unused);
    }

    private void dispatch(ExpressionTree selector, List<? extends CaseTree> cases) {
        var selectorType = trees.getTypeMirror(new TreePath(getCurrentPath(), selector));
        if (!(selectorType instanceof DeclaredType declared) || !(declared.asElement() instanceof TypeElement type)) {
            return;
        }
        var closed = closedType(type);
        if (closed == null) {
            return;
        }
        var handled = new HashSet<String>();
        boolean hasDefault = false;
        for (var branch : cases) {
            var branchPath = new TreePath(getCurrentPath(), branch);
            for (var label : branch.getLabels()) {
                var labelPath = new TreePath(branchPath, label);
                switch (label) {
                    case DefaultCaseLabelTree ignored -> hasDefault = true;
                    case ConstantCaseLabelTree constant -> {
                        var symbol = trees.getElement(new TreePath(labelPath, constant.getConstantExpression()));
                        if (symbol != null && symbol.getKind() == ElementKind.ENUM_CONSTANT) {
                            handled.add(symbol.getSimpleName().toString());
                        }
                    }
                    case PatternCaseLabelTree pattern -> {
                        if (branch.getGuard() == null) {
                            var covered = trees.getTypeMirror(new TreePath(labelPath, pattern.getPattern()));
                            if (covered != null) {
                                for (var subtype : type.getPermittedSubclasses()) {
                                    if (types.isSubtype(subtype, covered)) {
                                        handled.add(subtype.toString());
                                    }
                                }
                            }
                        }
                    }
                    default -> throw new IllegalArgumentException("Unknown switch label at " + position(label));
                }
            }
        }
        facts.dispatches.add(new CompilerFacts.Dispatch(closed, handled, hasDefault, position(selector)));
    }

    private static CompilerFacts.@Nullable ClosedType closedType(TypeElement type) {
        Set<String> branches;
        if (type.getKind() == ElementKind.ENUM) {
            branches = type.getEnclosedElements().stream()
                    .filter(e -> e.getKind() == ElementKind.ENUM_CONSTANT)
                    .map(e -> e.getSimpleName().toString())
                    .collect(java.util.stream.Collectors.toSet());
        } else if (type.getModifiers().contains(Modifier.SEALED)) {
            branches = type.getPermittedSubclasses().stream()
                    .map(Object::toString)
                    .collect(java.util.stream.Collectors.toSet());
        } else {
            return null;
        }
        return new CompilerFacts.ClosedType(type.getQualifiedName().toString(), branches);
    }

    private SourcePosition position(Tree node) {
        var unit = getCurrentPath().getCompilationUnit();
        long start = trees.getSourcePositions().getStartPosition(unit, node);
        if (start < 0) {
            throw new IllegalArgumentException("Unmapped javac node in " + relativePath);
        }
        var lines = unit.getLineMap();
        return new SourcePosition(
                relativePath,
                OptionalInt.of(Math.toIntExact(lines.getLineNumber(start))),
                OptionalInt.of(Math.toIntExact(lines.getColumnNumber(start))));
    }
}
