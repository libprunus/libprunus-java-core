package org.libprunus.core.plugin.buildlogic;

import com.google.errorprone.BugPattern;
import com.google.errorprone.VisitorState;
import com.google.errorprone.bugpatterns.BugChecker;
import com.google.errorprone.matchers.Description;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import java.util.List;
import javax.lang.model.element.ElementKind;
import org.jspecify.annotations.NullMarked;

@NullMarked
@BugPattern(
        summary = "Every declared enum constant needs an explicit switch label",
        severity = BugPattern.SeverityLevel.ERROR,
        linkType = BugPattern.LinkType.NONE,
        suppressionAnnotations = {})
public final class ExplicitEnumLabels extends BugChecker
        implements BugChecker.SwitchTreeMatcher, BugChecker.SwitchExpressionTreeMatcher {

    @Override
    public Description matchSwitch(SwitchTree tree, VisitorState state) {
        return coverage(tree.getExpression(), tree.getCases());
    }

    @Override
    public Description matchSwitchExpression(SwitchExpressionTree tree, VisitorState state) {
        return coverage(tree.getExpression(), tree.getCases());
    }

    private Description coverage(ExpressionTree selector, List<? extends CaseTree> cases) {
        var type = ASTHelpers.getType(selector);
        if (type == null) {
            return Description.NO_MATCH;
        }
        var owner = type.asElement();
        if (owner == null || owner.getKind() != ElementKind.ENUM) {
            return Description.NO_MATCH;
        }
        var missing = ASTHelpers.enumValues(owner);
        for (var branch : cases) {
            for (var label : branch.getLabels()) {
                if (label instanceof ConstantCaseLabelTree constant) {
                    var symbol = ASTHelpers.getSymbol(ASTHelpers.stripParentheses(constant.getConstantExpression()));
                    if (symbol != null
                            && symbol.getKind() == ElementKind.ENUM_CONSTANT
                            && owner.equals(symbol.getEnclosingElement())) {
                        missing.remove(symbol.getSimpleName().toString());
                    }
                }
            }
        }
        if (missing.isEmpty()) {
            return Description.NO_MATCH;
        }
        return buildDescription(selector)
                .setMessage("Missing explicit enum labels: " + String.join(", ", missing))
                .build();
    }
}
