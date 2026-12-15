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
import org.libprunus.crypto.fixture.PasswordSample
import org.libprunus.crypto.fixture.RefusalLog
import spock.lang.AutoCleanup
import spock.lang.ResourceLock
import spock.lang.Specification

@ResourceLock(RefusalLog.RESOURCE)
class PasswordGeneratorSpec extends Specification {

    private static final int PUBLISHED_FLOOR_AND_MAXIMUM = 128
    private static final int RAISED_MAXIMUM = PUBLISHED_FLOOR_AND_MAXIMUM + 1
    private static final int HEXADECIMAL_LENGTH = 32
    private static final int CONFIGURED_LENGTH = 30
    private static final int THREAD_COUNT = 8
    private static final int TASKS_PER_THREAD = 8
    private static final int SAMPLE_PASSWORDS = 256
    private static final long FUTURE_TIMEOUT_SECONDS = 30
    private static final String NO_CLASSES_MESSAGE = "A password needs at least one character class"
    private static final String INVALID_CAP_MESSAGE = "The maximum password length must be positive"
    private static final String SHORTEST_CAP_MESSAGE = "The shortest password exceeds the selected maximum length"
    private static final Set<CharacterClass> NO_CLASSES = Set.of()
    private static final Set<CharacterClass> PUNCTUATION_ONLY = Set.of(PUNCTUATION)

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
        "A password over these characters needs at least ${minimum} characters to reach ${PUBLISHED_FLOOR_AND_MAXIMUM} bits"
    }

    private static int minimumFor(List<CharacterClass> classes, LookAlikes lookAlikes) {
        MINIMUM_LENGTH_ROWS.find { it[0] == classes && it[1] == lookAlikes }[3]
    }

    private static String revealedText(SecretText secret) {
        secret.reveal { char[] characters -> new String(characters) }
    }

    @AutoCleanup
    private final RefusalLog log = new RefusalLog()

    def "shortest over #classes keeping #lookAlikes yields #minimum characters drawn only from its own alphabet"() {
        given:
        def generator = PasswordGenerator.shortest(EnumSet.copyOf(classes), lookAlikes)
        def allowed = new String(generator.alphabet)

        when:
        def revealed = revealedText(generator.generate())

        then:
        verifyAll {
            allowed.length() == size
            revealed.length() == minimum
            revealed.every { allowed.contains(it) }
        }

        where:
        [classes, lookAlikes, size, minimum] << MINIMUM_LENGTH_ROWS
    }

    def "shortest at a raised cap produces the exact minimum by the alphabet power calculation"() {
        given:
        def alphabetSize = BigInteger.valueOf(PUNCTUATION.characters().length())
        def threshold = BigInteger.ONE.shiftLeft(PUBLISHED_FLOOR_AND_MAXIMUM)
        def options = options(RAISED_MAXIMUM)
        def generator = PasswordGenerator.shortest(PUNCTUATION_ONLY, KEEP, options)

        when:
        def secret = generator.generate()

        then:
        verifyAll {
            secret.length() == minimumFor([PUNCTUATION], KEEP)
            alphabetSize.pow(secret.length()) >= threshold
            alphabetSize.pow(secret.length() - 1) < threshold
            usesOnly(secret, PUNCTUATION, KEEP)
        }

        cleanup:
        secret?.close()
    }

    def "hexadecimal generates independently owned lowercase secrets within a raised cap"() {
        given:
        def generator = PasswordGenerator.hexadecimal(options(RAISED_MAXIMUM))
        def first = generator.generate()
        int firstLength = first.length()
        first.close()

        when:
        def second = generator.generate()

        then:
        verifyAll {
            firstLength == HEXADECIMAL_LENGTH
            second.length() == HEXADECIMAL_LENGTH
            second.reveal { char[] characters ->
                characters.every { char character -> '0123456789abcdef'.indexOf((int) character) >= 0 }
            }
        }

        cleanup:
        first?.close()
        second?.close()
    }

    def "hexadecimal refuses a budget one character below the minimum"() {
        given:
        def options = options(HEXADECIMAL_LENGTH - 1)
        PasswordGenerator generator = null

        when:
        generator = PasswordGenerator.hexadecimal(options)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Hexadecimal password exceeds its length budget'
            generator == null
            log.matches('maximum-length', 'of')
        }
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
        given:
        def selected = EnumSet.copyOf(classes)
        PasswordGenerator generator = null

        when:
        generator = PasswordGenerator.of(selected, lookAlikes, requestedLength)

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == tooShortMessage(minimum)
            generator == null
            log.matches('minimum-entropy', 'of')
        }

        where:
        [classes, lookAlikes, _, minimum] << MINIMUM_LENGTH_ROWS
        requestedLength = minimum - 1
    }

    def "of accepts the default maximum length and generates exactly that many characters"() {
        given:
        def generator = PasswordGenerator.of(EnumSet.of(DIGITS), EXCLUDE, PUBLISHED_FLOOR_AND_MAXIMUM)

        when:
        def secret = generator.generate()

        then:
        secret.length() == PUBLISHED_FLOOR_AND_MAXIMUM

        cleanup:
        secret?.close()
    }

    def "of generates the requested length with independently owned secrets for #scenario"() {
        given:
        def classes = EnumSet.of(characterClass)
        def options = options(maximumLength)
        def generator = PasswordGenerator.of(classes, lookAlikes, length, options)
        def first = generator.generate()
        int firstLength = first.length()
        first.close()

        when:
        def second = generator.generate()

        then:
        verifyAll {
            firstLength == length
            second.length() == length
            usesOnly(second, characterClass, lookAlikes)
        }

        cleanup:
        first?.close()
        second?.close()

        where:
        scenario                  | characterClass | lookAlikes | maximumLength               || length
        'published maximum'       | PUNCTUATION    | KEEP       | PUBLISHED_FLOOR_AND_MAXIMUM || PUBLISHED_FLOOR_AND_MAXIMUM
        'raised maximum'          | DIGITS         | EXCLUDE    | RAISED_MAXIMUM              || PUBLISHED_FLOOR_AND_MAXIMUM
        'largest integer budget'  | PUNCTUATION    | KEEP       | Integer.MAX_VALUE           || PUBLISHED_FLOOR_AND_MAXIMUM
    }

    def "of keeps the maximum length snapshot for the largest alphabet when the builder changes"() {
        given:
        def classes = EnumSet.allOf(CharacterClass)
        def builder = PasswordGenerator.Options.builder().maximumLength(Integer.MAX_VALUE)
        def options = builder.build()
        def smaller = builder.maximumLength(PUBLISHED_FLOOR_AND_MAXIMUM - 1).build()

        when:
        def generator = PasswordGenerator.of(classes, KEEP, PUBLISHED_FLOOR_AND_MAXIMUM, options)

        then:
        verifyAll {
            generator.length == PUBLISHED_FLOOR_AND_MAXIMUM
            generator.alphabet.length == 70
            options.maximumLength == PUBLISHED_FLOOR_AND_MAXIMUM
            smaller.maximumLength == PUBLISHED_FLOOR_AND_MAXIMUM - 1
        }
    }

    def "refuses #scenario and emits exactly one redacted debug line"() {
        given:
        def options = options(maximumLength)
        PasswordGenerator generator = null

        when:
        generator = entryPoint.create(classes, lookAlikes, length, options)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == message
            refusal.cause == null
            generator == null
            log.matches(rule, entryPoint.label)
        }

        where:
        scenario | entryPoint | classes | lookAlikes | length | maximumLength || rule | message
        'shortest without classes, KEEP' | EntryPoint.SHORTEST | NO_CLASSES | KEEP | null | null || 'no-character-classes' | NO_CLASSES_MESSAGE
        'shortest without classes, EXCLUDE' | EntryPoint.SHORTEST | NO_CLASSES | EXCLUDE | null | null || 'no-character-classes' | NO_CLASSES_MESSAGE
        'shortest above a lowered cap' | EntryPoint.SHORTEST | PUNCTUATION_ONLY | KEEP | null | 42 || 'maximum-length' | SHORTEST_CAP_MESSAGE
        'shortest with a zero cap' | EntryPoint.SHORTEST | NO_CLASSES | KEEP | null | 0 || 'invalid-maximum-length' | INVALID_CAP_MESSAGE
        'one character below the default floor' | EntryPoint.OF | PUNCTUATION_ONLY | KEEP | 1 | null || 'minimum-entropy' | tooShortMessage(43)
        'fixed length above the default cap' | EntryPoint.OF | PUNCTUATION_ONLY | KEEP | RAISED_MAXIMUM | null || 'maximum-length' | 'A password has at most 128 characters'
        'the largest fixed length' | EntryPoint.OF | EnumSet.of(DIGITS) | EXCLUDE | Integer.MAX_VALUE | null || 'maximum-length' | 'A password has at most 128 characters'
        'a zero fixed length' | EntryPoint.OF | EnumSet.of(DIGITS) | KEEP | 0 | null || 'invalid-length' | tooShortMessage(39)
        'a negative fixed length' | EntryPoint.OF | EnumSet.of(DIGITS) | KEEP | -1 | null || 'invalid-length' | tooShortMessage(39)
        'fixed length above a lowered cap' | EntryPoint.OF | PUNCTUATION_ONLY | KEEP | PUBLISHED_FLOOR_AND_MAXIMUM | 127 || 'maximum-length' | 'A password has at most 127 characters'
        'of with a zero cap' | EntryPoint.OF | NO_CLASSES | KEEP | 0 | 0 || 'invalid-maximum-length' | INVALID_CAP_MESSAGE
        'of with a negative cap' | EntryPoint.OF | PUNCTUATION_ONLY | KEEP | PUBLISHED_FLOOR_AND_MAXIMUM | -1 || 'invalid-maximum-length' | INVALID_CAP_MESSAGE
        'of without classes, KEEP' | EntryPoint.OF | NO_CLASSES | KEEP | CONFIGURED_LENGTH | null || 'no-character-classes' | NO_CLASSES_MESSAGE
        'of without classes, EXCLUDE' | EntryPoint.OF | NO_CLASSES | EXCLUDE | CONFIGURED_LENGTH | null || 'no-character-classes' | NO_CLASSES_MESSAGE
        'of without classes or a valid length' | EntryPoint.OF | NO_CLASSES | KEEP | 0 | null || 'no-character-classes' | NO_CLASSES_MESSAGE
        'an oversized request with the largest budget' | EntryPoint.OF | PUNCTUATION_ONLY | KEEP | RAISED_MAXIMUM | Integer.MAX_VALUE || 'maximum-length' | 'A password has at most 128 characters'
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
        def drawn = PasswordSample.observedCharacters(generator, SAMPLE_PASSWORDS)

        then:
        verifyAll {
            !expected.isEmpty()
            drawn.stream().toArray() == expected.chars().distinct().sorted().toArray()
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
        verifyAll {
            alphabet == expected
            lookAlikes.excluded().every { !alphabet.contains(it) }
        }

        where:
        [classes, lookAlikes, expected] << ALPHABET_ROWS
    }

    def "accepts a two-character alphabet without a refusal"() {
        when:
        PasswordGenerator.validateAlphabetSize(2, PasswordGenerator.Operation.SHORTEST)

        then:
        noExceptionThrown()
        log.empty
    }

    def "validates the alphabet size #size before attempting entropy calculations"() {
        given:
        def operation = PasswordGenerator.Operation.SHORTEST

        when:
        PasswordGenerator.validateAlphabetSize(size, operation)

        then:
        def exception = thrown(IllegalArgumentException)
        verifyAll {
            exception.message == 'A password needs an alphabet of at least 2 characters'
            log.matches('alphabet-too-small', 'shortest')
        }

        where:
        size << [0, 1]
    }

    private static boolean usesOnly(SecretText secret, CharacterClass characterClass, LookAlikes lookAlikes) {
        String alphabet = characterClass.characters()
        String excluded = lookAlikes.excluded()
        secret.reveal { char[] characters ->
            characters.every { char character -> alphabet.indexOf((int) character) >= 0 && excluded.indexOf((int) character) < 0 }
        }
    }

    private static PasswordGenerator.Options options(Integer maximumLength) {
        maximumLength == null ? null : PasswordGenerator.Options.builder().maximumLength(maximumLength).build()
    }

    private enum EntryPoint {
        SHORTEST('shortest'),
        OF('of')

        final String label

        EntryPoint(String label) {
            this.label = label
        }

        PasswordGenerator create(Set<CharacterClass> classes, LookAlikes lookAlikes, Integer length, PasswordGenerator.Options options) {
            switch (this) {
                case SHORTEST -> options == null ? PasswordGenerator.shortest(classes, lookAlikes) : PasswordGenerator.shortest(classes, lookAlikes, options)
                case OF -> options == null ? PasswordGenerator.of(classes, lookAlikes, length) : PasswordGenerator.of(classes, lookAlikes, length, options)
            }
        }
    }
}
