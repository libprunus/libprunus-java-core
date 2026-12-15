package org.libprunus.document.spreadsheet;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.OfficeDocumentEditing;
import org.libprunus.document.OfficeDocumentEditing.Access;
import org.libprunus.document.OfficeDocumentEditing.Anchor;
import org.libprunus.document.OfficeDocumentEditing.Format;
import org.libprunus.document.OfficeDocumentEditing.Info;
import org.libprunus.document.OfficeDocumentEditing.Position;
import org.libprunus.document.OfficeDocumentEditing.Reason;
import org.libprunus.document.OfficeDocumentEditing.Rejected;
import org.libprunus.document.OfficeSemanticChanges;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Cell;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Detail;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Found;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Inspection;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Kind;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Lookup;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Marker;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Part;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Profile;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Property;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Reading;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Report;
import org.libprunus.document.spreadsheet.SpreadsheetDocuments.Unreadable;
import org.libprunus.document.spreadsheet.WorkbookScan.Visitor;
import org.libprunus.document.template.syntax.TemplateScanner;

// Every read view of a workbook, from one traversal whether it is held in memory or streamed.
final class WorkbookInspecting {
    private WorkbookInspecting() {}

    @FunctionalInterface
    private interface Traversal {
        void scan(Visitor visitor) throws IOException;
    }

    static Reading inspect(Inspection request) throws IOException {
        try (OfficeDocumentEditing file = OfficeDocumentEditing.open(request.source())) {
            return new Found(report(file, request));
        } catch (Rejected rejected) {
            return new Unreadable(rejected.refusal());
        }
    }

    static Report report(OfficeDocumentEditing file, Inspection request) throws IOException {
        boolean events = file.info().expandedBytes() > request.memoryThreshold();
        @Nullable Workbook book = events ? null : WorkbookChanges.open(file);
        try {
            return report(file, request, events, book);
        } finally {
            if (book != null) book.close();
        }
    }

