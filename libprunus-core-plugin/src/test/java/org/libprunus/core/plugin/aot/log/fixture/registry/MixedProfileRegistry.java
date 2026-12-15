package org.libprunus.core.plugin.aot.log.fixture.registry;

import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.annotation.MethodLoggingProfile;
import org.libprunus.core.log.annotation.ToStringProfile;

@LogRegistry
@MethodLoggingProfile(
        includePackages = {"sample.svc"},
        includeClassSuffixes = {"Service"})
@ToStringProfile(
        includePackages = {"  sample.dto  ", " "},
        excludePackages = {"  sample.dto.hidden  ", " "},
        includeClassSuffixes = {"  Dto  ", " "})
public interface MixedProfileRegistry {}
