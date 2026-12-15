package org.libprunus.document.mail;

import static org.libprunus.document.mail.MailCollector.refuse;
import static org.libprunus.document.mail.MailReading.Reason.DECODING;
import static org.libprunus.document.mail.MailReading.Reason.INVALID_CONTENT;
import static org.libprunus.document.mail.MailReading.Reason.UNSUPPORTED;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PushbackInputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.apache.poi.hsmf.datatypes.AttachmentChunks;
import org.apache.poi.hsmf.datatypes.Chunks;
import org.apache.poi.hsmf.datatypes.MAPIProperty;
import org.apache.poi.hsmf.datatypes.MessagePropertiesChunk;
import org.apache.poi.hsmf.datatypes.PropertiesChunk;
import org.apache.poi.hsmf.datatypes.PropertyValue;
import org.apache.poi.hsmf.datatypes.RecipientChunks;
import org.apache.poi.hsmf.datatypes.StoragePropertiesChunk;
import org.apache.poi.hsmf.datatypes.Types;
import org.apache.poi.poifs.filesystem.DirectoryNode;
import org.apache.poi.poifs.filesystem.DocumentEntry;
import org.apache.poi.poifs.filesystem.DocumentInputStream;
import org.apache.poi.poifs.filesystem.Entry;
import org.apache.poi.util.CodePageUtil;
import org.apache.poi.util.LittleEndian;
import org.apache.poi.util.LocaleUtil;

final class MessageProperties {
    private static final int RECORD_SIZE = 16;
    private static final int UNICODE_FLAG = 0x00040000;

    enum Storage {
        MESSAGE,
        ATTACHMENT,
        RECIPIENT
    }

    private enum Shape {
        INTEGER,
        TIME,
        TEXT,
        HTML,
        BINARY,
        ATTACHMENT
    }

    enum Tag {
        CLASS(MAPIProperty.MESSAGE_CLASS, Shape.TEXT),
        STORE(MAPIProperty.STORE_SUPPORT_MASK, Shape.INTEGER),
        CODEPAGE(MAPIProperty.MESSAGE_CODEPAGE, Shape.INTEGER),
        LOCALE(MAPIProperty.MESSAGE_LOCALE_ID, Shape.INTEGER),
        INTERNET_CODEPAGE(MAPIProperty.INTERNET_CPID, Shape.INTEGER),
        TRANSPORT(MAPIProperty.TRANSPORT_MESSAGE_HEADERS, Shape.TEXT),
        SUBJECT(MAPIProperty.SUBJECT, Shape.TEXT),
        REPRESENTING_NAME(MAPIProperty.SENT_REPRESENTING_NAME, Shape.TEXT),
        REPRESENTING_SMTP(0x5d02),
        REPRESENTING_ADDRESS(MAPIProperty.SENT_REPRESENTING_EMAIL_ADDRESS, Shape.TEXT),
        SENDER_NAME(MAPIProperty.SENDER_NAME, Shape.TEXT),
        SENDER_SMTP(0x5d01),
        SENDER_ADDRESS(MAPIProperty.SENDER_EMAIL_ADDRESS, Shape.TEXT),
        DISPLAY_TO(MAPIProperty.DISPLAY_TO, Shape.TEXT),
        DISPLAY_CC(MAPIProperty.DISPLAY_CC, Shape.TEXT),
        DISPLAY_BCC(MAPIProperty.DISPLAY_BCC, Shape.TEXT),
        SUBMITTED(MAPIProperty.CLIENT_SUBMIT_TIME, Shape.TIME),
        MESSAGE_ID(MAPIProperty.INTERNET_MESSAGE_ID, Shape.TEXT),
        PLAIN(MAPIProperty.BODY, Shape.TEXT),
        HTML(MAPIProperty.BODY_HTML, Shape.HTML),
        RTF(MAPIProperty.RTF_COMPRESSED, Shape.BINARY),
        RECIPIENT_TYPE(MAPIProperty.RECIPIENT_TYPE, Shape.INTEGER, Storage.RECIPIENT),
        SMTP(MAPIProperty.SMTP_ADDRESS, Shape.TEXT, Storage.RECIPIENT),
        ADDRESS(MAPIProperty.EMAIL_ADDRESS, Shape.TEXT, Storage.RECIPIENT),
        DISPLAY_NAME(MAPIProperty.DISPLAY_NAME, Shape.TEXT, Storage.RECIPIENT, Storage.ATTACHMENT),
        METHOD(MAPIProperty.ATTACH_METHOD, Shape.INTEGER, Storage.ATTACHMENT),
        DATA(MAPIProperty.ATTACH_DATA, Shape.ATTACHMENT, Storage.ATTACHMENT),
        LONG_NAME(MAPIProperty.ATTACH_LONG_FILENAME, Shape.TEXT, Storage.ATTACHMENT),
        FILE_NAME(MAPIProperty.ATTACH_FILENAME, Shape.TEXT, Storage.ATTACHMENT),
        MEDIA_TYPE(MAPIProperty.ATTACH_MIME_TAG, Shape.TEXT, Storage.ATTACHMENT),
        CONTENT_ID(MAPIProperty.ATTACH_CONTENT_ID, Shape.TEXT, Storage.ATTACHMENT),
        POSITION(MAPIProperty.RENDERING_POSITION, Shape.INTEGER, Storage.ATTACHMENT),
        FLAGS(MAPIProperty.ATTACH_FLAGS, Shape.INTEGER, Storage.ATTACHMENT);

