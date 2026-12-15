# JSON

## Reading and checking trees

`JsonReader.open(utf8, limits)` and `JsonTreeGate.check(root, limits, reusableProofs)` use the
limits you supply. `new JsonLimits()` selects the defaults of 8,388,608 written code points and
a container depth of 500, derived from Jackson's `StreamReadConstraints.DEFAULT_MAX_DEPTH`.
Use `new JsonLimits(maxContainerDepth)` to set the depth, or
`new JsonLimits(maxWrittenCodePoints, maxContainerDepth)` to set both bounds. A depth of zero
admits scalar roots. The code point budget must be positive and its maximum UTF-16 width must
fit in an `int`.

`JsonReadResult.Rejected.kind()` returns a `JsonFailure`.
`JsonTreeResult.Rejected.kind()` returns a `JsonTreeResult.Kind`. The tree gate charges each
number by its canonical spelling and returns `JsonTreeResult.Kind.NUMBER_OUT_OF_RANGE` when
the number rounds to infinity.

## Writing

`JsonWriter.ordinary(output)` and `JsonWriter.canonical(root, output)` use the same 8,388,608
code point default. Pass an explicit budget to `ordinary(maxWrittenCodePoints, output)` or
`canonical(root, maxWrittenCodePoints, output)` to raise or lower it. JSON punctuation and escape
spellings count toward the written code point budget.
The canonical writer uses the number serialization defined by
[RFC 8785, section 3.2.2.3](https://www.rfc-editor.org/rfc/rfc8785.html#section-3.2.2.3).

`JsonOutput.bytes()` and `JsonOutput.bytesAndDigest(digest)` independently limit materialized
UTF-8 to 32 MiB (33,554,432 bytes). Pass a byte budget to `bytes(maximumBytes)` or
`bytesAndDigest(digest, maximumBytes)` to raise or lower it. `JsonOutput.digestOnly(digest)`
uses the writer's code point budget and streams to the digest.

Exceeding the code point budget returns `Rejected(TEXT_LENGTH)`. Exceeding the byte budget
returns `Rejected(BYTE_LIMIT)`. A byte refusal publishes no `Bytes` result. The digest sink
keeps the prefix written before the refused chunk.
