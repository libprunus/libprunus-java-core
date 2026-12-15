package org.libprunus.buildguard.text;

import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.expr.ArrayExpression;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.ast.expr.StaticMethodCallExpression;
import org.codehaus.groovy.ast.expr.TupleExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.EmptyStatement;
import org.codehaus.groovy.ast.stmt.SwitchStatement;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.transform.stc.StaticTypesMarker;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.source.CompilerFacts;
import org.libprunus.buildguard.source.SourcePosition;

public final class GroovySourceFacts extends ClassCodeVisitorSupport {
    private static final String SPOCK_RUNTIME = "org.spockframework.runtime.SpockRuntime";
    private static final String SPOCK_METHOD_CONDITION = "verifyMethodCondition";
    // Positions in SpockRuntime.verifyMethodCondition(collector, recorder, text, line, column, message, owner, ...).
    private static final int SPOCK_CONDITION_OWNER = 6;
    private static final int SPOCK_CONDITION_METHOD = 7;
    private static final int SPOCK_CONDITION_ARGUMENTS = 8;

    private final SourceUnit source;
    private final String relativePath;
    private final CompilerFacts.Builder facts = new CompilerFacts.Builder();

    private GroovySourceFacts(SourceUnit source, String relativePath) {
        this.source = source;
        this.relativePath = relativePath;
    }

    public static void observe(
            org.codehaus.groovy.control.CompilationUnit compilation,
            java.nio.file.Path module,
            java.util.function.BiConsumer<String, CompilerFacts> sink) {
        var root = module.toAbsolutePath().normalize();
        compilation.addPhaseOperation(
                (org.codehaus.groovy.control.CompilationUnit.ISourceUnitOperation) source -> {
                    var path = java.nio.file.Path.of(source.getName())
                            .toAbsolutePath()
                            .normalize();
                    if (!path.startsWith(root)) {
                        throw new IllegalArgumentException("Groovy compiler input is outside its module");
                    }
                    var relative = root.relativize(path).toString().replace(java.io.File.separatorChar, '/');
                    sink.accept(relative, read(source, relative));
                },
                org.codehaus.groovy.control.Phases.INSTRUCTION_SELECTION);
    }

    public static CompilerFacts read(SourceUnit source, String relativePath) {
        var visitor = new GroovySourceFacts(source, relativePath);
        source.getAST().getClasses().forEach(visitor::visitClass);
        return visitor.facts.finish();
    }

    @Override
    protected SourceUnit getSourceUnit() {
        return source;
    }

    @Override
    public void visitMethodCallExpression(MethodCallExpression node) {
        if (node.getLineNumber() > 0) {
            MethodNode target = node.getNodeMetaData(StaticTypesMarker.DIRECT_METHOD_CALL_TARGET);
            if (target == null) {
                target = node.getMethodTarget();
            }
            if (isSpockMethodCondition(node)) {
                spockMethodCondition(node);
            } else if (target != null) {
                call(target.getDeclaringClass(), target.getName(), argumentsOf(node.getArguments()), node);
            } else if (node.getMethodAsString() != null
                    && node.getObjectExpression() instanceof ClassExpression owner) {
                call(owner.getType(), node.getMethodAsString(), argumentsOf(node.getArguments()), node);
            }
        }
        super.visitMethodCallExpression(node);
    }

    @Override
    public void visitStaticMethodCallExpression(StaticMethodCallExpression node) {
        if (node.getLineNumber() > 0) {
            call(node.getOwnerType(), node.getMethod(), argumentsOf(node.getArguments()), node);
        }
        super.visitStaticMethodCallExpression(node);
    }

    private static boolean isSpockMethodCondition(MethodCallExpression node) {
        return node.getObjectExpression() instanceof ClassExpression owner
                && owner.getType().getName().equals(SPOCK_RUNTIME)
                && SPOCK_METHOD_CONDITION.equals(node.getMethodAsString());
    }

