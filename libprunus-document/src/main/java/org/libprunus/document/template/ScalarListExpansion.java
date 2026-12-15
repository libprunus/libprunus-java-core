package org.libprunus.document.template;

import java.util.List;
import java.util.function.Function;
import org.libprunus.document.template.TemplateValue.Scalar;

/** The same immutable item sequence drives prototype counts, placement and emission. */
public final class ScalarListExpansion {
    private ScalarListExpansion() {}

    public static TemplateValue.ScalarList text(List<String> items) {
        return expand(items, TemplateValue.Text::new);
    }

    public static TemplateValue.ScalarList markdown(List<String> items) {
        return expand(items, TemplateValue.Markdown::new);
    }

    private static TemplateValue.ScalarList expand(List<String> items, Function<String, Scalar> bind) {
        return new TemplateValue.ScalarList(items.stream().map(bind).toList());
    }
}
