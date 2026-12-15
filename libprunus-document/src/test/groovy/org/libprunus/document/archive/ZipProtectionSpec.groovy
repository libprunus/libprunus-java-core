package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.*
import static org.libprunus.document.archive.fixture.NamingFixtures.batch

import org.libprunus.document.archive.fixture.ArchiveTarget
import spock.lang.Specification

class ZipProtectionSpec extends Specification {
    private static final String OTHER_PASSWORD_VALUE = "another sample value"

    def "borrows the caller password and redacts it in the printable protection"() {
        given:
        def original = PASSWORD_VALUE.toCharArray()
        def other = OTHER_PASSWORD_VALUE.toCharArray()

        when:
        def first = new ZipProtection.Password(ZipEncryption.AES_256, original)
        def second = new ZipProtection.Password(ZipEncryption.AES_256, other)

        then:
        verifyAll {
            first.encryption() == ZipEncryption.AES_256
            first.password().is(original)
            first.toString() == second.toString()
            !first.toString().contains(PASSWORD_VALUE)
        }

        cleanup:
        Arrays.fill(original, (char) 0)
        Arrays.fill(other, (char) 0)
    }

    def "requires #parameter when constructing password protection"() {
        given:
        def password = passwordValue?.toCharArray()

        when:
        new ZipProtection.Password(encryption, password)

        then:
        def failure = thrown(NullPointerException)
        failure.message == parameter

        cleanup:
        if (password != null) {
            Arrays.fill(password, (char) 0)
        }

        where:
        encryption           | passwordValue  || parameter
        null                 | PASSWORD_VALUE || "encryption"
        ZipEncryption.AES_256 | null           || "password"
    }

    def "preserves the caller password after a #outcome result"() {
        given:
        def original = PASSWORD_VALUE.toCharArray()
        def input = source("x")
        def nameBatch = batch(["item.txt"])
        def request = request(names: nameBatch, members: [new ZipMember(1, input)], limits: limits(1, byteLimit),
                protection: protection(mode, original), cancelled: { cancelled })
        def output = new ArchiveTarget()

        when:
        def result = ZipArchives.write(request, output)

        then:
        verifyAll {
            outcome == ZipResult.Written ? result == new ZipResult.Written(output.size()) : result == outcome
            original == PASSWORD_VALUE.toCharArray()
        }

        cleanup:
        Arrays.fill(original, (char) 0)

        where:
        mode                     | byteLimit | cancelled || outcome
        ZipEncryption.AES_256    | 1L        | false     || ZipResult.Written
        ZipEncryption.ZIP_CRYPTO | 1L        | false     || ZipResult.Written
        ZipEncryption.AES_256    | 0L        | false     || new ZipResult.Refused(ZipRefusal.INPUT_LIMIT)
        ZipEncryption.ZIP_CRYPTO | 1L        | true      || new ZipResult.Cancelled()
    }

    def "preserves the caller password after a real IO failure"() {
        given:
        def original = PASSWORD_VALUE.toCharArray()
        def input = source("x")
        input.failAt = 0
        def nameBatch = batch(["item.txt"])
        def request = request(nameBatch, [new ZipMember(1, input)], limits(1, 1), protection(mode, original))
        def output = new ArchiveTarget()

        when:
        ZipArchives.write(request, output)

        then:
        def failure = thrown(IOException)
        verifyAll {
            failure.is(input.failure)
            original == PASSWORD_VALUE.toCharArray()
            input.consumed == 0
            input.closes == 0
            output.closes == 0
        }

        cleanup:
        Arrays.fill(original, (char) 0)

        where:
        mode << ZipEncryption.values()
    }
}
