package org.libprunus.crypto

import static org.libprunus.crypto.CharacterClass.DIGITS
import static org.libprunus.crypto.CharacterClass.LOWERCASE
import static org.libprunus.crypto.CharacterClass.PUNCTUATION
import static org.libprunus.crypto.CharacterClass.UPPERCASE
import static org.libprunus.crypto.LookAlikes.EXCLUDE
import static org.libprunus.crypto.LookAlikes.KEEP

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import spock.lang.Specification

class PasswordGeneratorSpec extends Specification {

    private static final int PUBLISHED_FLOOR_AND_MAXIMUM = 128
    private static final int CONFIGURED_LENGTH = 30
    private static final int THREAD_COUNT = 8
    private static final int TASKS_PER_THREAD = 8
    private static final int SAMPLE_PASSWORDS = 256
    private static final long FUTURE_TIMEOUT_SECONDS = 30
    private static final String NO_CLASSES_MESSAGE = "A password needs at least one character class"
    private static final String ALPHABET_TOO_SMALL_MESSAGE = "A password needs an alphabet of at least 2 characters"
    private static final String TOO_LONG_MESSAGE = "A password has at most ${PasswordGenerator.MAXIMUM_LENGTH} characters"

    private static final List<List<Object>> MINIMUM_LENGTH_ROWS = [
        [[DIGITS], KEEP, 10, 39],
        [[LOWERCASE], KEEP, 26, 28],
        [[UPPERCASE], KEEP, 26, 28],
        [[PUNCTUATION], KEEP, 8, 43],
        [[DIGITS, LOWERCASE], KEEP, 36, 25],
        [[DIGITS, PUNCTUATION], KEEP, 18, 31],
        [[LOWERCASE, UPPERCASE], KEEP, 52, 23],
        [[LOWERCASE, PUNCTUATION], KEEP, 34, 26],
        [[DIGITS, LOWERCASE, UPPERCASE], KEEP, 62, 22],
        [[DIGITS, LOWERCASE, PUNCTUATION], KEEP, 44, 24],
        [[LOWERCASE, UPPERCASE, PUNCTUATION], KEEP, 60, 22],
        [[DIGITS, LOWERCASE, UPPERCASE, PUNCTUATION], KEEP, 70, 21],
        [[DIGITS], EXCLUDE, 6, 50],
        [[LOWERCASE], EXCLUDE, 25, 28],
        [[UPPERCASE], EXCLUDE, 22, 29],
        [[PUNCTUATION], EXCLUDE, 8, 43],
        [[DIGITS, LOWERCASE], EXCLUDE, 31, 26],
        [[DIGITS, UPPERCASE], EXCLUDE, 28, 27],
        [[DIGITS, PUNCTUATION], EXCLUDE, 14, 34],
        [[LOWERCASE, UPPERCASE], EXCLUDE, 47, 24],
        [[UPPERCASE, PUNCTUATION], EXCLUDE, 30, 27],
        [[DIGITS, LOWERCASE, UPPERCASE], EXCLUDE, 53, 23],
        [[DIGITS, LOWERCASE, PUNCTUATION], EXCLUDE, 39, 25],
        [[DIGITS, UPPERCASE, PUNCTUATION], EXCLUDE, 36, 25],
        [[LOWERCASE, UPPERCASE, PUNCTUATION], EXCLUDE, 55, 23],
        [[DIGITS, LOWERCASE, UPPERCASE, PUNCTUATION], EXCLUDE, 61, 22],
    ]

    private static final List<List<Object>> ALPHABET_ROWS = [
        [[DIGITS], KEEP, "0123456789"],
        [[PUNCTUATION, DIGITS], KEEP, "0123456789%+-.:=@_"],
        [[DIGITS], EXCLUDE, "234579"],
        [[LOWERCASE], EXCLUDE, "abcdefghijkmnopqrstuvwxyz"],
        [[UPPERCASE], EXCLUDE, "ACDEFHJKLMNPQRSTUVWXYZ"],
        [
            [DIGITS, LOWERCASE, UPPERCASE, PUNCTUATION],
            KEEP,
            "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ%+-.:=@_"
        ],
        [
            [DIGITS, LOWERCASE, UPPERCASE, PUNCTUATION],
            EXCLUDE,
            "234579abcdefghijkmnopqrstuvwxyzACDEFHJKLMNPQRSTUVWXYZ%+-.:=@_"
        ],
    ]

