package org.libprunus.buildguard.classfile.fixture;

import java.util.function.ToIntFunction;

public class MemberSites {
    private static int count;

    public static int direct() {
        return count;
    }

    public static ToIntFunction<String> indirect() {
        return Integer::parseInt;
    }
}
