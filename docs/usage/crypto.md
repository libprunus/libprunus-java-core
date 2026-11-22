# Secrets and generated passwords

`libprunus-crypto` holds secrets as characters that are zeroed after use and generates random passwords.
`libprunus-crypto-zip` streams password-protected zip archives. Both depend on the JDK only.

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

- Every password reaches at least 128 bits of entropy. A password often keys a fast derivation, such as AE-2's
  1000 PBKDF2 iterations, so its own entropy carries the strength.
- `shortest` picks the fewest characters that reach the floor. For example, all four classes give 21 characters,
  lowercase letters alone give 28, and digits without look-alikes give 50.
- `of(classes, lookAlikes, length)` refuses a length below that minimum or above the fixed ceiling of 128.
- Characters come from a shared `SecureRandom` with an unbiased bounded draw. A generator is immutable and safe to
  share between threads.
- There are no per-class minimums: they would remove passwords from the draw, and a uniform draw over the whole
  alphabet keeps the entropy exact.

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

Refusals throw `IllegalArgumentException` and write nothing:

- `open`: an empty password; an `AES_256` password that is not well-formed Unicode, or a `ZIP_CRYPTO` password that
  is not ASCII.
- `add`: an empty name, a name that starts with `/`, contains `\`, a control character or an unpaired surrogate,
  has an empty, `.` or `..` segment, ends with `/`, is longer than 65535 UTF-8 bytes or repeats an earlier name; a
  time outside 1980–2107. Seconds are stored rounded down to an even number.

Any other failure inside `add` leaves the writer failed: a later `add` throws `IllegalStateException`, and `close`
only closes the target. The bytes already written are not a valid archive; discard them, or tell the receiver the
archive is incomplete. A writer is for one thread.

The password bytes, the derived keys, the HMAC pads and the keystream are zeroed after each entry. The AES key copy
inside the JDK `Cipher` cannot be cleared and stays until garbage collection, as do copies a moving collector made
earlier. The salt, the password verification value and the authentication code are written into the archive, as the
format requires. Whatever the target stream buffers after a write is beyond the library's reach.
