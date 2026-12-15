package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;
import static org.libprunus.document.mail.MailReading.Reason.UNSUPPORTED;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.apache.james.mime4j.stream.BodyDescriptor;
import org.apache.james.mime4j.stream.RawBody;
import org.apache.james.mime4j.stream.RawField;
import org.apache.james.mime4j.stream.RawFieldParser;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.mail.MailReading.Attachment;
import org.libprunus.document.mail.MailReading.Disposition;
import org.libprunus.document.mail.MailReading.Kind;

final class MailEntity {
    private static final Pattern BOUNDARY = Pattern.compile("[a-zA-Z0-9'()+_,./:=? -]{0,69}[a-zA-Z0-9'()+_,./:=?-]");
    private final @Nullable MailEntity parent;
    private final MailCollector collector;
    private @Nullable RawBody type;
    private @Nullable RawBody disposition;
    private @Nullable String contentId;
    private Optional<String> start = Optional.empty();
    private int children;
    private int selected;
    private Role role = Role.HEADERS;
    private Selection selection = Selection.NONE;

    enum Role {
        HEADERS,
        READY,
        MIXED,
        RELATED,
        ALTERNATIVE,
        PLAIN,
        HTML,
        RTF,
        SKIP,
        INVENTORY,
        COMPLETE
    }

    private enum Selection {
        NONE,
        OFFERED,
        RETAINED
    }

    MailEntity(MailCollector collector) {
        this.collector = collector;
        this.parent = null;
    }

    private MailEntity(MailEntity parent) {
        this.collector = parent.collector;
        this.parent = parent;
    }

    MailEntity child() {
        switch (role) {
            case MIXED, RELATED, ALTERNATIVE, INVENTORY -> children++;
            default -> throw refuse(INVALID_CONTENT);
        }
        return new MailEntity(this);
    }

    void field(RawField field, String value) {
        require(Role.HEADERS);
        switch (field.getNameLowerCase()) {
            case "content-type" -> {
                if (type == null) type = RawFieldParser.DEFAULT.parseRawBody(field);
            }
            case "content-disposition" -> {
                if (disposition == null) disposition = RawFieldParser.DEFAULT.parseRawBody(field);
            }
            case "content-id" -> {
                if (contentId == null) contentId = value;
            }
            default -> {
                // Other fields do not select a body.
            }
        }
    }

    void endHeaders() {
        require(Role.HEADERS);
        role = Role.READY;
    }

    Role select(BodyDescriptor descriptor, boolean multipart) {
        require(Role.READY);
        String media = descriptor.getMimeType().toLowerCase(Locale.ROOT);
        if (type != null) {
            String declared = type.getValue().strip().toLowerCase(Locale.ROOT);
            int slash = declared.indexOf('/');
            if (slash >= 0)
                declared = declared.substring(0, slash).stripTrailing() + "/"
                        + declared.substring(slash + 1).stripLeading();
            if (declared.startsWith("multipart/") != multipart || declared.equals("multipart")) {
                throw refuse(INVALID_CONTENT);
            }
            if (multipart
                    && (!declared.equals(media)
                            || descriptor.getBoundary() == null
                            || !BOUNDARY.matcher(descriptor.getBoundary()).matches())) {
                throw refuse(INVALID_CONTENT);
            }
        }
        role = classify(media, multipart);
        type = null;
        disposition = null;
        contentId = null;
        return role;
    }

    private Role classify(String media, boolean multipart) {
        if (parent != null && parent.role == Role.INVENTORY) return Role.INVENTORY;
        var identifier = Optional.ofNullable(contentId).filter(value -> !value.isEmpty());
        boolean related = parent != null && parent.role == Role.RELATED;
        boolean resource = parent != null && related && !parent.matchesRoot(identifier);
        boolean alternative = parent != null && parent.role == Role.ALTERNATIVE;
        var name = MailParameters.select(disposition, "filename").or(() -> MailParameters.select(type, "name"));
        var presentation = presentation(resource);
        var kind = switch (media) {
            case "message/rfc822", "message/global" -> Kind.MESSAGE;
            default ->
                (media.startsWith("message/")
                                        || media.startsWith("multipart/")
                                        || media.startsWith("application/") && !media.equals("application/rtf"))
                                && name.isEmpty()
                                && presentation == Disposition.UNSPECIFIED
                        ? Kind.OTHER
                        : Kind.FILE;
        };
        boolean text = media.startsWith("text/") || media.equals("application/rtf");
        boolean separateInline = parent != null
                && !related
                && identifier.isPresent()
                && presentation == Disposition.INLINE
                && !(alternative && text);
        if (resource
                || presentation == Disposition.ATTACHMENT
                || name.isPresent() && !(parent == null && multipart)
                || separateInline
                || !multipart && !text) {
            if (collector.reading()) {
                collector.attachment(Attachment.builder()
                        .kind(kind)
                        .disposition(presentation)
                        .name(name)
                        .mediaType(
                                Optional.ofNullable(type).map(RawBody::getValue).filter(value -> !value.isEmpty()))
                        .contentId(identifier)
                        .build());
            }
            return Role.INVENTORY;
        }
        if (multipart) {
            return switch (media) {
                case "multipart/alternative" -> Role.ALTERNATIVE;
                case "multipart/related" -> {
                    start = MailParameters.select(type, "start").map(MailEntity::bare);
                    yield Role.RELATED;
                }
                default -> Role.MIXED;
            };
        }
        Role result = switch (media) {
            case "text/plain" -> Role.PLAIN;
            case "text/html" -> Role.HTML;
            case "text/rtf", "application/rtf" -> Role.RTF;
            default -> Role.SKIP;
        };
        if (result == Role.SKIP && !alternative && collector.reading()) throw refuse(UNSUPPORTED);
        selection = result == Role.SKIP ? Selection.OFFERED : Selection.RETAINED;
        return result;
    }

    private Disposition presentation(boolean resource) {
        if (disposition == null) return resource ? Disposition.INLINE : Disposition.UNSPECIFIED;
        return switch (disposition.getValue().toLowerCase(Locale.ROOT)) {
            case "inline" -> Disposition.INLINE;
            default -> Disposition.ATTACHMENT;
        };
    }

    private boolean matchesRoot(Optional<String> identifier) {
        boolean matches = start.isEmpty() ? children == 1 : start.equals(identifier.map(MailEntity::bare));
        if (matches) selected++;
        return matches;
    }

    private static String bare(String value) {
        String trimmed = value.strip();
        return trimmed.startsWith("<") && trimmed.endsWith(">") ? trimmed.substring(1, trimmed.length() - 1) : trimmed;
    }

    void endMultipart() {
        if (children == 0) throw refuse(INVALID_CONTENT);
        switch (role) {
            case RELATED -> {
                if (selected != 1) throw refuse(INVALID_CONTENT);
            }
            case ALTERNATIVE -> {
                if (selection == Selection.OFFERED && collector.reading()) throw refuse(UNSUPPORTED);
            }
            case MIXED, INVENTORY -> {}
            default -> throw refuse(INVALID_CONTENT);
        }
        role = Role.COMPLETE;
    }

    void finish() {
        switch (role) {
            case COMPLETE, INVENTORY, PLAIN, HTML, RTF, SKIP -> {
                if (parent != null && parent.selection != Selection.RETAINED) {
                    if (selection != Selection.NONE) parent.selection = selection;
                }
            }
            default -> throw refuse(INVALID_CONTENT);
        }
    }

    void require(Role expected) {
        if (role != expected) throw refuse(INVALID_CONTENT);
    }
}
