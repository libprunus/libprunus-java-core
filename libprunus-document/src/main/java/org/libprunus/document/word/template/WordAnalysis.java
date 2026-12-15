package org.libprunus.document.word.template;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.apache.poi.xwpf.usermodel.IBody;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.rendering.RenderingBudgets;
import org.libprunus.document.template.PlacedField;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;
import org.libprunus.document.template.TemplateRefusal;
import org.libprunus.document.template.syntax.FieldPlaces;
import org.libprunus.document.template.syntax.TemplateDeclaration;
import org.libprunus.document.template.syntax.TemplateField;
import org.libprunus.document.template.syntax.TemplateScan;
import org.libprunus.document.template.syntax.TemplateScanner;
import org.libprunus.document.template.syntax.TemplateSegment;
import org.libprunus.document.word.inspection.WordPlacementRefusal;
import org.libprunus.document.word.structure.WordLocation;
import org.libprunus.document.word.structure.WordStory;
import org.libprunus.document.word.structure.content.WordElement;
import org.libprunus.document.word.structure.content.WordMarkers;
import org.libprunus.document.word.structure.content.WordParagraphs;
import org.libprunus.document.word.structure.content.WordParagraphs.Container;
import org.libprunus.document.word.structure.content.WordParagraphs.Host;
import org.libprunus.document.word.structure.content.WordParagraphs.Site;
import org.libprunus.document.word.template.WordPlaceholders.Slot;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTP;

final class WordAnalysis {
    sealed interface Outcome permits Analyzed, Refused, Misplaced, MarkerLimit {}

    record MarkerLimit() implements Outcome {}

    record Placed(Site site, int[] runStarts, List<Slot> slots) {}

    record Hosted(XWPFParagraph host, WordUnits units, List<Placed> placed) {
        boolean hasSlots() {
            return placed.stream().anyMatch(each -> !each.slots().isEmpty());
        }
    }

    record Part(String name, WordParts.Extent extent, WordLocation location) {}

    record Analyzed(List<TemplateField> fields, List<Hosted> hosted, List<Part> parts) implements Outcome {
        Map<CTP, Hosted> hostedByXml() {
            Map<CTP, Hosted> byXml = new IdentityHashMap<>();
            hosted.forEach(each -> byXml.put(each.host().getCTP(), each));
            return byXml;
        }

        List<PlacedField<WordLocation>> placedFields() {
            return placedFields(false);
        }

        List<PlacedField<WordLocation>> placedFields(boolean offsets) {
            FieldPlaces<WordLocation> places = new FieldPlaces<>();
            for (Hosted each : hosted) {
                for (Placed placed : each.placed()) {
                    for (Slot slot : placed.slots()) {
                        if (slot instanceof WordPlaceholders.Placeholder placeholder) {
                            var location = placed.site().location();
                            places.add(
                                    placeholder.marker(),
                                    offsets ? location.at(placeholder.marker().start()) : location);
                        }
                    }
                }
            }
            return places.place(fields);
        }
    }

    record Refused(TemplateDeclaration.Refusal refusal, WordLocation location) implements Outcome {}

    record Misplaced(WordPlacementRefusal reason, WordLocation location) implements Outcome {}

    private final TemplateDeclaration declaration = TemplateDeclaration.create();
    private final List<Hosted> hosted = new ArrayList<>();
    private final List<Part> parts = new ArrayList<>();
    private @Nullable Site opening;
    private final Map<IBody, WordParagraphs.Wrappers> bodies = new IdentityHashMap<>();
    private final Map<CTP, WordLocation> locations = new IdentityHashMap<>();

    private final TemplateSyntax syntax;

    private final TemplateScanner.MarkerBudget markersBudget;

    private WordAnalysis(TemplateSyntax syntax, int maximumMarkers) {
        this.syntax = syntax;
        this.markersBudget = new TemplateScanner.MarkerBudget(maximumMarkers);
    }

    static Outcome of(XWPFDocument document) {
        return of(document, TemplateSyntax.SCALAR_LIST);
    }

    static Outcome of(XWPFDocument document, TemplateSyntax syntax) {
        return of(document, syntax, RenderingBudgets.DEFAULT.markers());
    }

    static Outcome of(XWPFDocument document, TemplateSyntax syntax, int maximumMarkers) {
        return new WordAnalysis(syntax, maximumMarkers).run(WordParagraphs.hosts(document));
    }

