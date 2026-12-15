package org.libprunus.document.template.mapping;

import org.libprunus.core.text.Utf16;

public record HiddenText(String languageTag, String copyVersion, String literal) {
    public static final HiddenText DEFAULT = new HiddenText("en", "1", "Unavailable");

    public HiddenText {
        check(languageTag);
        check(copyVersion);
        check(literal);
    }

    private static void check(String value) {
        if (value.isBlank()
                || value.length() > MappingLimits.DEFAULT.maximumSingleValueCharacters
                || !value.codePoints()
                        .allMatch(scalar -> Utf16.isScalar(scalar)
                                && !Character.isISOControl(scalar)
                                && scalar != 0x2028
                                && scalar != 0x2029)) {
            throw new IllegalArgumentException("Invalid single-line text");
        }
    }
}
