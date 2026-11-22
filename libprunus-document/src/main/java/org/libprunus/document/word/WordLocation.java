package org.libprunus.document.word;

/**
 * Where a paragraph sits, as Word shows it.
 *
 * @param story the story holding the paragraph
 * @param storyNumber 1 for the body; the 1-based section for a header or footer, 0 when no section uses it; the
 *     1-based note or comment, separators excluded
 * @param paragraph the 1-based paragraph within the story, table cells included
 */
public record WordLocation(WordStory story, int storyNumber, int paragraph) {}
