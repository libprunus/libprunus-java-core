package org.libprunus.file;

import static java.lang.System.Logger.Level.DEBUG;

import java.util.Locale;

final class FileInspectionRefusalLog {
    private static final System.Logger LOGGER = System.getLogger(FileInspectionRefusalLog.class.getName());

    private FileInspectionRefusalLog() {}

    static void log(Rule rule, Stage stage) {
        if (LOGGER.isLoggable(DEBUG)) LOGGER.log(DEBUG, message(rule, stage));
    }

    static void invalidSetting(Stage stage, String setting) {
        if (LOGGER.isLoggable(DEBUG)) {
            LOGGER.log(DEBUG, message(Rule.INVALID_SETTING, stage) + " setting=" + setting);
        }
    }

    private static String message(Rule rule, Stage stage) {
        return stage.inspection + " refused: rule=" + rule.label + " stage=" + stage.label;
    }

    private static String label(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    enum Rule {
        FORMAT,
        ENCRYPTED,
        EXPANDED_BYTES,
        MEMBERS,
        COMPLEXITY,
        AMBIGUOUS_MEMBER,
        INCONSISTENT_ENTRY,
        MALFORMED_XML,
        XML_DEPTH,
        XML_NODES,
        DTD,
        ENTITY,
        XINCLUDE,
        CONTENT_TYPE_ENTRIES,
        RELATIONSHIPS_PER_SOURCE,
        RELATIONSHIPS_PER_PACKAGE,
        INVALID_SETTING,
        CANCELLATION;

        private final String label = label(this);
    }

    enum Stage {
        PATH("File inspection"),
        STREAM("File inspection"),
        LIMIT_SETTINGS("File inspection"),
        PACKAGE("Office inspection"),
        REQUEST("Office inspection"),
        CONTENT_TYPES("Office inspection"),
        RELATIONSHIPS("Office inspection"),
        PART("Office inspection");

        private final String inspection;
        private final String label = label(this);

        Stage(String inspection) {
            this.inspection = inspection;
        }
    }
}
