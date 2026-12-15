package org.libprunus.file;

import static org.libprunus.file.OfficePackageAbort.AMBIGUOUS_MEMBER;
import static org.libprunus.file.OfficePackageAbort.INCONSISTENT_ENTRY;
import static org.libprunus.file.OfficePackageAbort.require;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

final class OfficePackageMemberNames {
    private final Map<String, OfficeZipMember> entries = new LinkedHashMap<>();
    private final Set<String> rawAliases = new HashSet<>();
    private final Set<String> directoryIdentities = new HashSet<>();
    private @Nullable OfficeZipMember contentTypes;

    void add(OfficeZipMember member, String rawName) {
        String effectiveName = member.entry().getName();
        boolean rawDirectory = rawName.endsWith("/");
        boolean effectiveDirectory = effectiveName.endsWith("/");
        require(rawDirectory == effectiveDirectory, INCONSISTENT_ENTRY);
        if (rawDirectory) {
            var entry = member.entry();
            require(
                    member.compression() == OfficeZipMember.Compression.STORED
                            && entry.getSize() == 0
                            && entry.getCompressedSize() == 0
                            && entry.getCrc() == 0,
                    INCONSISTENT_ENTRY);
            addDirectoryIdentity(rawName);
            if (!rawName.equals(effectiveName)) addDirectoryIdentity(effectiveName);
            return;
        }

        String rawIdentity = OfficePartName.memberIdentity(rawName);
        requireAvailable(rawIdentity);
        String effectiveIdentity =
                rawName.equals(effectiveName) ? rawIdentity : OfficePartName.memberIdentity(effectiveName);
        boolean hasAlias = !rawIdentity.equals(effectiveIdentity);
        if (hasAlias) requireAvailable(effectiveIdentity);

        entries.put(effectiveIdentity, member);
        if (hasAlias) rawAliases.add(rawIdentity);
        if (OfficePartName.CONTENT_TYPES.equals(rawName) && rawName.equals(effectiveName)) contentTypes = member;
    }

    private void addDirectoryIdentity(String name) {
        String directoryIdentity = OfficePartName.foldAsciiCase(name.substring(0, name.length() - 1));
        require(!hasPartIdentity(directoryIdentity), INCONSISTENT_ENTRY);
        directoryIdentities.add(directoryIdentity);
    }

    @Nullable
    OfficeZipMember contentTypes() {
        return contentTypes;
    }

    @Nullable
    OfficeZipMember find(String memberIdentity) {
        return entries.get(memberIdentity);
    }

    Set<Map.Entry<String, OfficeZipMember>> inCentralOrder() {
        return entries.entrySet();
    }

    private void requireAvailable(String memberIdentity) {
        require(!directoryIdentities.contains(memberIdentity), INCONSISTENT_ENTRY);
        require(!hasPartIdentity(memberIdentity), AMBIGUOUS_MEMBER);
    }

    private boolean hasPartIdentity(String memberIdentity) {
        return entries.containsKey(memberIdentity) || rawAliases.contains(memberIdentity);
    }
}
