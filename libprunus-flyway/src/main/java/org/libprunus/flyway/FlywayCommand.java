package org.libprunus.flyway;

public enum FlywayCommand {
    MIGRATE("migrate"),
    VALIDATE("validate"),
    INFO("info"),
    REPAIR("repair"),
    BASELINE("baseline");

    private static final java.util.Map<String, FlywayCommand> COMMANDS = java.util.Arrays.stream(values())
            .collect(java.util.stream.Collectors.toUnmodifiableMap(value -> value.spelling, value -> value));

    private final String spelling;

    FlywayCommand(String spelling) {
        this.spelling = spelling;
    }

    public static FlywayCommand parse(String value) {
        var command = COMMANDS.get(value.toLowerCase(java.util.Locale.ROOT));
        if (command == null) {
            throw new IllegalArgumentException("Unknown Flyway command");
        }
        return command;
    }
}
