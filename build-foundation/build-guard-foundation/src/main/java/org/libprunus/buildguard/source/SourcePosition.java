package org.libprunus.buildguard.source;

import java.util.OptionalInt;

/**
 * A location in an input file.
 *
 * @param relativePath the relative path to the file
 * @param line the line number, if available
 * @param column the column number, if available
 */
public record SourcePosition(String relativePath, OptionalInt line, OptionalInt column) {}
