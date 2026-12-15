package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import org.libprunus.buildguard.source.ArchiveSurface;
import org.libprunus.buildguard.source.DevelopmentObjects;
import org.libprunus.buildguard.source.Origin;
import org.libprunus.buildguard.table.ModuleTableBindings;

final class PublicationObjectSources {
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_$./-]+");
    private final Map<String, Origin> origins = new HashMap<>();
    private final Map<String, Set<String>> definitions = new HashMap<>();
    private final Set<String> seeds;

    PublicationObjectSources(Set<String> seeds) {
        this.seeds = Set.copyOf(seeds);
    }

    void resource(Path root, String source, String name, Origin origin) throws IOException {
        origin(source, origin);
        define(name, source);
        plugin(name, source);
        if (name.endsWith(".properties")) {
            var properties = new Properties();
            try (var reader =
                    Files.newBufferedReader(ModuleTableBindings.managed(root, source), StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            for (String key : properties.stringPropertyNames()) define(key, source);
        }
    }

    void registeredSeeds(Path root) throws IOException {
        for (var source : seeds) {
            if (!source.endsWith(".properties"))
                throw new IllegalArgumentException("Missing object definition reader for seed: " + source);
            if (!origins.containsKey(source)) resource(root, source, source, Origin.FIXTURE);
        }
    }

    void plugin(String name, String source) {
        if (name.startsWith("META-INF/gradle-plugins/") && name.endsWith(".properties")) {
            define(name.substring("META-INF/gradle-plugins/".length(), name.length() - ".properties".length()), source);
        }
    }

    void origin(String source, Origin origin) {
        var previous = origins.putIfAbsent(source, origin);
        if (previous != null && previous != origin)
            throw new IllegalArgumentException("Ambiguous publication source: " + source);
    }

    void define(String name, String source) {
        definitions.computeIfAbsent(name, ignored -> new HashSet<>()).add(source);
    }

    Set<String> references(ArchiveSurface.Channel channel, ByteBuffer bytes) {
        if (channel != ArchiveSurface.Channel.CLASS)
            return references(StandardCharsets.UTF_8.decode(bytes).toString());
        byte[] content = new byte[bytes.remaining()];
        bytes.get(content);
        var references = new HashSet<String>();
        for (var constant : ClassFile.of().parse(content).constantPool())
            if (constant instanceof Utf8Entry text) references.addAll(references(text.stringValue()));
        return references;
    }

    Set<String> references(String text) {
        var references = new HashSet<String>();
        var matcher = NAME.matcher(text);
        while (matcher.find()) {
            String name = matcher.group();
            if (definitions.containsKey(name)) references.add(name);
        }
        return references;
    }

    DevelopmentObjects facts() {
        if (!origins.keySet().containsAll(seeds)) throw new IllegalArgumentException("Unobserved seed sources");
        return new DevelopmentObjects(origins, definitions);
    }
}