    static Report report(OfficeDocumentEditing file, Inspection request, boolean events, @Nullable Workbook book)
            throws IOException {
        Lookup lookup = request.lookup();
        BooleanSupplier cancelled = request.source().limits().cancelled();
        Traversal traversal;
        if (book == null) {
            traversal = visitor -> SpreadsheetEvents.read(file, cancelled, new CellValues(), visitor);
        } else {
            Workbook loaded = book;
            traversal = visitor -> WorkbookScan.scan(loaded, new CellValues(), visitor);
        }
        List<String> names = sheetNames(book, traversal);
        var sheets = new WorkbookSheets(names, request.context().index());
        OptionalInt target =
                lookup.sheet().isPresent() ? sheets.ordinal(lookup.sheet().get()) : OptionalInt.empty();
        boolean needsSheet = switch (lookup.view()) {
            case SHEET, RANGE, CELL, AGGREGATE -> true;
            case WORKBOOK, SEARCH, METADATA, XML, DIFF -> false;
        };
        if ((lookup.sheet().isPresent() || needsSheet) && target.isEmpty()) throw new Rejected(Reason.ADDRESS);
        boolean addressed =
                lookup.view() == SpreadsheetDocuments.View.RANGE || lookup.view() == SpreadsheetDocuments.View.CELL;
        var area = addressed && book != null
                ? Optional.of(WorkbookChange.Context.area(
                        book, lookup.area().orElseThrow(() -> new Rejected(Reason.ADDRESS))))
                : Optional.<CellRangeAddress>empty();
        var results = new SheetResults(lookup, target);
        switch (lookup.view()) {
            case WORKBOOK, SHEET, RANGE, CELL, SEARCH, AGGREGATE -> traversal.scan(results);
            case METADATA, XML, DIFF -> {}
        }
        boolean first = request.context().index().equals(OfficeDocumentEditing.initial())
                && request.context().revision() == 0;
        Map<WorkbookSnapshots.Key, String> entries = Map.of();
        if (first || lookup.view() == SpreadsheetDocuments.View.DIFF) {
            entries = book == null
                    ? WorkbookSnapshots.collect(file, cancelled, new CellValues())
                    : WorkbookSnapshots.collect(book, new CellValues());
        }
        var needed = new LinkedHashSet<String>(WorkbookSnapshots.slots(entries));
        if (events) {
            for (var raw : results.raws()) {
                needed.addAll(WorkbookIdentities.cellSlots(
                        raw.sheet(), raw.address().getRow(), raw.address().getColumn()));
            }
        }
        for (var profile : results.profiles()) needed.add(WorkbookIdentities.sheetSlot(profile.sheet()));
        var extras = new ArrayList<ExtraProfile>();
        if (lookup.view() == SpreadsheetDocuments.View.WORKBOOK && book != null) {
            extras.addAll(WorkbookProfiles.extras(book));
            for (WorkbookInspecting.ExtraProfile extra : extras) needed.add(extra.slot());
        }
        var resolved = WorkbookIdentities.resolve(request.context().index(), WorkbookIdentities.Remap.same(), needed);
        var keyed = WorkbookSnapshots.keyed(entries, resolved);
        OfficeSemanticChanges baseline =
                first ? new OfficeSemanticChanges(keyed) : request.context().baseline();
        var profiles = new ArrayList<Profile>();
        for (var profile : results.profiles()) {
            profiles.add(new Profile(
                    resolved.handle(WorkbookIdentities.sheetSlot(profile.sheet())),
                    profile.name(),
                    profile.properties()));
        }
        for (WorkbookInspecting.ExtraProfile extra : extras) {
            profiles.add(new Profile(resolved.handle(extra.slot()), extra.name(), extra.properties()));
        }
        var cells = new ArrayList<Detail>();
        var anchors = book == null
                ? null
                : new WorkbookAnchors(book, resolved, request.context().revision(), cancelled);
        Optional<Position> rangeAnchor = Optional.empty();
        if (anchors != null && file.info().access() == Access.EDITABLE && area.isPresent()) {
            rangeAnchor = Optional.of(anchors.range(target.orElseThrow(), area.get()));
        }
        for (var raw : results.raws()) {
            Position position;
            var at = raw.address();
            if (anchors != null
                    && (!resolved.handles().containsKey(WorkbookIdentities.rowSlot(raw.sheet(), at.getRow()))
                            || !resolved.handles()
                                    .containsKey(WorkbookIdentities.columnSlot(raw.sheet(), at.getColumn())))) {
                position = anchors.range(raw.sheet(), WorkbookAnchors.single(at));
            } else {
                position = new Position(
                        resolved.cell(raw.sheet(), at.getRow(), at.getColumn()), SheetResults.content(raw.facts()));
            }
            cells.add(detail(file, lookup, position, raw));
        }
        List<Property> metadata = List.of();
        Optional<String> xml = Optional.empty();
        Optional<Integer> next = results.next();
        switch (lookup.view()) {
            case METADATA -> {
                if (book == null) throw new Rejected(Reason.ADDRESS);
                metadata = WorkbookMetadata.read(book);
            }
            case XML -> {
                var window = xml(file, book, lookup, target);
                xml = Optional.of(window.text());
                next = window.next();
            }
            case WORKBOOK, SHEET, RANGE, CELL, SEARCH, AGGREGATE, DIFF -> {}
        }
        List<OfficeSemanticChanges.Change> changes = List.of();
        if (lookup.view() == SpreadsheetDocuments.View.DIFF) {
            var window =
                    baseline.window(keyed, lookup.page().offset(), lookup.page().count());
            changes = window.changes();
            next = window.next();
        }
        return new Report(
                info(file.info(), events),
                resolved.index(),
                baseline,
                profiles,
                cells,
                lookup.view() == SpreadsheetDocuments.View.AGGREGATE ? results.buckets() : List.of(),
                metadata,
                xml,
                next,
                changes,
                rangeAnchor);
    }

    private static Info info(Info info, boolean events) {
        if (!events) return info;
        return new Info(
                info.format(),
                info.macroCapable(),
                info.hasMacros(),
                info.present(),
                Access.EVENT_READ_ONLY,
                info.expandedBytes());
    }

