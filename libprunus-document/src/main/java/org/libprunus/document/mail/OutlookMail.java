package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.COMPLEXITY_LIMIT;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.apache.poi.hsmf.datatypes.AttachmentChunks;
import org.apache.poi.hsmf.datatypes.RecipientChunks;
import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.Entry;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.util.RecordFormatException;
import org.libprunus.document.mail.MailReading.Disposition;
import org.libprunus.document.mail.MailReading.Kind;
import org.libprunus.document.mail.MailReading.Reason;
import org.libprunus.document.mail.MessageProperties.Storage;
import org.libprunus.document.mail.MessageProperties.Tag;
import org.libprunus.file.CompoundFileInspection;

final class OutlookMail {
    private static final Instant FILETIME_EPOCH = Instant.parse("1601-01-01T00:00:00Z");
    private static final long TICKS_PER_SECOND = 10_000_000;

    private final MailCollector collector;
    private final MessageProperties message;
    private final Map<Long, DirectoryNode> attachments = new TreeMap<>();
    private final Map<Recipient, List<MessageProperties>> recipients = new EnumMap<>(Recipient.class);
    private final Set<String> transport;

    private OutlookMail(DirectoryNode root, MailCollector collector) throws IOException {
        this.collector = collector;
        message = new MessageProperties(root, collector);
        Map<Long, DirectoryNode> addresses = new TreeMap<>();
        for (Entry entry : root) {
            collector.check();
            String name = entry.getName();
            if (name.regionMatches(true, 0, AttachmentChunks.PREFIX, 0, AttachmentChunks.PREFIX.length())) {
                add(attachments, entry, AttachmentChunks.PREFIX);
            } else if (name.regionMatches(true, 0, RecipientChunks.PREFIX, 0, RecipientChunks.PREFIX.length())) {
                add(addresses, entry, RecipientChunks.PREFIX);
            }
        }
        message.checkCounts(addresses.size(), attachments.size());
        for (DirectoryNode directory : addresses.values()) {
            collector.check();
            var properties = new MessageProperties(directory, Storage.RECIPIENT, message);
            Recipient recipient = Recipient.of(properties.number(Tag.RECIPIENT_TYPE, 0));
            recipients.computeIfAbsent(recipient, ignored -> new ArrayList<>()).add(properties);
        }
        Identity identity = Identity.of(message.text(Tag.CLASS).orElse(""));
        if (identity == Identity.OTHER_ITEM) throw refuse(INVALID_CONTENT);
        transport = collector.reading() || identity == Identity.UNKNOWN
                ? MailHeaders.read(message.text(Tag.TRANSPORT).orElse(""), collector)
                : Set.of();
        if (identity == Identity.UNKNOWN
                && transport.isEmpty()
                && !(message.has(Tag.MESSAGE_ID) && hasCorrespondent())) {
            throw refuse(INVALID_CONTENT);
        }
    }

    static void read(MailInput input, MailCollector collector) throws IOException {
        try (MailImage image = new MailImage(input, collector)) {
            read(image, collector);
        }
    }

    static void read(FileChannel channel, MailCollector collector) throws IOException {
        preflight(channel, collector);
        collector.check();
        channel.position(0);
        try (POIFSFileSystem filesystem = open(channel)) {
            collector.check();
            new OutlookMail(filesystem.getRoot(), collector).collect();
        } catch (RecordFormatException capacity) {
            throw refuse(COMPLEXITY_LIMIT);
        } catch (IOException malformed) {
            throw refuse(INVALID_CONTENT);
        }
    }

    private static POIFSFileSystem open(FileChannel channel) throws IOException {
        try {
            return new POIFSFileSystem(channel, true, false);
        } catch (ArithmeticException overflow) {
            throw refuse(COMPLEXITY_LIMIT);
        } catch (IOException failure) {
            // POI reports its property recursion ceiling through the general I/O exception type.
            if ("Property tree too deep, likely a corrupt file".equals(failure.getMessage())) {
                throw refuse(COMPLEXITY_LIMIT);
            }
            throw failure;
        }
    }

