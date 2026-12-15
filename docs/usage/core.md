# Core

## Byte storage

`Bytes.copyOf(source)` and `BytesBuilder.withCapacityHint(hint)` use a default limit of 32 MiB
(33,554,432 bytes). Pass an explicit limit to `Bytes.copyOf(source, maximumBytes)` or
`BytesBuilder.withCapacityHint(hint, maximumBytes)` to raise or lower it.

The builder checks the hint at creation and the total byte count before each append. A refused
append leaves the builder and the source buffer position intact. A zero-byte limit admits only
empty content. Configured limits must fit the supported Java array length.
