package org.libprunus.core.plugin.aot.log.fixture.typenodebuilder;

import org.libprunus.core.log.annotation.DoNotLog;

public class SuppressedAncestorBase {

    @DoNotLog
    public int suppressed;

    public int kept;
}