    private static String tooShortMessage(int minimum) {
        "A password over these characters needs at least ${minimum} characters to reach ${PasswordGenerator.SECURITY_FLOOR_BITS} bits"
    }

    private static int minimumFor(List<CharacterClass> classes, LookAlikes lookAlikes) {
        MINIMUM_LENGTH_ROWS.find { it[0] == classes && it[1] == lookAlikes }[3]
    }

    private static List<List<Object>> excludingAlphabetRows() {
        ALPHABET_ROWS.findAll { it[1] == EXCLUDE }
    }

    private static String revealedText(SecretText secret) {
        secret.reveal { char[] characters -> new String(characters) }
    }

    def "fixes a 128-bit security floor and a 128-character maximum"() {
        expect:
        PasswordGenerator.SECURITY_FLOOR_BITS == PUBLISHED_FLOOR_AND_MAXIMUM
        PasswordGenerator.MAXIMUM_LENGTH == PUBLISHED_FLOOR_AND_MAXIMUM
    }

    def "shortest over #classes keeping #lookAlikes yields #minimum characters drawn only from its own alphabet"() {
        given:
        def generator = PasswordGenerator.shortest(EnumSet.copyOf(classes), lookAlikes)
        def allowed = new String(generator.alphabet)

        when:
        def revealed = revealedText(generator.generate())

        then:
        verifyAll {
            !allowed.isEmpty()
            revealed.length() == minimum
            revealed.every { allowed.contains(it) }
        }

        where:
        [classes, lookAlikes, _, minimum] << MINIMUM_LENGTH_ROWS
    }

    def "shortest refuses an empty class set when look-alikes are #lookAlikes"() {
        when:
        PasswordGenerator.shortest(EnumSet.noneOf(CharacterClass), lookAlikes)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == NO_CLASSES_MESSAGE

        where:
        lookAlikes << LookAlikes.values().toList()
    }

    def "of accepts the minimum length #minimum over #classes keeping #lookAlikes and generates exactly that many characters"() {
        when:
        def generator = PasswordGenerator.of(EnumSet.copyOf(classes), lookAlikes, minimum)
        def revealed = revealedText(generator.generate())

        then:
        revealed.length() == minimum

        where:
        [classes, lookAlikes, _, minimum] << MINIMUM_LENGTH_ROWS
    }

    def "of refuses one character below the minimum #minimum over #classes keeping #lookAlikes"() {
        when:
        PasswordGenerator.of(EnumSet.copyOf(classes), lookAlikes, minimum - 1)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == tooShortMessage(minimum)

        where:
        [classes, lookAlikes, _, minimum] << MINIMUM_LENGTH_ROWS
    }

    def "of refuses the non-positive length #length with the minimum-length message"() {
        when:
        PasswordGenerator.of(EnumSet.of(DIGITS), KEEP, length)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == tooShortMessage(minimumFor([DIGITS], KEEP))

        where:
        length << [0, -1]
    }

    def "of accepts the maximum length and generates exactly that many characters"() {
        when:
        def generator = PasswordGenerator.of(EnumSet.of(DIGITS), EXCLUDE, PasswordGenerator.MAXIMUM_LENGTH)
        def revealed = revealedText(generator.generate())

        then:
        revealed.length() == PasswordGenerator.MAXIMUM_LENGTH
    }

    def "of refuses the length #length above the maximum"() {
        when:
        PasswordGenerator.of(EnumSet.of(DIGITS), EXCLUDE, length)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == TOO_LONG_MESSAGE

        where:
        length << [PasswordGenerator.MAXIMUM_LENGTH + 1, Integer.MAX_VALUE]
    }

    def "of refuses an empty class set when look-alikes are #lookAlikes"() {
        when:
        PasswordGenerator.of(EnumSet.noneOf(CharacterClass), lookAlikes, CONFIGURED_LENGTH)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == NO_CLASSES_MESSAGE

        where:
        lookAlikes << LookAlikes.values().toList()
    }

