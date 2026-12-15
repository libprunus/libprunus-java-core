package org.libprunus.core.log.runtime;

/** Lets package-internal lambdas implement renderers while {@link TypeRenderer} stays sealed. */
non-sealed interface NonSealedTypeRenderer extends TypeRenderer {}
