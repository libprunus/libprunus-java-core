package org.libprunus.core.log.runtime;

import org.libprunus.core.annotation.NotApi;

@NotApi
public interface Loggable {

    void _libprunus_render(StringBuilderWithContext context);
}
