package org.libprunus.core.plugin.aot.log.fixture.methodplan;

import org.libprunus.core.log.annotation.DoLog;

interface LogOutputAllDiamondRight {

    @DoLog
    String resolve(String key);
}