        private static final Map<Storage, Map<Integer, Tag>> INDEX = new EnumMap<>(Storage.class);

        static {
            for (Tag tag : values()) {
                for (Storage scope : tag.scopes) {
                    INDEX.computeIfAbsent(scope, ignored -> new HashMap<>()).put(tag.id, tag);
                }
            }
        }

        private final int id;
        private final Shape shape;
        private final Storage[] scopes;

        Tag(int id) {
            this.id = id;
            shape = Shape.TEXT;
            scopes = new Storage[] {Storage.MESSAGE};
        }

        Tag(MAPIProperty property, Shape shape, Storage... scopes) {
            id = property.id;
            this.shape = shape;
            this.scopes = scopes.length == 0 ? new Storage[] {Storage.MESSAGE} : scopes;
        }

        private boolean accepts(Types.MAPIType type) {
            return switch (shape) {
                case INTEGER -> type == Types.LONG;
                case TIME -> type == Types.TIME;
                case TEXT -> type == Types.ASCII_STRING || type == Types.UNICODE_STRING;
                case HTML -> type == Types.ASCII_STRING || type == Types.UNICODE_STRING || type == Types.BINARY;
                case BINARY -> type == Types.BINARY;
                case ATTACHMENT -> type == Types.BINARY || type == Types.DIRECTORY;
            };
        }
    }

    private final MailCollector collector;
    private final MessageProperties message;
    private final PropertiesChunk properties;
    private final Map<Tag, Types.MAPIType> types = new EnumMap<>(Tag.class);
    private final Map<Tag, DocumentEntry> documents = new EnumMap<>(Tag.class);

    MessageProperties(DirectoryNode directory, MailCollector collector) throws IOException {
        this.collector = collector;
        message = this;
        properties = new MessagePropertiesChunk(new Chunks());
        parse(directory, Storage.MESSAGE);
    }

    MessageProperties(DirectoryNode directory, Storage storage, MessageProperties message) throws IOException {
        this.message = message;
        collector = message.collector;
        properties = new StoragePropertiesChunk(
                switch (storage) {
                    // The storage walk already orders recipients, so the chunk needs no identifier.
                    case RECIPIENT -> new RecipientChunks("");
                    case ATTACHMENT -> new AttachmentChunks(directory.getName());
                    case MESSAGE -> throw new IllegalArgumentException();
                });
        parse(directory, storage);
    }

