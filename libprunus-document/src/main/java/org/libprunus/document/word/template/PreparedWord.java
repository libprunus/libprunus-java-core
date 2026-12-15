package org.libprunus.document.word.template;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.template.mapping.ValueConsumption;
import org.libprunus.document.word.inspection.ExternalRelationships;
import org.libprunus.document.word.markdown.content.ParsedMarkdown;
import org.libprunus.document.word.output.WordOutput;
import org.libprunus.document.word.packagefile.WordSpool;

final class PreparedWord implements AutoCloseable {
    public record Retention(
            long templateBytes,
            long expandedInputBytes,
            long planUnits,
            long plannedXmlUtf8Bytes,
            long markdownSourceCharacters) {}

    record Plan(
            XWPFDocument document,
            WordAnalysis.Analyzed analysis,
            WordValues.Ready values,
            WordRepeatPlan.Layout repeats,
            List<ParsedMarkdown> sections,
            BooleanSupplier stopped) {}

    private @Nullable WordSpool spool;
    private @Nullable Plan plan;
    private final ExternalRelationships relationships;
    private final Retention retention;
    private final ValueConsumption consumption;

    PreparedWord(
            WordSpool spool,
            Plan plan,
            ExternalRelationships relationships,
            Retention retention,
            ValueConsumption consumption) {
        this.spool = spool;
        this.plan = plan;
        this.consumption = consumption;
        this.relationships = relationships;
        this.retention = retention;
    }

    public ExternalRelationships externalRelationships() {
        return relationships;
    }

    public ValueConsumption consumption() {
        return consumption;
    }

    public Retention retention() {
        return retention;
    }

    public synchronized WordFill write(OutputStream out) throws IOException {
        Plan acquired = plan;
        if (acquired == null) throw new IllegalStateException("Word preparation already consumed or closed");
        plan = null;
        var stop = acquired.stopped();
        if (stop.getAsBoolean()
                || !WordFilling.apply(acquired.analysis(), acquired.values(), acquired.repeats(), stop)) {
            return new WordFill.Cancelled();
        }
        for (var section : acquired.sections()) {
            if (stop.getAsBoolean()) return new WordFill.Cancelled();
            section.appendBlocks();
        }
        return WordOutput.writeUnlessCancelled(acquired.document(), out, stop)
                ? new WordFill.Filled(consumption)
                : new WordFill.Cancelled();
    }

    @Override
    public synchronized void close() throws IOException {
        plan = null;
        if (spool != null) {
            spool.close();
            spool = null;
        }
    }
}
