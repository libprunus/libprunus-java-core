package org.libprunus.buildguard.wiring;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.jspecify.annotations.Nullable;
import org.libprunus.buildguard.classfile.BytecodeReferences;
import org.libprunus.buildguard.report.GuardReportJson;
import org.libprunus.buildguard.source.ResolvedComponent;
import org.libprunus.buildguard.source.ResolvedReferences;
import org.libprunus.buildguard.source.ResolvedReferences.Target;
import org.libprunus.buildguard.source.ResolvedReferences.Variant;
import org.libprunus.buildguard.source.SourceSetRole;
import org.libprunus.buildguard.source.Symbol;
import org.libprunus.buildguard.source.SymbolKind;

public final class PublicationClassReferences implements AutoCloseable {
    public interface Artifact {
        @Classpath
        ConfigurableFileCollection getFile();

        @Internal
        Property<Variant> getVariant();

        @Input
        default String getIdentity() {
            return GuardReportJson.fingerprint(getVariant().get());
        }
    }

    private record Location(
            Path path, Variant variant, @Nullable JarFile jar) {}

    private record Declaration(Variant variant, ClassModel model) {}

    private final List<Location> locations = new ArrayList<>();
    private final Map<String, Declaration> classes = new HashMap<>();
    private final Map<Symbol, Target> targets = new HashMap<>();

    void add(Path file, Variant owner) throws IOException {
        if (Files.isDirectory(file)) {
            locations.add(new Location(file, owner, null));
        } else {
            locations.add(
                    new Location(file, owner, new JarFile(file.toFile(), false, JarFile.OPEN_READ, Runtime.version())));
        }
    }

    List<ResolvedReferences.Edge> edges(Variant source, ClassModel model) throws IOException {
        var result = new ArrayList<ResolvedReferences.Edge>();
        for (var reference : BytecodeReferences.read(model).references()) {
            result.add(new ResolvedReferences.Edge(source, reference.site(), resolve(reference.target())));
        }
        return List.copyOf(result);
    }

    Target resolve(Symbol symbol) throws IOException {
        var existing = targets.get(symbol);
        if (existing != null) return existing;
        String key = symbol.canonicalKey();
        int hash = key.indexOf('#');
        String name = hash < 0 ? key : key.substring(0, hash);
        var owner = declaration(name);
        Target target;
        if (hash < 0) target = new Target(owner.variant(), symbol, symbol);
        else {
            String signature = key.substring(hash + 1);
            var declared = member(owner, signature, new HashSet<>());
            if (declared == null) throw new IllegalStateException("Unresolved publication member: " + key);
            target = declared;
        }
        targets.put(symbol, target);
        return target;
    }

    private @Nullable Target member(Declaration owner, String signature, Set<String> visited) throws IOException {
        var model = owner.model();
        if (!visited.add(binary(model))) return null;
        boolean method = signature.contains("(");
        if (method) {
            for (var declared : model.methods()) {
                String actual = declared.methodName().stringValue()
                        + declared.methodType().stringValue();
                if (actual.equals(signature) || polymorphic(model, declared, signature)) return target(owner, actual);
            }
        } else {
            for (var declared : model.fields()) {
                if ((declared.fieldName().stringValue() + declared.fieldType().stringValue()).equals(signature))
                    return target(owner, signature);
            }
        }
        if (method && model.superclass().isPresent()) {
            var inherited = member(
                    declaration(
                            model.superclass().orElseThrow().asInternalName().replace('/', '.')),
                    signature,
                    visited);
            if (inherited != null) return inherited;
        }
        for (var parent : model.interfaces()) {
            var inherited = member(declaration(parent.asInternalName().replace('/', '.')), signature, visited);
            if (inherited != null) return inherited;
        }
        if (!method && model.superclass().isPresent())
            return member(
                    declaration(
                            model.superclass().orElseThrow().asInternalName().replace('/', '.')),
                    signature,
                    visited);
        return null;
    }

    private static Target target(Declaration owner, String signature) {
        String name = binary(owner.model());
        return new Target(
                owner.variant(),
                new Symbol(SymbolKind.TYPE, name),
                new Symbol(SymbolKind.MEMBER, name + "#" + signature));
    }

    private static boolean polymorphic(ClassModel model, MethodModel method, String signature) {
        return (binary(model).equals("java.lang.invoke.MethodHandle")
                        || binary(model).equals("java.lang.invoke.VarHandle"))
                && method.flags().has(java.lang.reflect.AccessFlag.VARARGS)
                && method.flags().has(java.lang.reflect.AccessFlag.NATIVE)
                && signature.startsWith(method.methodName().stringValue() + "(");
    }

    private static String binary(ClassModel model) {
        return model.thisClass().asInternalName().replace('/', '.');
    }

    private Declaration declaration(String name) throws IOException {
        var cached = classes.get(name);
        if (cached != null) return cached;
        String entry = name.replace('.', '/') + ".class";
        var platform = ClassLoader.getPlatformClassLoader().getResource(entry);
        if (platform == null || !"jrt".equals(platform.getProtocol())) {
            platform = bootResource(entry);
        }
        if (platform != null && platform.getProtocol().equals("jrt")) {
            var module = platform.getPath().split("/", 3)[1];
            var variant = new Variant(
                    new ResolvedComponent.Module(
                            "jdk", module, Runtime.version().toString()),
                    module,
                    SourceSetRole.MAIN);
            try (var input = platform.openStream()) {
                return retain(name, variant, input);
            }
        }
        for (var location : locations) {
            var jar = location.jar();
            if (jar != null) {
                var item = jar.getJarEntry(entry);
                if (item != null) {
                    try (var input = jar.getInputStream(item)) {
                        return retain(name, location.variant(), input);
                    }
                }
            } else {
                var path = location.path().resolve(entry);
                if (Files.isRegularFile(path)) {
                    try (var input = Files.newInputStream(path)) {
                        return retain(name, location.variant(), input);
                    }
                }
            }
        }
        throw new IllegalStateException("Unresolved publication type: " + name);
    }

    private static @Nullable URL bootResource(String entry) throws IOException {
        int last = entry.lastIndexOf('/');
        if (last <= 0) return null;
        var pkg = entry.substring(0, last).replace('/', '.');
        for (var resolved : ModuleLayer.boot().configuration().modules()) {
            var reference = resolved.reference();
            if (!reference.descriptor().packages().contains(pkg)) continue;
            var module = resolved.name();
            if (reference
                    .location()
                    .filter(uri -> uri.toString().equals("jrt:/" + module))
                    .isEmpty()) {
                continue;
            }
            try (var reader = reference.open()) {
                var found = reader.find(entry);
                if (found.isEmpty()) continue;
                var uri = found.orElseThrow();
                if ("jrt".equals(uri.getScheme())
                        && uri.getRawAuthority() == null
                        && uri.getRawQuery() == null
                        && uri.getRawFragment() == null
                        && ("/" + module + "/" + entry).equals(uri.getPath())) {
                    return uri.toURL();
                }
            }
        }
        return null;
    }

    private Declaration retain(String name, Variant variant, InputStream input) throws IOException {
        var model = ClassFile.of().parse(input.readAllBytes());
        if (!binary(model).equals(name))
            throw new IllegalArgumentException("Class identity differs from its classpath entry");
        var declared = new Declaration(variant, model);
        classes.put(name, declared);
        return declared;
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (var location : locations)
            if (location.jar() != null) {
                try {
                    location.jar().close();
                } catch (IOException close) {
                    if (failure == null) failure = close;
                    else failure.addSuppressed(close);
                }
            }
        if (failure != null) throw failure;
    }
}
