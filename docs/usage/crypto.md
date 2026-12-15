# Secrets and generated passwords

`libprunus-crypto` holds secrets as characters that are zeroed after use and generates random passwords.
`libprunus-crypto-zip` streams password-protected zip archives. It uses `libprunus-core` and `libprunus-crypto`.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.crypto)
}
```

## SecretText

A secret lives in a `char[]` the `SecretText` owns, never in a `String`.

```java
try (SecretText password = SecretText.adopt(characters)) {
    password.reveal(chars -> deriveKey(chars));
}
```

- `adopt` takes the array without copying it. Closing zeroes that very array, so the caller must not use it again.
- `reveal` hands the array to the callback for the length of the call; keep no reference to it.
- `length` counts Unicode code points.
- `close` is idempotent. After it, `reveal` and `length` throw `IllegalStateException`.
- `toString` is always `SecretText[redacted]`.
- Equality is identity, and the type is not serializable.
- One owner uses it at a time.

Zeroing is best effort. A moving garbage collector may already have copied the array before it is zeroed, and the
JVM gives no way to clear such copies.

## PasswordGenerator

```java
PasswordGenerator generator =
        PasswordGenerator.shortest(EnumSet.of(LOWERCASE, UPPERCASE, DIGITS), LookAlikes.EXCLUDE);
try (SecretText password = generator.generate()) {
    use(password);
}
```

| Choice | Values |
| --- | --- |
| `CharacterClass` | `DIGITS`, `LOWERCASE`, `UPPERCASE`, `PUNCTUATION` (`% + - . : = @ _`) |
| `LookAlikes` | `KEEP`, or `EXCLUDE`, which drops `l B G I O 0 1 6 8`, the letters and digits most often confused with one another in common fonts |

All three factories require at least 128 bits of entropy and produce at most 128 characters.
A smaller maximum limits the result further. A higher budget leaves the 128-character ceiling in place.
A factory refuses a request that cannot meet the floor within its budget.

- `shortest(classes, lookAlikes)` chooses the fewest characters that reach the floor. With all four classes,
  `LookAlikes.KEEP` gives 21 characters and `LookAlikes.EXCLUDE` gives 22. Lowercase letters alone give 28.
  Digits with `LookAlikes.EXCLUDE` give 50.
- `of(classes, lookAlikes, length)` uses exactly the requested length. It refuses a length that exceeds the
  maximum or falls short of the entropy floor.
- `hexadecimal(options)` encodes 16 random bytes as 32 lowercase hexadecimal characters. It requires a
  budget of at least 32 characters.

Pass `PasswordGenerator.Options` as the last argument to set a positive length budget. The default is
128 characters. With the alphabet below, the shortest password has 23 characters and fits a budget of 32.

```java
PasswordGenerator.Options options = PasswordGenerator.Options.builder()
        .maximumLength(32)
        .build();
PasswordGenerator boundedGenerator =
        PasswordGenerator.shortest(EnumSet.of(LOWERCASE, UPPERCASE, DIGITS), LookAlikes.EXCLUDE, options);
```

The password's own entropy carries the strength when it keys a fast derivation such as WinZip AE-2's
1000 PBKDF2 iterations. Deliver a one-time password once and mark any HTTP response that carries it
`Cache-Control: no-store` (RFC 9111).

All three factories use a shared `SecureRandom`. With `shortest` and `of`, each character is drawn independently
and uniformly from the combined alphabet. There is no minimum count for any character class.
A generator is immutable and safe to share between threads. Each generated `SecretText` has its own array.

## EncryptedZipWriter

Depend on `libprunus-crypto-zip` instead of `libprunus-crypto`; it brings `libprunus-crypto` with it.

```java
try (SecretText password = generator.generate();
        EncryptedZipWriter zip = EncryptedZipWriter.open(target, password, ZipEncryption.AES_256)) {
    zip.add("report/summary.csv", modifiedAt, summary);
    zip.add("report/details.csv", modifiedAt, details);
}
```

- `open` writes nothing. `add` reads one content stream to its end, deflates and encrypts it, and streams it out
  without holding it whole; it does not close the content stream. `close` writes the central directory and closes
  the target.
- The password is borrowed: close the `SecretText` after the writer. Every entry gets its own salt and keys.
- Local headers and data descriptors always carry ZIP64 sizes. The central directory and end records switch to
  ZIP64 once a size or offset reaches 0xFFFFFFFF or the archive holds 65535 entries, because those all-ones values
  mark a ZIP64 field.

| `ZipEncryption` | Format | Opens in |
| --- | --- | --- |
| `AES_256` | WinZip AE-2: PBKDF2-HMAC-SHA1 (1000 iterations), AES-256 in counter mode, HMAC-SHA1 authentication, no CRC stored | Readers with WinZip AES support, such as 7-Zip and WinZip |
| `ZIP_CRYPTO` | Traditional PKWARE encryption | Most readers, but it is weak; use it only where the reader has no AES support |

The three-argument `open` enables all four policies. Pass a `Set<ZipWriterRule>` to the four-argument `open` to
select any combination, or pass `Set.of()` to disable all four. The writer takes its selection at `open`.

| `ZipWriterRule` | Refuses |
| --- | --- |
| `NONEMPTY_PASSWORD` | An empty password |
| `UNIQUE_ENTRY_NAMES` | An exact repeat of an earlier entry name in the same writer |
| `NO_CONTROL_CHARACTERS` | ISO control characters in entry names |
| `NO_DOT_SEGMENTS` | A `.` or `..` segment in an entry name |

For example, to allow repeated names, pass `Set.of(ZipWriterRule.NONEMPTY_PASSWORD,
ZipWriterRule.NO_CONTROL_CHARACTERS, ZipWriterRule.NO_DOT_SEGMENTS)` as the fourth argument. Reader support for
relaxed names and empty passwords varies. An extractor must validate each destination before writing files.

Both overloads require well-formed Unicode for `AES_256` passwords and ASCII for `ZIP_CRYPTO` passwords. Entry names
must be well-formed Unicode and fit in 65,535 UTF-8 bytes. Use `/` between nonempty segments. Backslashes are
rejected. Both overloads reject entry names that start with an ASCII letter followed by `:`. Entry times must fall
in 1980-2107. Seconds are stored rounded down to an even number. The AES password encoding buffer must fit in a Java array.

Call `ZipEntryName.check(name, maximumUtf8Bytes)` to check name shape under the default name rules and the supplied
byte limit, capped at 65,535. It returns a refusal or `null` and has no effect on a writer's admitted names.
`ZipEntryName.isForbiddenInSegment(codePoint)` identifies separators, backslashes, and ISO control characters.

Policy and entry format refusals throw `EncryptedZipWriter.Refused`, a subtype of `IllegalArgumentException`,
before consuming content or writing output for the refused operation. If an entry fails after admission, the writer enters the failed state. A later `add` throws
`IllegalStateException`, and `close` closes the target without writing the directory. Discard any partial archive.
A writer is for one thread.

Call `abort()` to close the target without writing a central directory or end records. It leaves the borrowed
password and input streams open. Further calls to `abort()` or `close()` have no effect, even if closing the
target failed. Discard the output after an abort.

The password bytes, the derived keys, the HMAC pads and the keystream are zeroed after each entry. The AES key copy
inside the JDK `Cipher` cannot be cleared and stays until garbage collection, as do copies a moving collector made
earlier. The salt, the password verification value and the authentication code are written into the archive, as the
format requires. Whatever the target stream buffers after a write is beyond the library's reach.
