package org.libprunus.ai.request.limits;

import org.jspecify.annotations.NullMarked;

@NullMarked
public final class InstructionLimits {

    public static final int MANIFEST_UTF8_BYTES = 33_554_432;
    public static final int VERSION_LENGTH = 1_024;

    private InstructionLimits() {}
}
