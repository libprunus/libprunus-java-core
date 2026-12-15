package org.libprunus.buildguard.archive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.libprunus.buildguard.source.ArchiveSurface.Channel;
import org.libprunus.buildguard.source.FactKey;
import org.libprunus.buildguard.source.InputKind;

public record FinalArchiveContents(Map<String, Artifact> files) {
    public static final FactKey<FinalArchiveContents> KEY = new FactKey<>(
            InputKind.ARCHIVE, "final-archive-contents", "final-archive-contents/v1", FinalArchiveContents.class);

    public record Descriptor(int line, String target) {}

    public record Entry(Channel channel, List<Descriptor> providers) {
        public Entry {
            providers = List.copyOf(providers);
        }
    }

    public record Artifact(String fingerprint, Map<String, Entry> entries) {
        public Artifact {
            entries = Map.copyOf(entries);
        }
    }

    public FinalArchiveContents {
        files = Map.copyOf(files);
        if (files.isEmpty()) {
            throw new IllegalArgumentException("Missing final archive outputs");
        }
    }

    public static Artifact read(ArchiveFormatViews.Registration registered, int maximumDescriptorBytes)
            throws IOException {
        if (maximumDescriptorBytes <= 0) {
            throw new IllegalArgumentException("Descriptor byte limit must be positive");
        }
        var archive = registered.archive();
        var entries = new LinkedHashMap<String, Entry>();
        for (var name : new TreeSet<>(archive.names())) {
            if (archive.fileSize(name).isEmpty()) {
                continue;
            }
            var channel = channel(name);
            var providers = switch (channel) {
                case SERVICE, SPRING_IMPORTS -> {
                    String text = StandardCharsets.UTF_8
                            .newDecoder()
                            .decode(archive.read(name, maximumDescriptorBytes))
                            .toString();
                    var lines = text.lines().iterator();
                    var declared = new java.util.ArrayList<Descriptor>();
                    for (int number = 1; lines.hasNext(); number++) {
                        String line = lines.next();
                        int comment = line.indexOf('#');
                        String binary = (comment < 0 ? line : line.substring(0, comment)).strip();
                        if (!binary.isEmpty()) {
                            declared.add(new Descriptor(number, binary));
                        }
                    }
                    yield List.copyOf(declared);
                }
                default -> List.<Descriptor>of();
            };
            entries.put(name, new Entry(channel, providers));
        }
        return new Artifact(registered.fingerprint(), entries);
    }

    private static Channel channel(String name) {
        if (name.startsWith("META-INF/services/")
                && !name.substring("META-INF/services/".length()).contains("/")) {
            return Channel.SERVICE;
        }
        if (name.startsWith("META-INF/spring/") && name.endsWith(".imports")) {
            return Channel.SPRING_IMPORTS;
        }
        return name.endsWith(".class") ? Channel.CLASS : Channel.RESOURCE;
    }
}
