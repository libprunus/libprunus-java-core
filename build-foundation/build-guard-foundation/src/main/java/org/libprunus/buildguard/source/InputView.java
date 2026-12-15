package org.libprunus.buildguard.source;

import java.util.Set;

public interface InputView {

    InputKind kind();

    Set<String> capabilities();

    Iterable<InputNode> nodes();

    <T> T view(Class<T> viewType);
}
