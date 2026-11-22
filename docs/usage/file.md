# File content inspection

`libprunus-file` checks that a file's content is a given format before anything else parses it.
Every check runs under a budget, so a hostile file cannot make it read or expand without bound.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.file)
}
```

## Inspecting a file

Write the content to a file you own, then inspect it with the detector for the format you expect:

```java
FileInspectionLimits limits = FileInspectionLimits.builder()
        .maximumExpandedBytes(64L * 1024 * 1024)
        .maximumMembers(2_000)
        .maximumDepth(2)
        .jsonMaximumDepth(64)
        .jsonMaximumNumberLength(1_000)
        .jsonMaximumStringLength(1_000_000)
        .jsonMaximumNameLength(1_000)
        .build();

FileInspectionResult result = FileContentInspection.inspect(
        new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, limits.newBudget());
```

- **Limits.**
  - `FileInspectionLimits` is built only through its builder.
  - Every limit must be set and positive; the builder has no defaults.
- **Budgets.**
  - `newBudget()` makes a fresh, single-use budget whose expanded-byte allowance is `maximumExpandedBytes`.
  - The allowance bounds the expanded content, not the file's size on disk.
- **Errors.** `FileContentInspection.inspect` turns an exhausted budget into a result. An `IOException` from the file itself still propagates.
- **Streaming.** `TextFileDetector` and `JsonFileDetector` also implement `StreamingFileContentDetector`. Their `InputStream` overload checks a stream directly, so the caller needs no file of its own.

## Detectors

These are the formats the module checks today.

| Detector | Accepts |
| --- | --- |
| `TextFileDetector` | Text that decodes strictly as UTF-8, or as UTF-16 with a byte-order mark, and holds no NUL character. A UTF-8 byte-order mark is allowed. |
| `JsonFileDetector` | Exactly one JSON value in UTF-8, with an optional byte-order mark (RFC 8259 §8.1), within the JSON limits. |
| `PdfFileDetector` | A PDF 1.0–1.7 or 2.0 header, and a `startxref` / `%%EOF` trailer whose offset lands on an `xref` table or an object. |
| `ImageFileDetector(Kind.PNG \| Kind.JPEG)` | A PNG or JPEG with a valid signature and dimensions, whose chunk or segment structure runs complete to its end. |
| `OfficeFileDetector(Kind.WORD \| SPREADSHEET \| PRESENTATION)` | An OOXML package whose main part has the content type and root element of that kind: `…wordprocessingml.document.main+xml` with `document`, `…spreadsheetml.sheet.main+xml` with `workbook`, or `…presentationml.presentation.main+xml` with `presentation`. Templates and macro-enabled packages have other content types and do not match. The transitional and strict namespaces are both accepted. Its members must lie back to back from the start of the file to the central directory, so a reader in file order and a reader by directory see the same members. |

## Results

`FileInspectionResult` is a closed enum:

| Result | Meaning |
| --- | --- |
| `MATCH` | The content is the expected type. |
| `MISMATCH` | It is not. |
| `ENCRYPTED` | The content is encrypted, so it cannot be checked. Today this occurs only for a password-protected Office file, whose whole package is encrypted; an encrypted PDF keeps its structure readable and is checked as usual. |
| `EXPANDED_TOO_LARGE` | Reading or unpacking it would pass the expanded-byte allowance. |
| `TOO_MANY_MEMBERS` | It holds more members (zip entries, image chunks or segments) than `maximumMembers`. |
| `TOO_COMPLEX` | It is nested deeper than allowed, including an Office main part whose XML nests more than 99 elements deep, or it needs more work or re-reading than its size justifies. |

Only `MATCH` means the file may go on to a parser.
