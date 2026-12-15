package org.libprunus.ai.cache;

import org.libprunus.core.bytes.Bytes;

@FunctionalInterface
interface HmacSha256 {

    Bytes authenticate(Bytes framedInput);
}