    private static void preflight(FileChannel channel, MailCollector collector) throws IOException {
        switch (CompoundFileInspection.inspect(channel, collector.budget())) {
            case MATCH -> {}
            case MISMATCH, ENCRYPTED -> throw refuse(INVALID_CONTENT);
            case EXPANDED_TOO_LARGE -> throw refuse(Reason.EXPANDED_LIMIT);
            case TOO_MANY_MEMBERS -> throw refuse(Reason.MEMBER_LIMIT);
            case TOO_COMPLEX -> throw refuse(COMPLEXITY_LIMIT);
        }
    }

    private static void add(Map<Long, DirectoryNode> entries, Entry entry, String prefix) {
        String name = entry.getName();
        if (!(entry instanceof DirectoryNode directory) || name.length() - prefix.length() != 8) {
            throw refuse(INVALID_CONTENT);
        }
        long id = 0;
        for (int index = prefix.length(); index < name.length(); index++) {
            char digit = name.charAt(index);
            if (!HexFormat.isHexDigit(digit)) throw refuse(INVALID_CONTENT);
            id = id * 16 + HexFormat.fromHexDigit(digit);
        }
        if (entries.put(id, directory) != null) throw refuse(INVALID_CONTENT);
    }

    private boolean hasCorrespondent() {
        if (Address.REPRESENTING.present(message)
                || Address.SENDER.present(message)
                || message.has(Tag.DISPLAY_TO)
                || message.has(Tag.DISPLAY_CC)
                || message.has(Tag.DISPLAY_BCC)) {
            return true;
        }
        for (List<MessageProperties> group : recipients.values()) {
            for (MessageProperties recipient : group) {
                collector.check();
                if (Address.RECIPIENT.present(recipient)) return true;
            }
        }
        return false;
    }

    private void collect() throws IOException {
        if (collector.reading()) headers();
        message.bodies();
        for (DirectoryNode directory : attachments.values()) {
            collector.check();
            var properties = new MessageProperties(directory, Storage.ATTACHMENT, message);
            Kind kind = switch (properties.number(Tag.METHOD, 0)) {
                case 1 -> Kind.FILE;
                case 2, 4, 7 -> Kind.REFERENCE;
                case 5 -> Kind.MESSAGE;
                case 6 -> Kind.OBJECT;
                default -> Kind.OTHER;
            };
            properties.checkData(kind);
            if (collector.reading()) attachment(properties, kind);
        }
    }

    private void attachment(MessageProperties properties, Kind kind) throws IOException {
        boolean inline = properties.number(Tag.POSITION, -1) >= 0 || (properties.number(Tag.FLAGS, 0) & 4) != 0;
        Optional<String> name = metadata(properties, Tag.LONG_NAME);
        if (name.isEmpty()) name = metadata(properties, Tag.FILE_NAME);
        if (name.isEmpty()) name = metadata(properties, Tag.DISPLAY_NAME);
        collector.attachment(MailReading.Attachment.builder()
                .kind(kind)
                .disposition(inline ? Disposition.INLINE : Disposition.UNSPECIFIED)
                .name(name)
                .mediaType(metadata(properties, Tag.MEDIA_TYPE))
                .contentId(metadata(properties, Tag.CONTENT_ID))
                .build());
    }

    private static Optional<String> metadata(MessageProperties properties, Tag tag) throws IOException {
        return properties.text(tag).filter(value -> !value.isEmpty());
    }