    static List<String> sheetNames(OfficeDocumentEditing file, long memoryThreshold, BooleanSupplier cancelled)
            throws IOException {
        if (file.info().expandedBytes() > memoryThreshold) {
            return sheetNames(null, visitor -> SpreadsheetEvents.read(file, cancelled, new CellValues(), visitor));
        }
        try (Workbook book = WorkbookChanges.open(file)) {
            return sheetNames(book, visitor -> {});
        }
    }

    private static List<String> sheetNames(@Nullable Workbook book, Traversal traversal) throws IOException {
        var names = new ArrayList<String>();
        if (book != null) {
            for (int ordinal = 0; ordinal < book.getNumberOfSheets(); ordinal++) names.add(book.getSheetName(ordinal));
            return names;
        }
        traversal.scan(new Visitor() {
            @Override
            public boolean wants(int ordinal, String sheetName) {
                names.add(sheetName);
                return false;
            }

            @Override
            public void book(boolean date1904) {}

            @Override
            public void sheet(WorkbookScan.SheetInfo sheet) {}

            @Override
            public void cell(WorkbookScan.CellFacts cell) {}

            @Override
            public void sheetEnd(WorkbookScan.SheetInfo sheet) {}
        });
        return names;
    }

    static Detail detail(OfficeDocumentEditing file, Lookup lookup, Position position, SheetResults.Raw raw) {
        var facts = raw.facts();
        String expected = SheetResults.content(facts);
        String address = raw.address().formatAsString();
        var value = SheetResults.projected(facts.value(), lookup.content());
        var properties = new ArrayList<>(raw.extra());
        properties.addAll(facts.properties().get());
        var markers = new ArrayList<Marker>();
        if (facts.value().kind() == Kind.STRING) {
            for (var marker : TemplateScanner.markers(facts.value().raw())) {
                markers.add(new Marker(address, marker.name(), marker.start(), marker.end()));
            }
        }
        return new Detail(
                position,
                raw.sheetName(),
                address,
                new Cell(
                        new Anchor(
                                raw.sheetName() + "!" + address, file.revision().digest(), expected),
                        value,
                        facts.origin(),
                        facts.formula(),
                        facts.comment()),
                properties,
                markers);
    }

    private record Window(String text, Optional<Integer> next) {}

    private static Window xml(OfficeDocumentEditing file, @Nullable Workbook book, Lookup lookup, OptionalInt target)
            throws IOException {
        if (file.revision().format() == Format.XLS) throw new Rejected(Reason.FORMAT);
        Part part = lookup.part().orElseThrow(() -> new Rejected(Reason.ADDRESS));
        String name = switch (part) {
            case WORKBOOK -> "xl/workbook.xml";
            case STYLES -> "xl/styles.xml";
            case SHARED_STRINGS -> "xl/sharedStrings.xml";
            case THEME -> "xl/theme/theme1.xml";
            case SHEET -> {
                if (book == null
                        || target.isEmpty()
                        || !(book.getSheetAt(target.getAsInt()) instanceof XSSFSheet sheet)) {
                    throw new Rejected(Reason.ADDRESS);
                }
                yield sheet.getPackagePart().getPartName().getName().substring(1);
            }
        };
        try (var zip = new ZipFile(file.path().toFile())) {
            var entry = zip.getEntry(name);
            if (entry == null) throw new Rejected(Reason.ADDRESS);
            try (var reader =
                    new BufferedReader(new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
                long skipped = reader.skip(Math.max(0, lookup.page().offset()));
                if (skipped < lookup.page().offset()) return new Window("", Optional.empty());
                int count = Math.max(0, lookup.page().count());
                char[] buffer = new char[count];
                int read = 0;
                while (read < count) {
                    int step = reader.read(buffer, read, count - read);
                    if (step < 0) break;
                    read += step;
                }
                boolean more = read == count && reader.read() >= 0;
                return new Window(
                        new String(buffer, 0, read),
                        more ? Optional.of(lookup.page().offset() + count) : Optional.empty());
            }
        }
    }

    record ExtraProfile(String slot, String name, List<Property> properties) {}
}
