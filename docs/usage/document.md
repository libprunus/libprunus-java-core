# Text and Word templates

`libprunus-document` fills placeholders in plain-text and Word (`.docx`) templates, and turns Markdown into a Word document.
Filling replaces the template markers. Use a Markdown value to render plain text in a text template or apply formatting in a Word template.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.document)
}
```

It depends on `libprunus-file` and Apache POI 6.0.0 (`poi-ooxml` with `poi-ooxml-full`).
Markdown supports GFM, plus commonmark-java's footnote extension.
Its runtime dependencies include commonmark-java 0.33.0 and its tables, strikethrough, autolink, task-list and footnote
extensions. The autolink extension brings in autolink-java transitively.

When launching on the Java module path, include the runtime dependencies of Document. Apache POI 6.0.0 requires
Commons Math 3.6.1 as the automatic module `commons.math3`. Gradle's inferred module path omits that jar, so include
it explicitly when building the launch module path.

## Scalar rendering intent

In `libprunus-document-rendering`, `Renderings.resolve(kind, intent)` uses scalar classification by
default. An empty intent selects Markdown for `MULTI_LINE_TEXT` and plain text for every other kind.
Explicit `TEXT` selects plain text for every kind. Explicit `MARKDOWN` selects Markdown for
`MULTI_LINE_TEXT` and returns `InvalidIntent` for every other kind. Passing
`Renderings.IntentPolicy.SCALAR_CLASSIFICATION` explicitly applies the same rule.

Choose `Renderings.IntentPolicy.INTENT_OR_TEXT` to honor either explicit intent for every scalar kind
and use plain text when the intent is empty.

```java
ScalarKind declaredKind = ScalarKind.ONE_LINE_TEXT;
Optional<RenderIntent> requestedIntent = Optional.of(RenderIntent.MARKDOWN);
RenderResolution resolution = Renderings.resolve(
        declaredKind, requestedIntent, Renderings.IntentPolicy.INTENT_OR_TEXT);
