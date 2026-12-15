package consumer;

import java.util.Optional;
import org.libprunus.document.rendering.RenderKind;
import org.libprunus.document.rendering.RenderResolution;
import org.libprunus.document.rendering.Renderings;
import org.libprunus.document.rendering.ScalarKind;
import org.libprunus.document.rendering.ScalarText;
import org.libprunus.json.JsonNumber;

public final class RenderingConsumer {
    private RenderingConsumer() {}

    public static void main(String[] arguments) {
        var resolved = (RenderResolution.Resolved) Renderings.resolve(ScalarKind.MULTI_LINE_TEXT, Optional.empty());
        assert resolved.kind() == RenderKind.MARKDOWN;
        assert ScalarText.number(new JsonNumber("1.20")).equals("1.20");
    }
}