    private void parse(DirectoryNode directory, Storage storage) throws IOException {
        collector.check();
        if (!directory.hasEntryCaseInsensitive(PropertiesChunk.NAME)
                || !(directory.getEntryCaseInsensitive(PropertiesChunk.NAME) instanceof DocumentEntry table)) {
            throw refuse(INVALID_CONTENT);
        }
        int header = storage == Storage.MESSAGE ? 32 : 8;
        int size = length(table);
        if (size < header || (size - header) % RECORD_SIZE != 0) throw refuse(INVALID_CONTENT);
        Map<Integer, Tag> selected = Objects.requireNonNull(Tag.INDEX.get(storage));
        ByteArrayOutputStream fixed = new ByteArrayOutputStream();
        try (DocumentInputStream stream = new DocumentInputStream(table)) {
            fixed.writeBytes(stream.readNBytes(header));
            if (fixed.size() != header) throw refuse(INVALID_CONTENT);
            byte[] record = new byte[RECORD_SIZE];
            for (int offset = header; offset < size; offset += RECORD_SIZE) {
                collector.check();
                if (stream.readNBytes(record, 0, RECORD_SIZE) != RECORD_SIZE) throw refuse(INVALID_CONTENT);
                Tag tag = selected.get(LittleEndian.getUShort(record, 2));
                if (tag == null) continue;
                Types.MAPIType type = Types.getById(LittleEndian.getUShort(record, 0));
                if (type == null || !tag.accepts(type)) throw refuse(UNSUPPORTED);
                if (types.put(tag, type) != null) throw refuse(INVALID_CONTENT);
                switch (tag.shape) {
                    case INTEGER, TIME -> fixed.writeBytes(record);
                    case TEXT, HTML, ATTACHMENT, BINARY ->
                        resolve(directory, tag, type, LittleEndian.getUInt(record, 8));
                }
            }
        }
        properties.readValue(new ByteArrayInputStream(fixed.toByteArray()));
        if (properties.getRawProperties().size() != (fixed.size() - header) / RECORD_SIZE) {
            throw refuse(INVALID_CONTENT);
        }
        boolean unicode = (message.number(Tag.STORE, 0) & UNICODE_FLAG) != 0;
        for (Map.Entry<Tag, Types.MAPIType> entry : types.entrySet()) {
            Types.MAPIType type = entry.getValue();
            if ((type == Types.ASCII_STRING && unicode) || (type == Types.UNICODE_STRING && !unicode)) {
                throw refuse(INVALID_CONTENT);
            }
            if (type == Types.LONG || type == Types.TIME) {
                PropertyValue value = fixed(entry.getKey());
                if (value.getActualType() != type) throw refuse(INVALID_CONTENT);
            }
        }
    }

    private static int length(DocumentEntry entry) {
        int length = entry.getSize();
        if (length < 0) throw refuse(MailReading.Reason.COMPLEXITY_LIMIT);
        return length;
    }

    private void resolve(DirectoryNode directory, Tag tag, Types.MAPIType type, long size) throws IOException {
        String name =
                PropertiesChunk.VARIABLE_LENGTH_PROPERTY_PREFIX + Types.asFileEnding(tag.id) + type.asFileEnding();
        if (!directory.hasEntryCaseInsensitive(name)) throw refuse(INVALID_CONTENT);
        Entry entry = directory.getEntryCaseInsensitive(name);
        if (type == Types.DIRECTORY) {
            if (!entry.isDirectoryEntry() || size != 0xffffffffL) throw refuse(INVALID_CONTENT);
            return;
        }
        int overhead = type == Types.UNICODE_STRING ? 2 : type == Types.ASCII_STRING ? 1 : 0;
        if (!(entry instanceof DocumentEntry document) || size - overhead != length(document)) {
            throw refuse(INVALID_CONTENT);
        }
        documents.put(tag, document);
    }

    void checkCounts(int recipients, int attachments) {
        MessagePropertiesChunk root = (MessagePropertiesChunk) properties;
        if (root.getAttachmentCount() != attachments || root.getRecipientCount() != recipients) {
            throw refuse(INVALID_CONTENT);
        }
    }

    void checkData(MailReading.Kind kind) {
        switch (kind) {
            case MESSAGE, OBJECT -> {
                if (types.get(Tag.DATA) != Types.DIRECTORY) throw refuse(INVALID_CONTENT);
            }
            case FILE -> {
                if (types.get(Tag.DATA) != Types.BINARY) throw refuse(INVALID_CONTENT);
            }
            case REFERENCE, OTHER -> {}
        }
    }

    boolean has(Tag tag) {
        return types.containsKey(tag);
    }

