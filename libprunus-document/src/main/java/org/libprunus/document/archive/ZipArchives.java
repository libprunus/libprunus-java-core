package org.libprunus.document.archive;

import static org.libprunus.document.archive.ZipRefusal.INPUT_LIMIT;
import static org.libprunus.document.archive.ZipRefusal.INVALID_MEMBER_SIZE;
import static org.libprunus.document.archive.ZipRefusal.MEMBER_BATCH_MISMATCH;

import java.io.IOException;
import java.io.OutputStream;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.DocumentRefusal.ArchiveStage;

public final class ZipArchives {
    private ZipArchives() {}

    public static ZipResult write(ZipRequest request, OutputStream output) throws IOException {
        try {
            ZipRefusal refusal = preflight(request);
            if (refusal != null) {
                refusal.log(ArchiveStage.PREFLIGHT);
                return new ZipResult.Refused(refusal);
            }
            return ArchiveWriting.write(request, output);
        } catch (ArchiveCancelled cancelled) {
            return new ZipResult.Cancelled();
        }
    }

    private static @Nullable ZipRefusal preflight(ZipRequest request) throws ArchiveCancelled {
        ArchiveCancelled.check(request.cancelled());
        if (request.names().names().size() != request.memberCount()) {
            return MEMBER_BATCH_MISMATCH;
        }
        ZipRefusal memberLimitRefusal = request.memberLimitRefusal();
        if (memberLimitRefusal != null) {
            return memberLimitRefusal;
        }
        long remaining = request.limits().maximumInputBytes();
        for (ZipMember member : request.members()) {
            ArchiveCancelled.check(request.cancelled());
            long size = member.size();
            if (size < 0) {
                return INVALID_MEMBER_SIZE;
            }
            if (size > remaining) {
                return INPUT_LIMIT;
            }
            remaining -= size;
        }
        return null;
    }
}