    private Outcome run(List<Host> hosts) {
        for (Host host : hosts) {
            if (host instanceof Host.Paragraph paragraph) {
                locations.put(paragraph.paragraph().getCTP(), paragraph.location());
            }
        }
        boolean bodyClosed = false;
        for (Host host : hosts) {
            if (host.location().story() != WordStory.BODY && !bodyClosed) {
                bodyClosed = true;
                Optional<Outcome> unclosed = unclosedPart();
                if (unclosed.isPresent()) {
                    return unclosed.get();
                }
            }
            Outcome failure = visit(host);
            if (failure != null) {
                return failure;
            }
        }
        return bodyClosed ? analyzed() : unclosedPart().orElseGet(this::analyzed);
    }

    private Optional<Outcome> unclosedPart() {
        return declaration
                .finish()
                .map(refusal -> new Refused(refusal, openingSite().location()));
    }

    private Outcome analyzed() {
        return new Analyzed(declaration.fields(), hosted, parts);
    }

    private boolean partOpen() {
        return declaration.finish().isPresent();
    }

    private Site openingSite() {
        return Objects.requireNonNull(opening);
    }

    private @Nullable Outcome visit(Host host) {
        return switch (host) {
            case Host.UnsupportedBlock unwalked ->
                new Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, unwalked.location());
            case Host.Paragraph walked -> visit(walked);
        };
    }

    private @Nullable Outcome visit(Host.Paragraph host) {
        if (WordMarkers.inUnsupportedContainer(host.paragraph().getCTP())) {
            return new Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, host.location());
        }
        WordUnits units = WordUnits.of(host.paragraph());
        List<Placed> placed = new ArrayList<>();
        for (WordUnits.Unit unit : units.units()) {
            Site site = new Site(host.paragraph(), host.location(), containerOf(host, unit.role()));
            Outcome failure = visit(site, unit.runs(), placed);
            if (failure != null) {
                return failure;
            }
        }
        hosted.add(new Hosted(host.paragraph(), units, placed));
        return null;
    }

    private @Nullable Outcome visit(Site site, List<XWPFRun> runs, List<Placed> placed) {
        WordRunText.Spans spans = WordRunText.spans(runs);
        String text = spans.text();
        List<TemplateSegment> segments = List.of();
        @Nullable TemplateRefusal lexical = null;
        TemplateScan scan = TemplateScanner.scan(text, syntax, markersBudget);
        switch (scan) {
            case TemplateScan.Scanned scanned -> segments = scanned.segments();
            case TemplateScan.Limited limited -> segments = limited.before();
            case TemplateScan.Malformed malformed -> {
                lexical = malformed.reason();
                segments = malformed.before();
            }
        }
        List<TemplateSegment.Marker> markers = new ArrayList<>();
        for (TemplateSegment segment : segments) {
            if (segment instanceof TemplateSegment.Marker marker) {
                markers.add(marker);
            }
        }
        List<Slot> slots = WordPlaceholders.slots(text, segments);
        if (WordPlaceholders.enclosesContent(runs, spans.starts(), slots)) {
            return new Misplaced(WordPlacementRefusal.MARKER_ENCLOSES_CONTENT, site.location());
        }
        placed.add(new Placed(site, spans.starts(), slots));
        for (TemplateSegment.Marker marker : markers) {
            Outcome failure = declare(site, marker);
            if (failure != null) {
                return failure;
            }
        }
        if (lexical != null) {
            return new Refused(TemplateDeclaration.Refusal.lexical(lexical), site.location());
        }
        if (scan instanceof TemplateScan.Limited) return new MarkerLimit();
        return placement(site, segments, markers);
    }

    private static Container containerOf(Host.Paragraph host, WordUnits.Role role) {
        return switch (role) {
            case WHOLE -> host.container();
            case CONTROL_CONTENT -> Container.CONTENT_CONTROL;
            case HYPERLINK_CONTENT -> Container.HYPERLINK;
            case STRETCH -> host.container() == Container.FLOW ? Container.SHARED_WITH_INLINE : host.container();
        };
    }

    private @Nullable Outcome declare(Site site, TemplateSegment.Marker marker) {
        Outcome misplaced = misplacement(site, marker.kind());
        if (misplaced != null) {
            return misplaced;
        }
        Optional<TemplateDeclaration.Refusal> refusal = declaration.add(marker);
        if (refusal.isPresent()) {
            return new Refused(refusal.get(), site.location());
        }
        if (marker.kind() == TemplateSegment.Kind.PART_START) {
            opening = site;
        }
        return null;
    }

    private @Nullable Outcome misplacement(Site site, TemplateSegment.Kind kind) {
        boolean outsideBody = site.location().story() != WordStory.BODY;
        boolean inControl = site.container().enclosed();
        return switch (kind) {
            case TEXT, SCALAR_LIST -> null;
            case PART_START ->
                outsideBody
                        ? new Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, site.location())
                        : inControl ? new Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, site.location()) : null;
            case PART_END ->
                outsideBody
                        ? new Misplaced(WordPlacementRefusal.PART_NOT_ALLOWED_HERE, site.location())
                        : inControl && partOpen()
                                ? new Misplaced(
                                        WordPlacementRefusal.PART_SPANS_CONTAINERS,
                                        openingSite().location())
                                : null;
        };
    }

    private @Nullable Outcome placement(
            Site site, List<TemplateSegment> segments, List<TemplateSegment.Marker> markers) {
        TemplateSegment.@Nullable Marker partMarker = null;
        TemplateSegment.@Nullable Marker listMarker = null;
        for (TemplateSegment.Marker marker : markers) {
            if (marker.kind() == TemplateSegment.Kind.SCALAR_LIST) {
                if (listMarker != null)
                    return new Misplaced(WordPlacementRefusal.MULTIPLE_LIST_MARKERS, site.location());
                listMarker = marker;
            } else if (marker.kind() != TemplateSegment.Kind.TEXT) {
                partMarker = marker;
            }
        }
        if (listMarker != null) {
            if (site.container() != Container.FLOW || partMarker != null) {
                return new Misplaced(WordPlacementRefusal.LIST_PROTOTYPE_NOT_SUPPORTED, site.location());
            }
            parts.add(new Part(listMarker.name(), new WordParts.ListParagraph(site.paragraph()), site.location()));
            return null;
        }
        if (partMarker == null) {
            return null;
        }
        if (site.container() == Container.SHARED_WITH_INLINE
                || markers.size() > 1
                || !onlyBlankText(segments)
                || !WordElement.holdsOnlyText(site.paragraph().getCTP())) {
            return new Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, site.location());
        }
        return partMarker.kind() == TemplateSegment.Kind.PART_END ? closePart(site, partMarker) : null;
    }

    private @Nullable Outcome closePart(Site site, TemplateSegment.Marker marker) {
        Site start = openingSite();
        WordParts.Extent extent =
                WordParts.locate(new WordParts.Markers<>(start.paragraph(), site.paragraph()), bodies);
        if (extent == null) {
            return new Misplaced(WordPlacementRefusal.PART_SPANS_CONTAINERS, start.location());
        }
        if (extent instanceof WordParts.Rows rows) {
            Outcome refusal = markerRow(rows.markers().start(), start);
            if (refusal == null) {
                refusal = markerRow(rows.markers().end(), site);
            }
            if (refusal != null) {
                return refusal;
            }
        }
        if (extent instanceof WordParts.SingleRow single
                && !WordParts.outsideSpanHoldsOnly(
                        single.row(), new WordParts.Markers<>(start.paragraph(), site.paragraph()))) {
            return new Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, start.location());
        }
        parts.add(new Part(marker.name(), extent, start.location()));
        return null;
    }

    private @Nullable Outcome markerRow(XWPFTableRow row, Site marker) {
        Outcome inControl = markerInControl(row);
        if (inControl != null) {
            return inControl;
        }
        return WordParts.rowHoldsOnly(row, marker.paragraph())
                ? null
                : new Misplaced(WordPlacementRefusal.PART_MARKER_NOT_ALONE, marker.location());
    }

    // A marker row is replaced by the copies, so what its inline controls hold is never filled.
    private @Nullable Outcome markerInControl(XWPFTableRow row) {
        for (XWPFParagraph paragraph : WordParagraphs.paragraphsOf(row)) {
            if (WordMarkers.inInlineControl(paragraph.getCTP())) {
                return new Misplaced(WordPlacementRefusal.MARKER_IN_UNSUPPORTED_CONTAINER, locationOf(paragraph));
            }
        }
        return null;
    }

    private WordLocation locationOf(XWPFParagraph paragraph) {
        return Objects.requireNonNull(locations.get(paragraph.getCTP()));
    }

    private static boolean onlyBlankText(List<TemplateSegment> segments) {
        for (TemplateSegment segment : segments) {
            if (segment instanceof TemplateSegment.Literal literal
                    && !literal.text().isBlank()) {
                return false;
            }
        }
        return true;
    }
}
