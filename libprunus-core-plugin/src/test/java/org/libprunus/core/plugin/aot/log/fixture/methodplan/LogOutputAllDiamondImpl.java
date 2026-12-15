package org.libprunus.core.plugin.aot.log.fixture.methodplan;

public class LogOutputAllDiamondImpl implements LogOutputAllDiamondLeft, LogOutputAllDiamondRight {

    @Override
    public String resolve(String input) {
        return input;
    }
}
