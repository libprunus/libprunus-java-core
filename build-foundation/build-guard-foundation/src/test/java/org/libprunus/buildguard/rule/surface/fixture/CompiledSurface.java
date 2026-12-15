package org.libprunus.buildguard.rule.surface.fixture;

import java.sql.SQLException;

public final class CompiledSurface {
    private CompiledSurface() {}

    public static final class Accepted {
        private static final int COUNT = 1;

        private Accepted() {}

        public char[] characters() {
            return new char[COUNT];
        }
    }

    public static final class Refused {
        public static int count;

        public Refused() {}

        public byte[][] bytes() throws SQLException {
            return new byte[count][];
        }
    }
}
