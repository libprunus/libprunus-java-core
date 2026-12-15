package org.libprunus.json;

public record LineColumn(long line, long column) {

    public LineColumn {
        if (line < 1) {
            throw new IllegalArgumentException("line must be at least 1: " + line);
        }
        if (column < 1) {
            throw new IllegalArgumentException("column must be at least 1: " + column);
        }
    }
}
