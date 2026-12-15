package org.libprunus.core.plugin.aot.log.fixture.svc;

public class ConcreteChainService extends MidChainService {

    @Override
    public String fetch(String query) {
        return "result:" + query;
    }
}
