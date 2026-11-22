# Text and Word templates

`libprunus-document` fills placeholders in plain-text and Word (`.docx`) templates, and turns Markdown into a Word document.
Filling only replaces text. A value is formatted only when the caller passes it explicitly as Markdown.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.document)
}
```

It depends on `libprunus-file`, Apache POI 6.0.0 (`poi-ooxml` with `poi-ooxml-full`), and commonmark-java 0.32.0 with its GFM extensions.

## Template syntax

| Marker | Meaning |
| --- | --- |
| `{{name}}` | A text field. |
| `{{#name}}` … `{{/name}}` | A repeated part. Inside it, `{{x}}` names a field of each item. Parts do not nest. |
| `\{{` | A literal `{{`. |

- **Names.**
  - Surrounding ASCII spaces are trimmed.
  - A name may hold any characters except `{`, `}` and control characters, up to 256 UTF-16 chars.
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
  - `TemplateValues.mismatchAgainst(fields)` reports the first mismatch, if any.
- **Order of mismatches.**
  - Declared fields are checked first, in declaration order, then item order.
  - An undeclared extra value is reported only after every declared field matches.
- **Display paths.** A mismatch names the value as `name`, or `part[index].field` with a 0-based index. The path is for display; branch on the reason.
- **Text templates.** Values are written raw, Markdown included.

## Results, not exceptions

Every refusal that depends on the template or the values is returned as a closed result. `IllegalArgumentException` is reserved for programming errors, such as a null argument or a non-positive limit.

## Text templates

```java
TextLimits limits = TextLimits.builder()
        .maximumOutputBytes(1024 * 1024)
        .build();

TemplateInspection inspection = TextTemplates.inspect(template);
TextFill fill = TextTemplates.fill(template, values, limits);
```

`TextLimits` is built only through its builder. `maximumOutputBytes` must be set and positive. It bounds the UTF-8 encoding of the filled text, and is checked before anything is rendered.

- `inspect` returns one of two results:
  - `Declared(fields)`, with the fields in order of first appearance. Each field is a `PlacedField` that lists where its markers start, as `TemplatePosition(line, column)`, in document order. A field used twice is placed twice, and the number of places is the number of uses. A part is placed at its start markers. The fields inside a part are placed at their markers inside it, apart from any top-level field of the same name.
  - `Refused(reason, marker, line, column)`, which points at the offending `{{`. Both numbers are 1-based and count UTF-16 chars. `marker` is a `RefusedMarker`, which gives the names involved, trimmed as field names are:
    - `Unnamed` for a marker whose name cannot be read (`EMPTY_NAME`, `NAME_TOO_LONG`, `INVALID_NAME_CHARACTER`, `UNCLOSED_MARKER`);
    - `Named(name)` for `UNCLOSED_PART` (the part never closed, reported at its start marker), `UNEXPECTED_PART_END` and `CONFLICTING_FIELD`;
    - `InOpenPart(name, openPart)` for `MISMATCHED_PART_END` and `NESTED_PART`, where `openPart` is the part still open.
- `fill` returns one of four results:
  - `Filled(text)`;
  - `Unfilled(TemplateValueMismatch, value)`;
  - `Refused(reason, marker, line, column)`;
  - `TooLarge()`, when the filled text would exceed `maximumOutputBytes`. The size is computed from the literal text, every value, and every item of every part, before rendering, so nothing is produced. Surrogates pair only within one literal or one value; any other surrogate counts as three bytes, no less than any encoder writes in its place, so the count is an upper bound.
- The template is checked first, then the values, then the size.

## Word templates

```java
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

Every limit must be set and positive.

| Limit | Bounds |
| --- | --- |
| `maximumTemplateBytes` | The template's size, checked while it is copied to a temp file. |
| `maximumExpandedBytes` | The unpacked size of the package. |
| `maximumPackageEntries` | The number of entries in the package. |
| `maximumNesting` | Block quotes and lists nested in any Markdown value. |
| `maximumValueCharacters` | Each value, before parsing; the cells of its tables; and the copies its repeated footnote references make. |
| `maximumItems` | All copies a fill makes: the items of every part, counted once per place the part appears in the template. |

- **The only input.** `WordLimits` is the only limit a caller sets for Word. It derives the `libprunus-file` check from itself:
  - `maximumExpandedBytes` is passed through unchanged;
  - `maximumPackageEntries` becomes `maximumMembers`;
  - nesting depth and the JSON limits are fixed at 1, because a Word package is entered once and holds no JSON to check.
- **Nesting.** A template whose document XML nests more than 99 elements deep is `Rejected(TOO_COMPLEX)`.
- **Embedded objects.** An object embedded in the template, such as a spreadsheet under `word/embeddings/`, is not unpacked or checked.
  - Its bytes count towards `maximumExpandedBytes`, and it counts as one package entry.
  - It is kept unchanged by `fill`.

### Checks before POI opens the template

- The template is copied to a temp file, which is deleted on every path. Where the file system supports POSIX permissions, the file is readable and writable by its owner only.
- `libprunus-file` checks it as a Word document; see [file.md](file.md).
- POI opens it only if that check matches. A part whose XML POI then cannot parse, the core, extended and custom document properties included, makes the template `Rejected(NOT_A_WORD_DOCUMENT)` from `inspect` and `fill`, decided before anything is written; any other failure propagates to the caller.

### Results

`WordInspection` is one of:

- `Declared(fields)`: the fields are placed as for text templates, each place being the `WordLocation` of the paragraph that holds the marker.
- `Refused(TemplateRefusal, RefusedMarker, WordLocation)`, with the marker named as for text templates
- `Misplaced(WordPlacementRefusal, WordLocation)`
- `Rejected(WordRejection)`

`WordFill` is one of:

- `Filled`
- `Unfilled(WordValueRefusal, value)`
- `Refused(TemplateRefusal, RefusedMarker, WordLocation)`
- `Misplaced(WordPlacementRefusal, WordLocation)`
- `Rejected(WordRejection)`

`fill` writes to `out` only when the result is `Filled`. Values are refused, never cleaned: a value holding a character XML 1.0 cannot store is `UNSTORABLE_CHARACTER`.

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

A Markdown value is parsed as CommonMark with the GFM tables, strikethrough, autolink and task-list extensions, and footnotes. Each construct becomes its Word equivalent, using the template's styles, looked up by name (`heading 1`, `Quote`, `HTML Code`, `Table Grid`, `Hyperlink`, `footnote reference`, `footnote text` and so on).

- **Styles.**
  - A missing heading style is added once, named `heading N`: bold, kept with the next paragraph, outline level
    N-1, and 16, 13, 12, 11, 10 and 10 pt for levels 1 to 6, with no colour, font or spacing of its own.
  - Any other missing style falls back to direct formatting. Without a `footnote reference` style the footnote mark is raised; a missing `Hyperlink` or `footnote text` style adds no formatting.
- **Blocks.** Headings, paragraphs, lists, block quotes, code blocks, tables and thematic breaks.
  - A code block's info string is metadata (CommonMark §4.5) and is not written.
  - A task item starts with `☐` or `☒` and a space (GFM §5.3).
  - Cells past the header's column count are ignored (GFM §4.10). A table ends at the first blank line or the start of another block (GFM §4.10), and at a pipe-only line (commonmark-java 0.32.0); any other line directly after it is another row.
  - Short rows are padded to the header's width, so a short value can hold many cells. Cells are therefore counted before parsing: every run of lines between blank lines that holds a delimiter row counts its widest delimiter row times its non-blank lines. The sum over the whole value must stay within the smaller of `maximumValueCharacters` and `TablesExtension.DEFAULT_MAX_CELLS`; otherwise the value is `VALUE_TOO_LONG`. A footnote definition is copied once per reference, so the same bound over each referenced definition's source lines is added once for every reference after the first, and the total must stay within `maximumValueCharacters`. This is an upper bound: table-like lines in code blocks, and other lines in the same run, count too.
  - Link reference definitions produce no output (CommonMark §4.7).
- **Inlines.** Emphasis, strong emphasis, strikethrough, code spans and line breaks.
  - A soft line break is a space; a hard line break (two trailing spaces or a backslash) is a Word line break (CommonMark §6.7, §6.8).
  - Raw HTML, inline or block, is written as literal text. Word has no HTML to render.
- **Links.** Inline links, reference links and autolinks become Word hyperlinks to the destination as written, whatever the scheme or form (relative and fragment-only included); a title becomes the hyperlink's tooltip. A destination that is not a valid URI is percent-encoded, as CommonMark's HTML output does. A link with an empty destination is written as its words only. The library does not judge destinations: a caller that allows only some schemes filters the value before filling.
  - Word cannot nest hyperlinks, so a link inside a template hyperlink is written as its words only.
- **Images.** Only the alt text is written (CommonMark §6.4). Nothing is fetched.
- **Footnotes.** A footnote reference becomes a Word footnote, numbered by Word, holding its definition's content, blocks included.
  - Each reference makes its own footnote. The definition's characters, and the table cells its lines can hold, count towards `maximumValueCharacters` once for every reference after the first.
  - Word cannot hold a footnote inside a footnote, so a reference inside a definition is written as its source text.
  - A definition nothing refers to produces no output. A reference with no definition stays text.
  - Headers and footers cannot hold a footnote reference, so a value that would write a footnote there is `Unfilled(FOOTNOTES_OUTSIDE_BODY, field)`. Placeholders in notes and comments are already refused (see "Where markers may sit").
- **Source.** The first leading U+FEFF is an encoding signature and is dropped; any later one is text. There is no front-matter handling; a caller whose values carry front matter removes it first.
- **Nesting.** `maximumNesting` bounds how deeply block quotes and lists nest (CommonMark §5); a list item counts with its list.
- **Where a value may go.**
  - A value with only inline content may sit anywhere.
  - A value with blocks (paragraphs, lists, tables, quotes, code) needs a paragraph of its own: `BLOCKS_NOT_ALONE` otherwise. The paragraph's other content follows the same rule as a part marker's.

## Markdown to Word

```java
WordConversion conversion = WordDocuments.fromMarkdown(markdown, limits, out);
```

- It starts from a blank document. To convert into a template's layout, give the template a placeholder and `fill` it with the Markdown value.
- **Results.** `WordConversion` is either `Converted` or `Unconverted(WordValueRefusal)`. It writes to `out` only when the result is `Converted`.
- **Rules.** The same Markdown rules, limits and byte-identical output apply.