    // Spock replaces a condition that is itself a call with a runtime check carrying owner, name and arguments,
    // each wrapped in a value-recorder call.
    private void spockMethodCondition(MethodCallExpression check) {
        var arguments = argumentsOf(check.getArguments());
        if (arguments.size() > SPOCK_CONDITION_ARGUMENTS
                && unrecorded(arguments.get(SPOCK_CONDITION_OWNER)) instanceof ClassExpression owner
                && unrecorded(arguments.get(SPOCK_CONDITION_METHOD)) instanceof ConstantExpression method
                && arguments.get(SPOCK_CONDITION_ARGUMENTS) instanceof ArrayExpression values) {
            var unwrapped = values.getExpressions().stream()
                    .map(GroovySourceFacts::unrecorded)
                    .toList();
            call(owner.getType(), method.getText(), unwrapped, check);
        }
    }

    private static Expression unrecorded(Expression expression) {
        if (expression instanceof MethodCallExpression recording
                && recording.getObjectExpression() instanceof VariableExpression
                && "record".equals(recording.getMethodAsString())
                && argumentsOf(recording.getArguments()).size() == 2) {
            return argumentsOf(recording.getArguments()).get(1);
        }
        return expression;
    }

    private static List<Expression> argumentsOf(Expression arguments) {
        return arguments instanceof TupleExpression tuple ? tuple.getExpressions() : List.of(arguments);
    }

    private void call(ClassNode type, String member, List<Expression> expressions, ASTNode node) {
        var values = expressions.stream()
                .map(argument -> new CompilerFacts.Argument(
                        argument.getType().getName(),
                        argument instanceof ConstantExpression literal && literal.isNullExpression()
                                ? CompilerFacts.ArgumentKind.BARE_NULL
                                : CompilerFacts.ArgumentKind.VALUE))
                .toList();
        facts.calls.add(new CompilerFacts.Call(type.getName(), member, values, position(node)));
    }

    @Override
    public void visitSwitch(SwitchStatement statement) {
        var selector = statement.getExpression();
        ClassNode inferred = selector.getNodeMetaData(StaticTypesMarker.INFERRED_TYPE);
        var type = closedType(inferred == null ? selector.getType() : inferred);
        if (type != null) {
            var covered = new HashSet<String>();
            for (var branch : statement.getCaseStatements()) {
                var expression = branch.getExpression();
                if (expression instanceof ClassExpression literal) {
                    covered.add(literal.getType().getName().replace('$', '.'));
                } else if (expression instanceof PropertyExpression access
                        && access.getObjectExpression() instanceof ClassExpression owner
                        && owner.getType().getName().replace('$', '.').equals(type.type())
                        && access.getPropertyAsString() != null) {
                    covered.add(access.getPropertyAsString());
                } else if (expression instanceof VariableExpression variable
                        && variable.getAccessedVariable() instanceof FieldNode field
                        && field.isEnum()) {
                    covered.add(field.getName());
                }
            }
            facts.dispatches.add(new CompilerFacts.Dispatch(
                    type, covered, statement.getDefaultStatement() != EmptyStatement.INSTANCE, position(statement)));
        }
        super.visitSwitch(statement);
    }

    private static CompilerFacts.@Nullable ClosedType closedType(ClassNode node) {
        var branches = new HashSet<String>();
        if (node.isEnum()) {
            node.getFields().stream()
                    .filter(FieldNode::isEnum)
                    .map(FieldNode::getName)
                    .forEach(branches::add);
        } else if (node.isSealed()) {
            node.getPermittedSubclasses()
                    .forEach(child -> branches.add(child.getName().replace('$', '.')));
        } else {
            return null;
        }
        return new CompilerFacts.ClosedType(node.getName().replace('$', '.'), branches);
    }

    private SourcePosition position(ASTNode node) {
        if (node.getLineNumber() < 1 || node.getColumnNumber() < 1) {
            throw new IllegalArgumentException("Missing Groovy source position in " + relativePath);
        }
        return new SourcePosition(
                relativePath, OptionalInt.of(node.getLineNumber()), OptionalInt.of(node.getColumnNumber()));
    }
}