    private PropertyValue fixed(Tag tag) {
        PropertyValue value = properties.getRawValue(MAPIProperty.get(tag.id));
        if (value == null) throw refuse(INVALID_CONTENT);
        return value;
    }

    int number(Tag tag, int fallback) {
        if (!has(tag)) return fallback;
        if (fixed(tag) instanceof PropertyValue.LongPropertyValue integer) return integer.getValue();
        throw refuse(INVALID_CONTENT);
    }

    long submitted() {
        if (fixed(Tag.SUBMITTED) instanceof PropertyValue.TimePropertyValue time) {
            return LittleEndian.getLong(time.getRawValue(), 0);
        }
        throw refuse(INVALID_CONTENT);
    }

    private DocumentEntry document(Tag tag) {
        DocumentEntry document = documents.get(tag);
        if (document == null) throw refuse(INVALID_CONTENT);
        return document;
    }

    Optional<String> text(Tag tag) throws IOException {
        if (!has(tag)) return Optional.empty();
        collector.check();
        try (DocumentInputStream stream = new DocumentInputStream(document(tag))) {
            Charset charset = stringCharset(tag);
            return Optional.of(
                    switch (tag) {
                        case CLASS, TRANSPORT -> collector.decode(stream, charset, Long.MAX_VALUE);
                        default -> collector.decode(stream, charset);
                    });
        }
    }

    void bodies() throws IOException {
        if (collector.reading()) {
            if (has(Tag.PLAIN)) body(Tag.PLAIN, MailReading.Representation.PLAIN);
            if (has(Tag.HTML)) body(Tag.HTML, MailReading.Representation.HTML);
        }
        if (has(Tag.RTF)) RichTextBody.read(document(Tag.RTF), collector);
    }

    private void body(Tag tag, MailReading.Representation representation) throws IOException {
        collector.check();
        try (PushbackInputStream stream = new PushbackInputStream(new DocumentInputStream(document(tag)), 3)) {
            Charset charset = types.get(tag) == Types.BINARY ? htmlCharset(stream) : stringCharset(tag);
            collector.body(new MailReading.Body(representation, collector.decodeBody(stream, charset)));
        }
    }

    private Charset stringCharset(Tag tag) {
        return types.get(tag) == Types.UNICODE_STRING ? StandardCharsets.UTF_16LE : message.codepage();
    }

    private Charset codepage() {
        int localeCodepage = LocaleUtil.getDefaultCodePageFromLCID(number(Tag.LOCALE, 0));
        int fallback = localeCodepage > 0 ? localeCodepage : CodePageUtil.CP_WINDOWS_1252;
        return encoding(number(Tag.CODEPAGE, fallback));
    }

    private Charset htmlCharset(PushbackInputStream stream) throws IOException {
        byte[] prefix = stream.readNBytes(3);
        int signature = 0;
        if (prefix.length == 3 && prefix[0] == (byte) 0xef && prefix[1] == (byte) 0xbb && prefix[2] == (byte) 0xbf) {
            signature = CodePageUtil.CP_UTF8;
        } else if (prefix.length >= 2) {
            signature = switch (LittleEndian.getUShort(prefix, 0)) {
                case 0xfeff -> CodePageUtil.CP_UTF16;
                case 0xfffe -> CodePageUtil.CP_UTF16_BE;
                default -> 0;
            };
        }
        int selected = number(Tag.INTERNET_CODEPAGE, signature);
        int skip = selected == 0 || selected != signature ? 0 : selected == CodePageUtil.CP_UTF8 ? 3 : 2;
        stream.unread(prefix, skip, prefix.length - skip);
        return selected == 0 && !has(Tag.INTERNET_CODEPAGE) ? codepage() : encoding(selected);
    }

    private Charset encoding(int codepage) {
        try {
            // POI's Java alias for Windows Arabic selects the Hebrew code page.
            return Charset.forName(CodePageUtil.codepageToEncoding(codepage, codepage != CodePageUtil.CP_WINDOWS_1256));
        } catch (UnsupportedEncodingException | IllegalArgumentException failure) {
            // Inspection needs only the ASCII identity and field syntax. No display value is released.
            if (!collector.reading()) return StandardCharsets.ISO_8859_1;
            throw refuse(DECODING);
        }
    }
}
