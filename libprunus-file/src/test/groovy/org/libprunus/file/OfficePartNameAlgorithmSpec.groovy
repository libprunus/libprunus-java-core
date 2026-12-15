package org.libprunus.file

import spock.lang.Specification

class OfficePartNameAlgorithmSpec extends Specification {
    private static final OfficePackageRefusal MEMBER = OfficePackageRefusal.AMBIGUOUS_MEMBER
    private static final OfficePackageRefusal RELATIONSHIP = OfficePackageRefusal.RELATIONSHIPS_UNREADABLE
    private static final URI MAIN = new URI('/letters/main.xml')

    private static OfficePackageRefusal refusalOf(Closure body) {
        try {
            body.call()
            null
        } catch (OfficePackageAbort stopped) {
            ((OfficePackageInspection.Rejected) stopped.result()).reason()
        }
    }

    def "memberIdentity folds ASCII case and keeps every other escape and character as it is"() {
        expect:
        OfficePartName.memberIdentity(name) == identity

        where:
        name                     || identity
        'Letters/Main.XML'       || 'letters/main.xml'
        'letters/main.xml'       || 'letters/main.xml'
        'a:b'                    || 'a:b'
        'a%40'                   || 'a%40'
        'a%5B'                   || 'a%5b'
        'a%60'                   || 'a%60'
        'a%7B'                   || 'a%7b'
        'a%3A'                   || 'a%3a'
        'a%2C'                   || 'a%2c'
        'a%20'                   || 'a%20'
        'a%21'                   || 'a%21'
        'a%80'                   || 'a%80'
        'a%25'                   || 'a%25'
        'aé'                     || 'aé'
        'a/b/c.xml'              || 'a/b/c.xml'
        '[Content_Types].xml'    || '[content_types].xml'
        '[CONTENT_TYPES].XML'    || '[content_types].xml'
    }

    def "memberIdentity refuses names that are empty, rooted, malformed or carry a hidden separator or control"() {
        expect:
        refusalOf { OfficePartName.memberIdentity(name) } == MEMBER

        where:
        name << ['', '/a.xml', 'a b.xml', 'a\\b.xml', 'a?b', 'a#b', 'a%2Fb', 'a%2fb', 'a%5Cb', 'a%00', 'a%1F', 'a%7F',
                'a//b', 'a/', 'a/./b', 'a/../b', 'a.', 'a/b.', '.', '..', '...', 'a/%2E/b', 'a/%2E%2E/b', 'a/.%2E/b',
                'a%zz', 'a%']
    }

    def "memberIdentity refuses an escaped character the name could spell directly"() {
        expect:
        refusalOf { OfficePartName.memberIdentity(name) } == MEMBER

        where:
        name << ['a%41', 'a%5A', 'a%61', 'a%7A', 'a%30', 'a%39', 'a%2D', 'a%2E', 'a%2Eb', 'a%5F', 'a%7E',
                'a%C3%A9', 'a%c3%a9', 'a%F0%9F%98%80']
    }

    def "memberIdentity keeps a multibyte escape that is not a well formed iunreserved character"() {
        expect:
        OfficePartName.memberIdentity(name) == identity

        where:
        name                 || identity
        'a%C3'               || 'a%c3'
        'a%C3x'              || 'a%c3x'
        'a%C3%C3'            || 'a%c3%c3'
        'a%E0%80%80'         || 'a%e0%80%80'
        'a%ED%A0%80'         || 'a%ed%a0%80'
        'a%EF%BF%BF'         || 'a%ef%bf%bf'
        'a%F4%8F%BF%BF'      || 'a%f4%8f%bf%bf'
        'a%C0%80'            || 'a%c0%80'
        'a%F5%80%80%80'      || 'a%f5%80%80%80'
    }

    def "memberIdentity keeps the escapes for the space and exclamation mark"() {
        expect:
        OfficePartName.memberIdentity(name) == identity

        where:
        name   || identity
        'a%20' || 'a%20'
        'a%21' || 'a%21'
    }

    def "absoluteIdentity demands a rooted path without scheme, authority, query or fragment and without navigation"() {
        expect:
        refusalOf { OfficePartName.absoluteIdentity(new URI(value), OfficePartName.UNREADABLE_RELATIONSHIPS) } == refusal

        where:
        value                      || refusal
        '/letters/main.xml'        || null
        '/Letters/Main.xml'        || null
        'letters/main.xml'         || RELATIONSHIP
        ''                         || RELATIONSHIP
        '//host/x'                 || RELATIONSHIP
        '///x'                     || RELATIONSHIP
        'file:/x'                  || RELATIONSHIP
        '/x?y'                     || RELATIONSHIP
        '/x#y'                     || RELATIONSHIP
        '/a/../b'                  || RELATIONSHIP
        '/a/./b'                   || RELATIONSHIP
        '/a//b'                    || RELATIONSHIP
        '/a/'                      || RELATIONSHIP
        '/'                        || RELATIONSHIP
    }

