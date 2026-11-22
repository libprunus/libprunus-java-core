package org.libprunus.document.template;

/**
 * Where a marker starts in a text template.
 *
 * @param line the 1-based line
 * @param column the 1-based column, in UTF-16 chars
 */
public record TemplatePosition(int line, int column) {}