    private void headers() throws IOException {
        fallback("Subject", Tag.SUBJECT);
        boolean representing = Address.REPRESENTING.present(message);
        if (missing("From")) {
            Address from = representing ? Address.REPRESENTING : Address.SENDER;
            from.value(message).ifPresent(value -> header("From", value));
        }
        if (representing && missing("Sender")) {
            Address.SENDER.value(message).ifPresent(value -> header("Sender", value));
        }
        for (Recipient category : Recipient.values()) {
            if (category == Recipient.OTHER || !missing(category.header)) continue;
            boolean emitted = false;
            for (MessageProperties recipient : recipients.getOrDefault(category, List.of())) {
                collector.check();
                Optional<String> value = Address.RECIPIENT.value(recipient);
                if (value.isPresent()) {
                    header(category.header, value.orElseThrow());
                    emitted = true;
                }
            }
            if (!emitted) fallback(category.header, category.fallback);
        }
        if (missing("Date") && message.has(Tag.SUBMITTED)) {
            long ticks = message.submitted();
            Instant date = FILETIME_EPOCH
                    .plusSeconds(Long.divideUnsigned(ticks, TICKS_PER_SECOND))
                    .plusNanos(Long.remainderUnsigned(ticks, TICKS_PER_SECOND) * 100);
            header("Date", DateTimeFormatter.ISO_INSTANT.format(date));
        }
        fallback("Message-ID", Tag.MESSAGE_ID);
    }

    private boolean missing(String name) {
        return !transport.contains(name.toLowerCase(Locale.ROOT));
    }

    private void fallback(String name, Tag tag) throws IOException {
        if (missing(name)) message.text(tag).ifPresent(value -> header(name, value));
    }

    private void header(String name, String value) {
        collector.header(MailReading.Header.builder()
                .origin(MailReading.Origin.PROPERTY)
                .name(name)
                .value(value)
                .build());
    }

    private enum Address {
        REPRESENTING(Tag.REPRESENTING_NAME, Tag.REPRESENTING_SMTP, Tag.REPRESENTING_ADDRESS),
        SENDER(Tag.SENDER_NAME, Tag.SENDER_SMTP, Tag.SENDER_ADDRESS),
        RECIPIENT(Tag.DISPLAY_NAME, Tag.SMTP, Tag.ADDRESS);

        private final Tag display;
        private final Tag smtp;
        private final Tag address;

        Address(Tag display, Tag smtp, Tag address) {
            this.display = display;
            this.smtp = smtp;
            this.address = address;
        }

        boolean present(MessageProperties properties) {
            return properties.has(display) || properties.has(smtp) || properties.has(address);
        }

        Optional<String> value(MessageProperties properties) throws IOException {
            Optional<String> name = properties.text(display);
            Optional<String> email = properties.text(smtp);
            if (email.orElse("").isEmpty() && properties.has(address)) email = properties.text(address);
            if (email.orElse("").isEmpty() && name.isPresent()) return name;
            if (name.orElse("").isEmpty()) return email;
            if (email.isEmpty()) return name;
            String displayName = name.orElseThrow();
            String destination = email.orElseThrow();
            if (displayName.length() + (long) destination.length() + 3 > Integer.MAX_VALUE) {
                throw refuse(Reason.OUTPUT_LIMIT);
            }
            return Optional.of(displayName + " <" + destination + ">");
        }
    }

    private enum Recipient {
        TO("To", Tag.DISPLAY_TO),
        CC("Cc", Tag.DISPLAY_CC),
        BCC("Bcc", Tag.DISPLAY_BCC),
        OTHER("", Tag.RECIPIENT_TYPE);

        private final String header;
        private final Tag fallback;

        Recipient(String header, Tag fallback) {
            this.header = header;
            this.fallback = fallback;
        }

        static Recipient of(int type) {
            return switch (type) {
                case 1 -> TO;
                case 2 -> CC;
                case 3 -> BCC;
                default -> OTHER;
            };
        }
    }

    private enum Identity {
        MAIL,
        OTHER_ITEM,
        UNKNOWN;

        static Identity of(String value) {
            int separator = value.indexOf('.', value.indexOf('.') + 1);
            String base = separator < 0 ? value : value.substring(0, separator);
            for (int index = 0; index < base.length(); index++) {
                if (base.charAt(index) > 127) return UNKNOWN;
            }
            return switch (base.toLowerCase(Locale.ROOT)) {
                case "ipm.note" -> MAIL;
                case "ipm.contact",
                        "ipm.appointment",
                        "ipm.task",
                        "ipm.stickynote",
                        "ipm.distlist",
                        "ipm.activity",
                        "ipm.post" -> OTHER_ITEM;
                default -> UNKNOWN;
            };
        }
    }
}
