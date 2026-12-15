package org.libprunus.file;

import static org.libprunus.file.FileInspectionRefusalLog.Rule.MALFORMED_XML;
import static org.libprunus.file.FileInspectionRefusalLog.Stage.RELATIONSHIPS;
import static org.libprunus.file.OfficePackageAbort.AMBIGUOUS_MEMBER;
import static org.libprunus.file.OfficePackageAbort.require;

import java.net.URI;
import java.net.URISyntaxException;

final class OfficePartName {
    static final OfficePackageAbort.Check UNREADABLE_RELATIONSHIPS =
            new OfficePackageAbort.Check(OfficePackageRefusal.RELATIONSHIPS_UNREADABLE, MALFORMED_XML, RELATIONSHIPS);
    static final String CONTENT_TYPES = "[Content_Types].xml";
    static final String CONTENT_TYPES_IDENTITY = foldAsciiCase(CONTENT_TYPES);
    private static final String RELATIONSHIPS_DIRECTORY = "_rels/";
    private static final String RELATIONSHIPS_EXTENSION = ".rels";
    static final String ROOT_RELATIONSHIPS = RELATIONSHIPS_DIRECTORY + RELATIONSHIPS_EXTENSION;

    private OfficePartName() {}

    static String memberIdentity(String memberName) {
        if (memberName.startsWith("[") && CONTENT_TYPES_IDENTITY.equals(foldAsciiCase(memberName))) {
            return CONTENT_TYPES_IDENTITY;
        }
        return absoluteIdentity(partUri(memberName), AMBIGUOUS_MEMBER);
    }

    static URI partUri(String memberName) {
        return parseUri("/" + memberName, AMBIGUOUS_MEMBER);
    }

    static URI parseUri(String spelling, OfficePackageAbort.Check check) {
        try {
            return new URI(spelling);
        } catch (URISyntaxException invalid) {
            throw OfficePackageAbort.refused(check);
        }
    }

    static String absoluteIdentity(URI partUri, OfficePackageAbort.Check check) {
        String absolutePath = requirePath(partUri, check);
        require(absolutePath.startsWith("/"), check);
        String relativePath = absolutePath.substring(1);
        validateSegments(relativePath, Navigation.FORBID, check);
        return foldAsciiCase(relativePath);
    }

    static ResolvedTarget resolveTarget(URI resolutionBase, String spelling) {
        URI target = parseUri(spelling, UNREADABLE_RELATIONSHIPS);
        String targetPath = requirePath(target, UNREADABLE_RELATIONSHIPS);
        validateSegments(
                targetPath.startsWith("/") ? targetPath.substring(1) : targetPath,
                Navigation.ALLOW,
                UNREADABLE_RELATIONSHIPS);
        URI partUri = resolutionBase.resolve(target).normalize();
        return new ResolvedTarget(partUri, absoluteIdentity(partUri, UNREADABLE_RELATIONSHIPS));
    }

    static boolean isRelationships(String memberIdentity) {
        return memberIdentity.endsWith(RELATIONSHIPS_EXTENSION) && relationshipFileStart(memberIdentity) >= 0;
    }

    static boolean isPart(String memberIdentity) {
        return !CONTENT_TYPES_IDENTITY.equals(memberIdentity) && !isRelationships(memberIdentity);
    }

    static String relationshipsFor(String sourcePartIdentity) {
        int fileStart = sourcePartIdentity.lastIndexOf('/') + 1;
        return sourcePartIdentity.substring(0, fileStart)
                + RELATIONSHIPS_DIRECTORY
                + sourcePartIdentity.substring(fileStart)
                + RELATIONSHIPS_EXTENSION;
    }

    static String relationshipSource(String relationshipIdentity) {
        int fileStart = relationshipIdentity.lastIndexOf('/') + 1;
        int sourceEnd = relationshipIdentity.length() - RELATIONSHIPS_EXTENSION.length();
        require(sourceEnd > fileStart, UNREADABLE_RELATIONSHIPS);
        return relationshipIdentity.substring(0, fileStart - RELATIONSHIPS_DIRECTORY.length())
                + relationshipIdentity.substring(fileStart, sourceEnd);
    }

