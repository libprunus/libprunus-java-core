package org.libprunus.core.file;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;

public final class OwnerOnlyFiles {
    private static final String POSIX_VIEW = "posix";
    private static final String ACL_VIEW = "acl";
    private static final String ACL_ATTRIBUTE_NAME = "acl:acl";

    private static final FileAttribute<?> POSIX_OWNER_ONLY =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

    // DELETE and SYNCHRONIZE are needed so the owner can still remove the file and open it for I/O.
    private static final Set<AclEntryPermission> OWNER_PERMISSIONS = Set.of(
            AclEntryPermission.READ_DATA,
            AclEntryPermission.WRITE_DATA,
            AclEntryPermission.APPEND_DATA,
            AclEntryPermission.READ_NAMED_ATTRS,
            AclEntryPermission.WRITE_NAMED_ATTRS,
            AclEntryPermission.READ_ATTRIBUTES,
            AclEntryPermission.WRITE_ATTRIBUTES,
            AclEntryPermission.READ_ACL,
            AclEntryPermission.DELETE,
            AclEntryPermission.SYNCHRONIZE);

    private OwnerOnlyFiles() {}

    /**
     * The attribute that makes a file readable and writable by its creator alone, to be passed when the file is created.
     *
     * @throws UnsupportedOperationException when the default file system has neither a posix nor an acl view
     */
    public static FileAttribute<?> creationAttribute() throws IOException {
        var views = FileSystems.getDefault().supportedFileAttributeViews();
        if (views.contains(POSIX_VIEW)) {
            return POSIX_OWNER_ONLY;
        }
        if (views.contains(ACL_VIEW)) {
            return ownerOnlyAcl();
        }
        throw new UnsupportedOperationException("Owner-only file creation unavailable");
    }

    private static FileAttribute<List<AclEntry>> ownerOnlyAcl() throws IOException {
        var owner = FileSystems.getDefault()
                .getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        var entries = List.of(AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(OWNER_PERMISSIONS)
                .build());
        return new FileAttribute<>() {
            @Override
            public String name() {
                return ACL_ATTRIBUTE_NAME;
            }

            @Override
            public List<AclEntry> value() {
                return entries;
            }
        };
    }
}