```

For Word templates, use `TemplateValues.Builder.markdown(name, markdown)` to apply Markdown formatting.

## Template syntax

| Marker | Meaning |
| --- | --- |
| `{{name}}` | A text field. |
| `{{#name}}` ... `{{/name}}` | A repeated part. Inside it, `{{x}}` names a field of each item. Parts do not nest. |
| `\{{` | A literal `{{`. |

- **Names.**
  - Surrounding ASCII spaces are trimmed.
  - A name may hold any characters except `{`, `}` and control characters, up to 256 UTF-16 chars.
  - Brackets are part of the name. For example, `{{items[]}}` matches the scalar value supplied with `text("items[]", value)`.
  - One name used with two shapes is refused.
- **Refusals.** A template that does not parse is refused with a `TemplateRefusal`. The earliest fault wins.
- **Standalone part markers.** In text templates, a line holding only a part marker is removed together with its line break.

## Values

```java
TemplateValues values = TemplateValues.builder()
        .text("customer", "Example Ltd")
        .markdown("summary", "Delivered **on time**.")
        .part("lines", List.of(
                TemplateValues.builder().text("item", "Paper, A4").text("quantity", "12").build()))
        .build();
```

- **Matching.** Every declared field needs exactly one value of a compatible kind, and extra values are refused.
  - A text field takes `text` or `markdown`.
  - A part takes `part`, and each item is matched against the part's fields.
  - The fill result reports a mismatch as `Unfilled`. A text fill returns a `TemplateValueMismatch` reason and a Word fill returns a `WordValueRefusal` reason. Direct filling also bounds value text to 65,536 UTF-16 units per scalar and 1,048,576 across all values.
- **Order of mismatches.** A missing value takes precedence over an undeclared extra value, then a value of the wrong kind. For the same reason, the earliest field in declaration order and item order wins. Extras follow the order they were supplied.
- **Display paths.** A mismatch names the value as `name`, or `part[index].field` with a 0-based index. The path is for display; branch on the reason.
- **Text templates.** Plain values are written as supplied. Markdown values are parsed and rendered as plain text.

## Results, not exceptions

Template and value refusals are returned as results. Invalid text template arguments and a non-positive `maximumOutputBytes` throw `IllegalArgumentException`. The five [Markdown budgets](#markdown-budgets) allow zero.

## Text templates

```java
import org.libprunus.document.text.output.TextFill;
import org.libprunus.document.text.output.TextInspection;
import org.libprunus.document.text.output.TextLimits;
import org.libprunus.document.text.output.TextTemplates;

TextLimits limits = TextLimits.builder()
        .maximumOutputBytes(1024 * 1024)
        .build();

TextInspection inspection = TextTemplates.inspect(template);
TextFill fill = TextTemplates.fill(template, values, limits);
```

Build `TextLimits` with its builder. `maximumOutputBytes` defaults to 4 MiB and must be positive. The limit bounds the UTF-8 size of the complete output before the filled string is produced.

- `inspect` returns:
  - `Declared(fields)`, with the fields in order of first appearance. Each field is a `PlacedField` that lists where its markers start, as `TemplatePosition(line, column)`, in document order. A field used twice is placed twice, and the number of places is the number of uses. A part is placed at its start markers. The fields inside a part are placed at their markers inside it, apart from any top-level field of the same name.
  - `Refused(reason, marker, line, column)`, which points at the offending `{{`. Both numbers are 1-based and count UTF-16 chars. `marker` is a `RefusedMarker`, which gives the names involved, trimmed as field names are:
    - `Unnamed` for a marker whose name cannot be read (`EMPTY_NAME`, `NAME_TOO_LONG`, `INVALID_NAME_CHARACTER`, `UNCLOSED_MARKER`);
    - `Named(name)` for `UNCLOSED_PART` (the part never closed, reported at its start marker), `UNEXPECTED_PART_END` and `CONFLICTING_FIELD`;
    - `InOpenPart(name, openPart)` for `MISMATCHED_PART_END` and `NESTED_PART`, where `openPart` is the part still open.
  - `Limited(limit)` when the template exceeds its source or marker limit.
- `fill` returns:
  - `Filled(text)`;
  - `Unfilled(TemplateValueMismatch, value)`;
  - `Refused(reason, marker, line, column)`;
  - `Limited(limit)` for a template or expansion limit. For a Markdown value, exceeding either the per-value or total source budget yields `Unfilled(VALUE_TOO_LONG, value)`. Exceeding the node budget yields `Limited(NODE_LIMIT)`. Excess nesting or table work yields `Limited(MARKDOWN_STRUCTURE)`.
  - `TooLarge()` when the filled text would exceed `maximumOutputBytes`.
  - `InvalidUnicode()` when the emitted text contains malformed UTF-16.
- The template is checked first, followed by value matching, Markdown limits, and the output byte limit.
- Text filling uses the default Markdown budgets when the builder omits `markdownLimits`. Pass `MarkdownLimits` to set a different budget. Each Markdown value is parsed once per item even when its marker appears more than once.

### Markdown budgets

`MarkdownLimits.builder()` starts with these defaults. Each setter accepts zero or a positive value of its declared type. A negative value throws `IllegalArgumentException` and leaves the previous setting in place. Zero allows no units of that kind. The other budgets still apply.

| Setter | Default | What it counts | At zero |
| --- | ---: | --- | --- |
| `maximumSourceCharacters(int)` | 65,536 | UTF-16 units in one Markdown value after removing one leading U+FEFF. | Only an empty source after that removal fits. |
| `maximumTotalCharacters(long)` | 1,048,576 | The sum of those source lengths in one operation, counting each parse. | Every source must have zero counted units. |
| `maximumNesting(int)` | 32 | Simultaneously open block quotes and lists, and separately the depth of inline elements with content, such as emphasis and links. | Flat plain text fits. A block quote, list or emphasis around text exceeds the limit. |
| `maximumNodes(long)` | 262,144 | Syntax nodes in one parsed tree, including its root. | Even an empty document needs a root and exceeds the limit. |
| `maximumTableCells(long)` | 262,144 | Table work across the operation, including padding for short rows. | Ordinary text fits. Any positive estimate of table work exceeds the limit. |

For example, `MarkdownLimits.builder().maximumSourceCharacters(100_000).build()` raises the per-value Markdown budget. Pass the result to `TextLimits.Builder.markdownLimits` or `WordLimits.Builder.markdownLimits`. The separate limits on values during matching still apply.

Source length, table work and block nesting are checked before parsing. The table estimate counts each run of nonblank lines with a candidate delimiter row. It multiplies the number of lines by the width of the widest such row. Each run and each parsed table must also fit the smaller of the cell budget and `Integer.MAX_VALUE`.

Omitting `maximumNesting` keeps the structural limit at 32 and the library's open-block and inline parser settings at 512 each. Setting `maximumNesting` explicitly, even to 32, makes the library derive both parser settings from that depth. The same choice applies with and without tables.

The inline estimate alone cannot cause a nesting refusal. The parsed structure decides. A lone `[` fits at depth zero, and `*one* *two*` fits at depth one because the spans are siblings. When a node exceeds both the node and nesting budgets during tree inspection, the node limit takes precedence. A refused value produces no partial result.

[MarkdownParsing](../../libprunus-document/src/main/java/org/libprunus/document/markdown/MarkdownParsing.java) uses the settings described in `commonmark-java@0.33.0` under `commonmark/src/main/java/org/commonmark/parser/Parser.java` and `commonmark-ext-gfm-tables/src/main/java/org/commonmark/ext/gfm/tables/TablesExtension.java`.

## Word templates

```java
import org.libprunus.document.word.inspection.WordInspection;
import org.libprunus.document.word.inspection.WordLimits;
import org.libprunus.document.word.template.WordFill;
import org.libprunus.document.word.template.WordTemplates;

WordLimits limits = WordLimits.builder()
        .maximumTemplateBytes(10L * 1024 * 1024)
        .maximumExpandedBytes(64L * 1024 * 1024)
        .maximumPackageEntries(1_000)
        .maximumNesting(8)
        .maximumValueCharacters(100_000)
        .maximumItems(10_000)
        .build();

WordInspection inspection = WordTemplates.inspect(templateStream, limits);
WordFill fill = WordTemplates.fill(templateStream, values, limits, out);
```

### Limits

The six required limits must be set and positive.

| Limit | Bounds |
| --- | --- |
| `maximumTemplateBytes` | The template's size, checked while it is copied to a temp file. |
| `maximumExpandedBytes` | The unpacked size of the package. |
| `maximumPackageEntries` | The number of entries in the package. |
| `maximumNesting` | Bounds Markdown nesting when `WordLimits.Builder.markdownLimits` is omitted. This Word setting must always be positive. |
| `maximumValueCharacters` | Each value before parsing, including the characters contributed by copied footnotes. With the Markdown selector omitted, this also bounds the value's tables and copied table cells. |
| `maximumItems` | All copies a fill makes: the items of every part, counted once per place the part appears in the template. |

- **The only input.** `WordLimits` is the only limit a caller sets for Word. It derives the `libprunus-file` check from itself:
  - `maximumExpandedBytes` is passed through unchanged;
  - `maximumPackageEntries` becomes `maximumMembers`;
  - nesting depth and the JSON limits are fixed at 1, because a Word package is entered once and holds no JSON to check.
- **XML depth.** Word package inspection uses the platform parser's positive depth limit capped at 128. If the parser reports no limit, the default is 128. Set `maximumOfficeXmlDepth(int)` on the Word builder to raise or lower the inspection limit. XML that exceeds the inspection depth is `Rejected(TOO_COMPLEX)`. The platform parser must also support the depth used by Word parts.
- **Embedded objects.** An object embedded in the template, such as a spreadsheet under `word/embeddings/`, is not unpacked or checked.
  - Its bytes count towards `maximumExpandedBytes`, and it counts as one package entry.
  - It is kept unchanged by `fill`.

### Checks before POI opens the template

- The template is copied to a temp file, which is deleted on every path. Where the file system supports POSIX permissions, the file is readable and writable by its owner only.
- `libprunus-file` checks it as a Word document; see [file.md](file.md).
- POI opens it after the package check matches. If POI cannot parse a part, including core, extended, or custom document properties, `inspect` and `fill` return `Rejected(NOT_A_WORD_DOCUMENT)` before writing. Other failures propagate to the caller.
- Filling refuses external relationships other than hyperlinks with `Rejected(EXTERNAL_RELATIONSHIP_NOT_ALLOWED)`.

### Results

`WordInspection` is one of:

- `Declared(fields, externalRelationships)`. Each field place identifies the paragraph that holds the marker. The result also lists external relationship types in package order in `externalRelationships().types()`.
- `Refused(TemplateRefusal, RefusedMarker, WordLocation)`, with the marker named as for text templates
- `Misplaced(WordPlacementRefusal, WordLocation)`
- `Rejected(WordRejection)`
- `Cancelled()` if the current thread is interrupted during inspection.

`WordFill` is one of:

- `Filled`
- `Unfilled(WordValueRefusal, value)`
- `Refused(TemplateRefusal, RefusedMarker, WordLocation)`
- `Misplaced(WordPlacementRefusal, WordLocation)`
- `Rejected(WordRejection)`
- `ExpansionLimit()` if the planned output exceeds the Word expansion budget.
- `Cancelled()` if the current thread is interrupted during filling.

`Filled` certifies a complete document. If the thread is interrupted while writing, `Cancelled` can leave partial bytes in `out`. Keep the destination private until filling succeeds and discard it on cancellation or `IOException`. A value containing a character that XML 1.0 cannot store yields `UNSTORABLE_CHARACTER`.

### Locations

`WordLocation(story, storyNumber, paragraph)` points where Word shows the paragraph:

| `story` | `storyNumber` |
| --- | --- |
| `BODY` | 1 |
| `HEADER_DEFAULT`, `HEADER_FIRST`, `HEADER_EVEN`, and the same for `FOOTER_*` | The 1-based section using that header or footer, the first when several share it. 0 when no section uses it. |
| `FOOTNOTE`, `ENDNOTE`, `COMMENT` | The 1-based note or comment. |

`paragraph` is 1-based within the story, table cells included.

### Output

The same template and values give byte-identical output. Zip entry times are fixed, and the library writes no current time into the document properties.

### Where markers may sit

- **Placeholders.**
  - They are read in body paragraphs, table cells, headers, footers, content controls and hyperlinks.
  - A placeholder may span runs, as Word often splits them. The replacement takes the formatting of the run where `{{` starts.
  - A placeholder inside a template hyperlink is filled inside the link.
- **Parts.**
  - They work in the body and in table cells only.
  - Each part marker needs a paragraph of its own. Besides the marker, the paragraph may hold only blank text, bookmarks and proofing marks: no picture, field, tab, break, control or hyperlink.
  - A part repeats the content between its markers. When the markers sit in table rows, it repeats the rows.
  - When both markers sit in one table row, the row is repeated; its cells outside the markers may hold only blank text.
  - A part wholly inside one block content control is refused (`PART_SPANS_CONTAINERS`).
- **Unsupported places.**
  - A marker anywhere the library does not fill is refused (`MARKER_IN_UNSUPPORTED_CONTAINER`), never skipped silently. That includes text boxes, tracked changes, simple fields, smart tags, custom XML, footnotes, endnotes and comments.
  - Deleted text and field codes count as places a marker can sit, so a marker there is refused too.
  - A marker cannot span such a place: `{{na` before it and `me}}` after it do not form a marker.
  - A marker split across runs may enclose only text: a tab, break, picture, field or note reference inside it is refused (`MARKER_ENCLOSES_CONTENT`).
  - Text there is left exactly as written, `\{{` included.

### Markdown values

A Markdown value follows GFM, plus commonmark-java's footnote extension. Each construct becomes its Word equivalent, using the template's styles, looked up by name (`heading 1`, `Quote`, `HTML Code`, `Table Grid`, `Hyperlink`, `footnote reference`, `footnote text` and so on).

If you omit `WordLimits.Builder.markdownLimits`, Word starts with the [Markdown defaults](#markdown-budgets). It caps both the per-value source budget and the table cell budget at `maximumValueCharacters`. It caps structural depth at the Word `maximumNesting` and keeps both parser defaults. The example above therefore allows eight levels of nesting.

If you supply a `MarkdownLimits`, Word uses its five budgets as supplied. For example, `MarkdownLimits.builder().build()` selects depth 32 with both parser defaults, even with the Word limit of eight. Calling `maximumNesting(32)` on the Markdown builder selects the same structural depth with parser settings derived from it. To allow zero nesting, set `maximumNesting(0)` on the Markdown builder and keep the Word setting positive.

Word still checks each value against `maximumValueCharacters` before parsing. The cumulative Markdown budgets cover all Markdown values in the fill, including fields of repeated items. Word reports excess source or table work as `VALUE_TOO_LONG`, excess nesting as `NESTING_TOO_DEEP` and excess nodes as `NODE_LIMIT`. The reason appears in `Unfilled(reason, value)` for a fill or `Unconverted(reason)` for conversion.

- **Styles.**
  - A missing heading style is added once, named `heading N`: bold, kept with the next paragraph, outline level
    N-1, and 16, 13, 12, 11, 10 and 10 pt for levels 1 to 6, with no colour, font or spacing of its own.
  - Any other missing style falls back to direct formatting. Without a `footnote reference` style the footnote mark is raised; a missing `Hyperlink` or `footnote text` style adds no formatting.
- **Blocks.** Headings, paragraphs, lists, block quotes, code blocks, tables and thematic breaks.
  - A code block's info string is metadata (CommonMark §4.5) and is not written.
  - A task item starts with `☐` or `☒` and a space (GFM §5.3).
  - The separator must have at least as many columns as the header. The header sets the table width.
    Cells past the header's column count are ignored (GFM §4.10). A table ends at the first blank line or the start of another block (GFM §4.10), or at a pipe-only line (commonmark-java 0.33.0, `commonmark-ext-gfm-tables/src/main/java/org/commonmark/ext/gfm/tables/internal/TableBlockParser.java`). Any other line directly after it is another row.
  - The [Markdown table budget](#markdown-budgets) covers the empty cells used to pad short rows. The parser applies the per-table cap even when the cumulative budget is larger than `Integer.MAX_VALUE`.
  - Link reference definitions produce no output (CommonMark §4.7).
- **Inlines.** Emphasis, strong emphasis, strikethrough, code spans and line breaks.
  - A soft line break is a space; a hard line break (two trailing spaces or a backslash) is a Word line break (CommonMark §6.7, §6.8).
  - Raw HTML, inline or block, is written as literal text. Word has no HTML to render.
- **Links.** Inline links, reference links and autolinks use the allowed protocols http, https, mailto, irc, ircs and xmpp. [MarkdownLinkTargets](../../libprunus-document/src/main/java/org/libprunus/document/markdown/MarkdownLinkTargets.java) defines the allowed schemes. Word also writes hyperlinks for relative addresses, protocol-relative addresses and fragments. The commonmark-java URL sanitizer strips leading and trailing HTML spaces. Empty and rejected destinations leave the link text in the document without a hyperlink. Word percent-encodes characters as needed to write a URI, and a link title becomes the hyperlink's tooltip.
  - Word cannot nest hyperlinks, so a link inside a template hyperlink is written as its words only.
- **Images.** Only the alt text is written (CommonMark §6.4). Nothing is fetched.
- **Footnotes.** A footnote reference becomes a Word footnote, numbered by Word, holding its definition's content, blocks included.
  - Each reference makes its own footnote. Each additional reference counts the definition's characters against `maximumValueCharacters`. The extra table cells count against the selected cumulative table budget, or against `maximumValueCharacters` when the selector is omitted.
  - Word cannot hold a footnote inside a footnote, so a reference inside a definition is written as its source text.
  - A definition nothing refers to produces no output. A reference with no definition stays text.
  - Headers and footers cannot hold a footnote reference, so a value that would write a footnote there is `Unfilled(FOOTNOTES_OUTSIDE_BODY, field)`. Placeholders in notes and comments are already refused (see "Where markers may sit").
- **Source.** The first leading U+FEFF is an encoding signature and is dropped; any later one is text. There is no front-matter handling; a caller whose values carry front matter removes it first.
- **Nesting.** A list item counts with its list as one level. Word numbering supports up to nine list levels, even when the selected Markdown depth is higher.
- **Where a value may go.**
  - A value with only inline content may sit anywhere.
  - A value with blocks (paragraphs, lists, tables, quotes, code) needs a paragraph of its own: `BLOCKS_NOT_ALONE` otherwise. The paragraph's other content follows the same rule as a part marker's.

## Markdown to Word

```java
import org.libprunus.document.word.WordDocuments;
import org.libprunus.document.word.markdown.WordConversion;

WordConversion conversion = WordDocuments.fromMarkdown(markdown, limits, out);
```

- It starts from a blank document. To convert into a template's layout, give the template a placeholder and `fill` it with the Markdown value.
- **Results.** Conversion from a blank document returns `Converted`, `Unconverted(WordValueRefusal)`, `ExpansionLimit`, or `Cancelled`. `Converted` certifies a complete document. Cancellation while writing can leave partial bytes in `out`. Keep the destination private until conversion succeeds and discard it on cancellation or `IOException`.
- **Rules.** The same Markdown rules, limits and byte-identical output apply.

## ZIP archives

Use `ArchiveNames.regular` to take the final `/`-separated segment of each logical name. Use `ArchiveNames.export`
to build names from stems and registered single-segment suffixes such as `.txt`. Export naming replaces separators
and control characters in the stem with `_` and numbers collisions in input order. Each resulting segment fits in
255 UTF-8 bytes, including any number and suffix. Both methods refuse Windows device names, colons, and dots or
spaces at the end of a name or immediately before an extension.

Supply a stable `ArchiveNameComparison` and construct `new ArchiveNames.Budget(maximumNames, maximumCandidates, cancelled)`.
The two limits are nonnegative. Numbering resumes from the last number tried for the same stem and suffix.
A missing comparison key or a repeated numbered key yields `NAME_COMPARISON_UNPROVABLE`. If a candidate cannot
fit with a nonempty stem prefix, the result is `INVALID_NAME`. Exhausting the candidate budget yields
`NAME_WORK_LIMIT`. `ArchiveNaming.Named` contains the entire batch in order. A refusal or cancellation yields no batch.

Pass the batch and a same-order list of `ZipMember` streams to `ZipRequest.builder()`. Give each member its exact
byte length. Build `ZipLimits` with the same member count used for `maximumNames` and an explicit
`maximumInputBytes`. Pass the cancellation supplier used for naming and a `ZipProtection` mode. The ZIP writer checks that the batch lengths match and that member counts and sizes are within limits
before compression. It reads each member to its stated length and then probes for EOF. Every entry uses the local
ZIP timestamp `2000-01-01 00:00:00`.

Only `ZipResult.Written` certifies a complete archive. Keep the destination private until then and discard it on
refusal, cancellation, or `IOException`. The caller owns the member streams, destination, and any password array.
The protected modes use the default encrypted writer policy, which requires a nonempty password.

The `org.libprunus.document.archive` package uses `org.libprunus.crypto.zip` for encrypted streaming and
`org.libprunus.crypto` for the password work copy. The archive API uses its own types and JDK types.