    def "resolveTarget resolves a relationship target against the base of its source and keeps the spelling it was given"() {
        when:
        def resolved = OfficePartName.resolveTarget(base, target)

        then:
        verifyAll {
            resolved.partUri().toString() == uri
            resolved.partIdentity() == identity
        }

        where:
        base                    | target              || uri                      | identity
        MAIN                    | 'styles.xml'        || '/letters/styles.xml'    | 'letters/styles.xml'
        MAIN                    | './styles.xml'      || '/letters/styles.xml'    | 'letters/styles.xml'
        MAIN                    | '../media/Pic.png'  || '/media/Pic.png'         | 'media/pic.png'
        MAIN                    | '/media/pic.png'    || '/media/pic.png'         | 'media/pic.png'
        URI.create('/')         | 'letters/main.xml'  || '/letters/main.xml'      | 'letters/main.xml'
        MAIN                    | 'a/../b.xml'        || '/letters/b.xml'         | 'letters/b.xml'
        MAIN                    | 'a%3Ab.xml'         || '/letters/a%3Ab.xml'     | 'letters/a%3ab.xml'
    }

    def "resolveTarget refuses targets that are malformed, external in shape, empty, escaping the package root or hiding dot segments"() {
        expect:
        refusalOf { OfficePartName.resolveTarget(MAIN, target) } == RELATIONSHIP

        where:
        target << ['', 'a b', 'https://example.org/x', 'mailto:a@b', '//host/x', 'x?y', 'x#y', 'a//b',
                'a/', '%2E%2E/x.xml', 'a/%2E/b', 'x.', 'a/...', 'a%2Fb', 'a%5Cb', 'a%00', 'a%1F', 'a%7F', '/',
                'a%41.xml', '../../x.xml', '/../x']
    }

    def "memberIdentity refuses an escaped character inside an iunreserved range and keeps one just outside it"() {
        expect:
        refusalOf { OfficePartName.memberIdentity('a' + escape) } == refusal

        where:
        escape                 || refusal
        '%C2%80'               || null
        '%C2%9F'               || null
        '%C2%A0'               || MEMBER
        '%DF%BF'               || MEMBER
        '%E0%9F%BF'            || null
        '%E0%A0%80'            || MEMBER
        '%ED%9F%BF'            || MEMBER
        '%ED%A0%80'            || null
        '%EE%80%80'            || null
        '%EF%A3%BF'            || null
        '%EF%A4%80'            || MEMBER
        '%EF%B7%8F'            || MEMBER
        '%EF%B7%90'            || null
        '%EF%B7%AF'            || null
        '%EF%B7%B0'            || MEMBER
        '%EF%BF%AF'            || MEMBER
        '%EF%BF%B0'            || null
        '%F0%8F%BF%BF'         || null
        '%F0%90%80%80'         || MEMBER
        '%F0%9F%BF%BD'         || MEMBER
        '%F0%9F%BF%BE'         || null
        '%F3%9F%BF%BD'         || MEMBER
        '%F3%9F%BF%BE'         || null
        '%F3%A0%BF%BF'         || null
        '%F3%A1%80%80'         || MEMBER
        '%F3%AF%BF%BD'         || MEMBER
        '%F3%AF%BF%BE'         || null
        '%F4%80%80%80'         || null
    }

    def "memberIdentity accepts a literal character inside the iunreserved ranges and refuses one outside them"() {
        expect:
        refusalOf { OfficePartName.memberIdentity('a' + new String(Character.toChars(point))) } == refusal

        where:
        point    || refusal
        0x7f     || MEMBER
        0x80     || MEMBER
        0xa1     || null
        0xd7ff   || null
        0xf900   || null
        0xfdcf   || null
        0xfdf0   || null
        0xffef   || null
        0x10000  || null
        0x1fffd  || null
        0xe1000  || null
        0xefffd  || null
    }

    def "foldAsciiCase edges are the capital letters A and Z"() {
        expect:
        OfficePartName.foldAsciiCase(value) == folded

        where:
        value   || folded
        'AZ'    || 'az'
        '@A['   || '@a['
        'aAzZ'  || 'aazz'
    }
}