    def "generate returns #length characters drawn from the generator's own alphabet"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.of(DIGITS, PUNCTUATION), KEEP, length)
        def allowed = new String(generator.alphabet)

        when:
        def secret = generator.generate()
        def revealed = revealedText(secret)

        then:
        verifyAll {
            !allowed.isEmpty()
            secret.length() == length
            revealed.length() == length
            revealed.every { allowed.contains(it) }
        }

        where:
        length << [minimumFor([DIGITS, PUNCTUATION], KEEP), 64, PasswordGenerator.MAXIMUM_LENGTH]
    }

    def "generate over #classes keeping #lookAlikes draws every character of its alphabet '#expected' and nothing outside it across a large sample"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.copyOf(classes), lookAlikes, PasswordGenerator.MAXIMUM_LENGTH)

        when:
        def drawn = (1..SAMPLE_PASSWORDS).collect { revealedText(generator.generate()) }.join().toList().toSet()

        then:
        verifyAll {
            !expected.isEmpty()
            drawn == expected.toList().toSet()
        }

        where:
        [classes, lookAlikes, expected] << ALPHABET_ROWS
    }

    def "generate returns a fresh instance with its own array on every call"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.of(LOWERCASE), KEEP, CONFIGURED_LENGTH)

        when:
        def first = generator.generate()
        def second = generator.generate()
        def firstArray = first.reveal { char[] characters -> characters }
        def secondArray = second.reveal { char[] characters -> characters }

        then:
        verifyAll {
            !first.is(second)
            !firstArray.is(secondArray)
            first.length() == CONFIGURED_LENGTH
            second.length() == CONFIGURED_LENGTH
        }
    }

    def "closing one generated secret leaves another from the same generator intact"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.of(LOWERCASE), KEEP, CONFIGURED_LENGTH)
        def first = generator.generate()
        def second = generator.generate()

        when:
        first.close()
        def remaining = revealedText(second)

        then:
        verifyAll {
            remaining.length() == CONFIGURED_LENGTH
            remaining.every { LOWERCASE.characters().contains(it) }
        }
    }

    def "one generator shared by several threads generating at once yields distinct secrets of the configured length"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.of(DIGITS, LOWERCASE), KEEP, CONFIGURED_LENGTH)
        def allowed = new String(generator.alphabet)
        def pool = Executors.newFixedThreadPool(THREAD_COUNT)
        def startSignal = new CountDownLatch(1)
        def taskCount = THREAD_COUNT * TASKS_PER_THREAD

        when:
        def futures = (1..taskCount).collect {
            pool.submit({
                startSignal.await()
                generator.generate()
            } as Callable<SecretText>)
        }
        startSignal.countDown()
        def secrets = futures.collect { it.get(FUTURE_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
        def revealed = secrets.collect { revealedText(it) }

        then:
        verifyAll {
            !allowed.isEmpty()
            secrets.size() == taskCount
            revealed.size() == taskCount
            secrets.toSet().size() == taskCount
            revealed.every { it.length() == CONFIGURED_LENGTH }
            revealed.every { text -> text.every { allowed.contains(it) } }
        }

        cleanup:
        pool.shutdownNow()
    }

    def "alphabetOf over #classes keeping #lookAlikes is exactly '#expected' in class declaration order"() {
        when:
        def alphabet = new String(PasswordGenerator.alphabetOf(classes as LinkedHashSet, lookAlikes))

        then:
        alphabet == expected

        where:
        [classes, lookAlikes, expected] << ALPHABET_ROWS
    }

    def "alphabetOf over #classes keeping #lookAlikes retains no excluded look-alike"() {
        when:
        def alphabet = new String(PasswordGenerator.alphabetOf(classes as LinkedHashSet, lookAlikes))

        then:
        verifyAll {
            !lookAlikes.excluded().isEmpty()
            !alphabet.isEmpty()
            lookAlikes.excluded().every { !alphabet.contains(it) }
        }

        where:
        [classes, lookAlikes, _] << excludingAlphabetRows()
    }

    def "alphabetOf over #classes keeping #lookAlikes has the alphabet size #size the minimum-length table assumes"() {
        when:
        def alphabet = PasswordGenerator.alphabetOf(EnumSet.copyOf(classes), lookAlikes)

        then:
        alphabet.length == size

        where:
        [classes, lookAlikes, size, _] << MINIMUM_LENGTH_ROWS
    }

    def "minimumLength of #size characters is exactly #expected, including sizes whose log base 2 is an integer"() {
        expect:
        PasswordGenerator.minimumLength(size) == expected

        where:
        size || expected
        2    || 128
        4    || 64
        16   || 32
        256  || 16
        62   || 22
        61   || 22
    }

    def "minimumLength refuses the alphabet size #size, which cannot reach the security floor"() {
        when:
        PasswordGenerator.minimumLength(size)

        then:
        def exception = thrown(IllegalArgumentException)
        exception.message == ALPHABET_TOO_SMALL_MESSAGE

        where:
        size << [0, 1]
    }
}
