package org.libprunus.ai.protocol;

import org.libprunus.ai.cache.CacheBlockBytes.ToolBlock;
import org.libprunus.ai.request.FunctionTool;
import org.libprunus.ai.request.NamedValue;
import org.libprunus.core.annotation.NotApi;

@NotApi
public interface CompiledBlockProjection {

    BlockEncoding projectBinding(NamedValue value, int maximumBytes);

    @NotApi
    ToolBlock projectTool(String providerName, FunctionTool tool);
}