    private static int relationshipFileStart(String memberIdentity) {
        int fileStart = memberIdentity.lastIndexOf('/') + 1;
        int directoryStart = fileStart - RELATIONSHIPS_DIRECTORY.length();
        return directoryStart >= 0
                        && (directoryStart == 0 || memberIdentity.charAt(directoryStart - 1) == '/')
                        && memberIdentity.startsWith(RELATIONSHIPS_DIRECTORY, directoryStart)
                ? fileStart
                : -1;
    }

    private static String requirePath(URI value, OfficePackageAbort.Check check) {
        if (value.isAbsolute()
                || value.getRawQuery() != null
                || value.getRawFragment() != null
                || value.toString().startsWith("//")) {
            throw OfficePackageAbort.refused(check);
        }
        return value.getRawPath();
    }

    private static void validateSegments(String rawPath, Navigation navigation, OfficePackageAbort.Check check) {
        int segmentStart = 0;
        for (int index = 0; index <= rawPath.length(); ) {
            if (index == rawPath.length() || rawPath.charAt(index) == '/') {
                int length = index - segmentStart;
                require(length > 0, check);
                if (rawPath.charAt(index - 1) == '.') {
                    require(
                            navigation == Navigation.ALLOW
                                    && (length == 1 || (length == 2 && rawPath.charAt(segmentStart) == '.')),
                            check);
                }
                segmentStart = ++index;
            } else if (rawPath.charAt(index) == '%') {
                validateEscape(rawPath, index, check);
                index += 3;
            } else {
                int point = rawPath.codePointAt(index);
                require(point < 128 || isUcschar(point), check);
                index += Character.charCount(point);
            }
        }
    }

    private static void validateEscape(String rawPath, int offset, OfficePackageAbort.Check check) {
        int first = escapedByte(rawPath, offset);
        require(first > 0x1f && first != 0x7f && first != '/' && first != '\\' && !isAsciiUnreserved(first), check);
        if (first < 0xc2 || first > 0xf4) return;
        int width = first < 0xe0 ? 2 : first < 0xf0 ? 3 : 4;
        int point = first & (0x7f >> width);
        for (int index = 1; index < width; index++) {
            int next = offset + 3 * index;
            if (next >= rawPath.length() || rawPath.charAt(next) != '%') return;
            int continuation = escapedByte(rawPath, next);
            if ((continuation & 0xc0) != 0x80) return;
            point = (point << 6) | (continuation & 0x3f);
        }
        int minimum = switch (width) {
            case 2 -> 0x80;
            case 3 -> 0x800;
            default -> 0x10000;
        };
        require(point < minimum || !isUcschar(point), check);
    }

    private static int escapedByte(String rawPath, int offset) {
        return Character.digit(rawPath.charAt(offset + 1), 16) * 16 + Character.digit(rawPath.charAt(offset + 2), 16);
    }

    private static boolean isAsciiUnreserved(int point) {
        return (point >= 'A' && point <= 'Z')
                || (point >= 'a' && point <= 'z')
                || (point >= '0' && point <= '9')
                || point == '-'
                || point == '.'
                || point == '_'
                || point == '~';
    }

    private static boolean isUcschar(int point) {
        return (point >= 0xa0 && point <= 0xd7ff)
                || (point >= 0xf900 && point <= 0xfdcf)
                || (point >= 0xfdf0 && point <= 0xffef)
                || (point >= 0x10000 && point <= 0xdfffd && (point & 0xffff) <= 0xfffd)
                || (point >= 0xe1000 && point <= 0xefffd);
    }

    static String foldAsciiCase(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character >= 'A' && character <= 'Z') {
                char[] folded = value.toCharArray();
                for (int remaining = index; remaining < folded.length; remaining++) {
                    char next = folded[remaining];
                    if (next >= 'A' && next <= 'Z') folded[remaining] = (char) (next + ('a' - 'A'));
                }
                return new String(folded);
            }
        }
        return value;
    }

    record ResolvedTarget(URI partUri, String partIdentity) {}

    private enum Navigation {
        ALLOW,
        FORBID
    }
}
