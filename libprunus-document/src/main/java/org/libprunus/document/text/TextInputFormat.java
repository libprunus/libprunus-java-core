package org.libprunus.document.text;

enum TextInputFormat {
    TXT("txt"),
    MARKDOWN("md"),
    DOCX("docx"),
    DOCM("docm"),
    DOC("doc"),
    PDF("pdf"),
    CSV("csv"),
    JSON("json"),
    UNSUPPORTED("");

    private static final TextInputFormat[] FORMATS = values();
    private final String suffix;

    TextInputFormat(String suffix) {
        this.suffix = suffix;
    }

    static TextInputFormat fromOriginalName(String name) {
        for (TextInputFormat format : FORMATS) {
            if (format != UNSUPPORTED && format.matches(name)) return format;
        }
        return UNSUPPORTED;
    }

    private boolean matches(String name) {
        int start = name.length() - suffix.length();
        if (start < 1 || name.charAt(start - 1) != '.') return false;
        for (int index = 0; index < suffix.length(); index++) {
            char letter = name.charAt(start + index);
            if (letter >= 'A' && letter <= 'Z') letter += 'a' - 'A';
            if (letter != suffix.charAt(index)) return false;
        }
        return true;
    }
}
