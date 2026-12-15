package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonBoolean;
import org.libprunus.json.JsonIJsonProof;
import org.libprunus.json.JsonLimits;
import org.libprunus.json.JsonNumber;
import org.libprunus.json.JsonObject;
import org.libprunus.json.JsonOutput;
import org.libprunus.json.JsonString;
import org.libprunus.json.JsonValue;
import org.libprunus.json.LineColumn;

public final class TypePlan {
    public record Budget(int bytes, JsonLimits json, int members, int items) {
        public static Budget defaults() {
            return new Budget(Bytes.MAXIMUM_SIZE, new JsonLimits(), 262_144, 524_288);
        }
    }

    public enum EmptyPolicy {
        PRESERVE,
        OMIT_OPTIONAL
    }

    public record ReadOptions(
            Budget budget,
            Pointer prefix,
            EmptyPolicy empty,
            List<JsonIJsonProof> proofs,
            Optional<RegisteredDomain> fileDomain) {
        public ReadOptions(Budget budget, Pointer prefix, EmptyPolicy empty, List<JsonIJsonProof> proofs) {
            this(budget, prefix, empty, proofs, Optional.empty());
        }

        public ReadOptions {
            proofs = List.copyOf(proofs);
        }

        public static ReadOptions of(Budget budget) {
            return new ReadOptions(budget, Pointer.root(), EmptyPolicy.PRESERVE, List.of());
        }
    }

    public record Measurements(long bytes, long written, int depth, int members, int items) {}

    public record Pointer(String text) {
        public Pointer {
            PointerLookup.check(text);
        }

        public static Pointer root() {
            return new Pointer("");
        }

        public Pointer child(String name) {
            return new Pointer(PointerLookup.child(text, name));
        }

        public Pointer index(int index) {
            return new Pointer(text + "/" + index);
        }

        public Optional<JsonValue> find(JsonValue root) {
            return PointerLookup.find(text, root);
        }

        public List<String> segments() {
            return PointerLookup.segments(text);
        }

        @Override
        public String toString() {
            return "Pointer";
        }
    }

    public static Optional<JsonValue> member(JsonObject object, String name) {
        return PointerLookup.member(object, name);
    }

    public enum Code {
        BRANCH_MEMBER("BRANCH_MEMBER"),
        BRANCH_MATCH_VALUE("BRANCH_MATCH_VALUE"),
        BRANCH_OVERLAP("BRANCH_OVERLAP"),
        BRANCH_RESULT("BRANCH_RESULT"),
        BRANCH_NOT_EXHAUSTIVE("BRANCH_NOT_EXHAUSTIVE"),
        PATH_OUT_OF_BLOCK("PATH_OUT_OF_BLOCK"),
        MEMBER_ABSENT("MEMBER_ABSENT"),
        WRONG_JSON_TYPE("WRONG_JSON_TYPE"),
        UNKNOWN_MEMBER("UNKNOWN_MEMBER"),
        DUPLICATE_MEMBER("DUPLICATE_MEMBER"),
        FORMAT_INVALID("FORMAT_INVALID"),
        LIMIT_EXCEEDED("LIMIT_EXCEEDED"),
        DSL_VERSION_UNKNOWN("DSL_VERSION_UNKNOWN"),
        DSL_VERSION_NOT_WRITABLE("DSL_VERSION_NOT_WRITABLE"),
        DECLARATION_INVALID("DECLARATION_INVALID"),
        IDENTITY_MISMATCH("IDENTITY_MISMATCH"),
        UNAVAILABLE("UNAVAILABLE");
        private final String spelling;

        Code(String spelling) {
            this.spelling = spelling;
        }

        public String spelling() {
            return spelling;
        }

        private static final Map<String, Code> INDEX =
                Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Code::spelling, Function.identity()));

        public static Optional<Code> parse(String spelling) {
            return Optional.ofNullable(INDEX.get(spelling));
        }
    }

    public enum Rule {
        BRANCH_MEMBER("BRANCH_MEMBER", Code.BRANCH_MEMBER),
        BRANCH_MATCH_VALUE("BRANCH_MATCH_VALUE", Code.BRANCH_MATCH_VALUE),
        BRANCH_OVERLAP("BRANCH_OVERLAP", Code.BRANCH_OVERLAP),
        BRANCH_RESULT("BRANCH_RESULT", Code.BRANCH_RESULT),
        BRANCH_NOT_EXHAUSTIVE("BRANCH_NOT_EXHAUSTIVE", Code.BRANCH_NOT_EXHAUSTIVE),
        PATH_OUT_OF_BLOCK("PATH_OUT_OF_BLOCK", Code.PATH_OUT_OF_BLOCK),
        JSON_SYNTAX("JSON_SYNTAX", Code.FORMAT_INVALID),
        INVALID_UTF8("INVALID_UTF8", Code.FORMAT_INVALID),
        UNPAIRED_SURROGATE("UNPAIRED_SURROGATE", Code.FORMAT_INVALID),
        NONCHARACTER("NONCHARACTER", Code.FORMAT_INVALID),
        DUPLICATE("DUPLICATE_MEMBER", Code.DUPLICATE_MEMBER),
        BYTES("BYTES", Code.LIMIT_EXCEEDED),
        WRITTEN("WRITTEN", Code.LIMIT_EXCEEDED),
        DEPTH("DEPTH", Code.LIMIT_EXCEEDED),
        ITEMS("ITEMS", Code.LIMIT_EXCEEDED),
        MEMBERS("MEMBERS", Code.LIMIT_EXCEEDED),
        MISSING("REQUIRED", Code.MEMBER_ABSENT),
        TYPE("TYPE", Code.WRONG_JSON_TYPE),
        UNKNOWN("UNKNOWN", Code.UNKNOWN_MEMBER),
        VERSION("VERSION", Code.DSL_VERSION_UNKNOWN),
        READ_ONLY("READ_ONLY", Code.DSL_VERSION_NOT_WRITABLE),
        RANGE("RANGE", Code.FORMAT_INVALID),
        DATE("DATE", Code.FORMAT_INVALID),
        MOMENT("MOMENT", Code.FORMAT_INVALID),
        DECIMAL("DECIMAL", Code.FORMAT_INVALID),
        TEXT("TEXT", Code.FORMAT_INVALID),
        CHOICE("CHOICE", Code.FORMAT_INVALID),
        FILE("FILE", Code.FORMAT_INVALID),
        UNIQUE("UNIQUE", Code.FORMAT_INVALID),
        VARIANT("VARIANT", Code.FORMAT_INVALID),
        REFERENCE("REFERENCE", Code.DECLARATION_INVALID),
        DECLARATION("DECLARATION", Code.DECLARATION_INVALID),
        DEFAULT("DEFAULT", Code.DECLARATION_INVALID),
        PARAMETER("PARAMETER", Code.DECLARATION_INVALID),
        REGISTRATION("REGISTRATION", Code.DECLARATION_INVALID),
        CONTENT("CONTENT", Code.IDENTITY_MISMATCH),
        DEPENDENCY("DEPENDENCY", Code.UNAVAILABLE),
        FORMAT("FORMAT", Code.FORMAT_INVALID),
        REVIEW("REVIEW", Code.DECLARATION_INVALID),
        STEP("STEP", Code.DECLARATION_INVALID),
        SELECTION("SELECTION", Code.DECLARATION_INVALID),
        PATH("PATH", Code.DECLARATION_INVALID),
        PERMISSION("PERMISSION", Code.DECLARATION_INVALID);
        private final String spelling;
        private final Code code;

        Rule(String spelling, Code code) {
            this.spelling = spelling;
            this.code = code;
        }

        public String spelling() {
            return spelling;
        }

        public Code code() {
            return code;
        }

        private static final Map<String, Rule> INDEX =
                Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Rule::spelling, Function.identity()));

        public static Optional<Rule> parse(String spelling) {
            return Optional.ofNullable(INDEX.get(spelling));
        }
    }

    public sealed interface Segment {
        record Field(String name) implements Segment {
            @Override
            public String toString() {
                return "Field";
            }
        }

        record Branch(String name) implements Segment {
            @Override
            public String toString() {
                return "Branch";
            }
        }

        record Index(int index) implements Segment {}

        enum Wildcard implements Segment {
            ITEMS
        }
    }

    public record Site(Optional<Pointer> pointer, Optional<LineColumn> position, List<Segment> path) {
        public Site {
            path = List.copyOf(path);
        }

        public static Site at(Pointer pointer) {
            return new Site(Optional.of(pointer), Optional.empty(), List.of());
        }
    }

    public record FileEnding(String actual, List<String> allowed) {
        public FileEnding {
            allowed = List.copyOf(allowed);
        }

        @Override
        public String toString() {
            return "FileEnding";
        }
    }

    public record Issue(
            Rule rule,
            Site site,
            Optional<String> member,
            Map<String, Long> measures,
            Optional<FileEnding> fileEnding) {
        public Issue(Rule rule, Site site, Optional<String> member, Map<String, Long> measures) {
            this(rule, site, member, measures, Optional.empty());
        }

        public Issue {
            measures = Map.copyOf(measures);
        }

        public Code code() {
            return rule.code();
        }

        public static Issue at(Rule rule, Pointer pointer) {
            return new Issue(rule, Site.at(pointer), Optional.empty(), Map.of());
        }

        @Override
        public String toString() {
            return rule.spelling();
        }
    }

    public record Problems(List<Issue> details, Map<Code, Long> counts) {
        public Problems {
            details = List.copyOf(details);
            counts = Map.copyOf(counts);
        }

        public static Problems of(List<Issue> issues) {
            return ProblemRegistry.project(issues, Integer.MAX_VALUE, Integer.MAX_VALUE);
        }

        public static Problems one(Rule rule, Pointer pointer) {
            return of(List.of(Issue.at(rule, pointer)));
        }

        public Problems select(int perField, int perCode) {
            return new Problems(ProblemRegistry.project(details, perField, perCode).details, counts);
        }

        public static Problems merge(List<Problems> parts, int perField, int perCode) {
            return ProblemRegistry.merge(parts, perField, perCode);
        }

        public boolean clear() {
            return counts.isEmpty();
        }

        @Override
        public String toString() {
            return counts.toString();
        }
    }

    public interface Reading {
        Problems problems();
    }

    public static Problems problems(Reading reading) {
        return reading.problems();
    }

    public sealed interface InputReading extends Reading permits Input, Rejected {}

    public static final class Input implements InputReading {
        private final JsonValue tree;
        private final Measurements measures;
        private final Map<Pointer, LineColumn> positions;
        private final ReadOptions options;

        Input(JsonValue tree, Measurements measures, Map<Pointer, LineColumn> positions, ReadOptions options) {
            this.tree = tree;
            this.measures = measures;
            this.positions = Map.copyOf(positions);
            this.options = options;
        }

        public JsonValue tree() {
            return tree;
        }

        public Measurements measures() {
            return measures;
        }

        public Site site(Pointer pointer) {
            return new Site(Optional.of(pointer), Optional.ofNullable(positions.get(pointer)), List.of());
        }

        public Problems problems() {
            return Problems.of(List.of());
        }

        public ReadOptions options() {
            return options;
        }
    }

    public sealed interface ValueReading extends Reading permits Valid, Rejected {}

    public record Valid(TypedValue value) implements ValueReading {
        public Problems problems() {
            return Problems.of(List.of());
        }
    }

    public sealed interface Selection {
        record Present(Pointer location, JsonValue value) implements Selection {
            @Override
            public String toString() {
                return "Present";
            }
        }

        record Absent(Pointer location) implements Selection {}

        record Unreachable(Pointer location, Optional<String> required, Optional<String> actual) implements Selection {
            @Override
            public String toString() {
                return "Unreachable";
            }
        }
    }

    public static final class TypedValue {
        private final TypePlan plan;
        private final JsonValue value;
        private final JsonValue canonical;
        private final List<Foreign> foreign;

        TypedValue(TypePlan plan, JsonValue value, JsonValue canonical) {
            this(plan, value, canonical, List.of());
        }

        TypedValue(TypePlan plan, JsonValue value, JsonValue canonical, List<Foreign> foreign) {
            this.plan = plan;
            this.value = value;
            this.canonical = canonical;
            this.foreign = List.copyOf(foreign);
        }

        public JsonValue value() {
            return value;
        }

        public TypePlan plan() {
            return plan;
        }

        public List<Selection> select(List<Segment> path) {
            return ValuePaths.select(this, path);
        }

        public boolean sameContent(TypedValue other) {
            return ValuePaths.same(this, other);
        }

        public boolean sameWriting(TypedValue other) {
            return ValuePaths.sameWriting(canonical, other.canonical);
        }
    }

    public sealed interface DefinitionReading extends Reading permits Strict, Draft, Rejected {}

    public record Strict(DslDocument document) implements DefinitionReading {
        public Problems problems() {
            return Problems.of(List.of());
        }
    }

    public record Draft(
            Bytes original, Input input, Problems problems, Problems unfinished, Map<String, Long> compactBytes)
            implements DefinitionReading {
        public Draft {
            compactBytes = Map.copyOf(compactBytes);
        }

        @Override
        public String toString() {
            return "Draft";
        }
    }

    public record Rejected(Problems problems)
            implements DefinitionReading, ValueReading, InputReading, BuildResult, Loading, Declaration {
        @Override
        public Declaration use(Outside outside) {
            return this;
        }
    }

    public static final class DslDocument {
        private final Input input;
        private final TypedValue typed;

        private DslDocument(Input input, TypedValue typed) {
            this.input = input;
            this.typed = typed;
        }

        public Input input() {
            return input;
        }

        public JsonValue value() {
            return typed.value;
        }

        public List<Foreign> occurrences() {
            return typed.foreign;
        }

        public TypePlan plan() {
            return typed.plan;
        }
    }

    public static final class Definition {
        private final DslDocument document;

        private Definition(DslDocument document) {
            this.document = document;
        }

        public DslDocument document() {
            return document;
        }
    }

    public record Foreign(String name, Pointer pointer) {
        @Override
        public String toString() {
            return "Foreign";
        }
    }

    public record Outside(Foreign foreign, RegisteredDomain domain) {}

    public sealed interface Declaration extends Reading permits Adopted, Pending, Rejected, AtDomain {
        default Declaration use(Outside outside) {
            return new Rejected(Problems.one(Rule.REGISTRATION, outside.foreign.pointer));
        }
    }

    public record Adopted(TypePlan plan, Definition definition) implements Declaration {
        public Problems problems() {
            return Problems.of(List.of());
        }
    }

    public static final class Pending implements Declaration {
        private final DslDocument document;
        private final List<Foreign> remaining;

        private Pending(DslDocument document, List<Foreign> remaining) {
            this.document = document;
            this.remaining = List.copyOf(remaining);
        }

        public List<Foreign> foreign() {
            return remaining;
        }

        public Problems problems() {
            return Problems.of(List.of());
        }

        public Declaration use(Outside outside) {
            var item = outside.foreign;
            if (!remaining.contains(item) || document.plan().system.domains.get(item.name) != outside.domain)
                return new Rejected(Problems.one(Rule.REGISTRATION, item.pointer));
            var rest = new ArrayList<>(remaining);
            rest.remove(item);
            return adopt(document, rest);
        }
    }

    private static Declaration adopt(DslDocument document, List<Foreign> remaining) {
        return remaining.isEmpty()
                ? new Adopted(document.plan(), new Definition(document))
                : new Pending(document, remaining);
    }

    public record AtDomain(TypePlan plan, Shape shape) implements Declaration {
        public Problems problems() {
            return Problems.of(List.of());
        }

        public ValueReading accept(JsonValue value) {
            return new Valid(new TypedValue(plan, value, value));
        }
    }

    public static boolean decimal(String value) {
        return TextRules.decimal(value);
    }

    public static String singleLinePattern() {
        return TextRules.SINGLE_LINE;
    }

    public static int fileNameLimit() {
        return ShapeBounds.FILE_NAME;
    }

    public static int fileReferenceLimit() {
        return ShapeBounds.FILE_REFERENCE;
    }

    public static boolean validEnding(String ending) {
        return TextRules.ending(ending);
    }

    public static boolean isVisibleName(String value) {
        return TextRules.visible(value);
    }

    public record Occurrence(Pointer pointer, Site site) {}

    @FunctionalInterface
    public interface RegisteredDomain {
        ValueReading validate(JsonValue value, Declaration declaration, Occurrence occurrence);

        default JsonObject configuration(String name) {
            return PlanCompiler.configuration(name);
        }
    }

    @FunctionalInterface
    public interface Resolver {
        Outside resolve(Foreign foreign);
    }

    public sealed interface BuildResult extends Reading permits Built, Rejected {}

    public record Built(TypeSystem system) implements BuildResult {
        public Problems problems() {
            return Problems.of(List.of());
        }
    }

    public enum Kind {
        OBJECT("object"),
        VARIANT("variant"),
        REF("ref"),
        TEXT("text"),
        INTEGER("integer"),
        BOOLEAN("boolean"),
        DECIMAL("decimal"),
        DATE("date"),
        MOMENT("moment"),
        CHOICE("choice"),
        FILE("file"),
        ANY("any");
        private final String spelling;

        Kind(String spelling) {
            this.spelling = spelling;
        }

        public String spelling() {
            return spelling;
        }

        private static final Map<String, Kind> INDEX =
                Arrays.stream(values()).collect(Collectors.toUnmodifiableMap(Kind::spelling, Function.identity()));

        public static Optional<Kind> parse(String spelling) {
            return Optional.ofNullable(INDEX.get(spelling));
        }
    }

    public static final class Shape {
        final Pointer site;
        final Kind kind;
        final Map<String, JsonValue> attributes;
        final Map<String, Shape> fields;
        final Map<String, Shape> variants;
        final Map<String, Integer> options;
        final List<Shape> required;
        final int many;
        final boolean optional;
        final PlanValidator.Instruction instruction;

        Shape(PlanCompiler.Layout layout) {
            site = layout.site();
            kind = layout.kind();
            attributes = layout.attributes();
            fields = layout.fields();
            variants = layout.variants();
            options = layout.options();
            many = number("many", 0);
            optional = flag("optional");
            required = layout.required();
            instruction = PlanValidator.link(kind);
        }

        public Kind kind() {
            return kind;
        }

        public String name() {
            return text("name", "");
        }

        public Map<String, JsonValue> attributes() {
            return attributes;
        }

        public Map<String, Shape> fields() {
            return fields;
        }

        public Map<String, Shape> variants() {
            return variants;
        }

        JsonNumber fileSizeBound() {
            return (JsonNumber)
                    Objects.requireNonNull(attributes.get("max_bytes"), "A compiled file type requires a size bound");
        }

        public int many() {
            return many;
        }

        public boolean optional() {
            return optional;
        }

        public String text(String key, String fallback) {
            return attributes.get(key) instanceof JsonString s ? s.value() : fallback;
        }

        public int number(String key, int fallback) {
            return attributes.get(key) instanceof JsonNumber n ? Integer.parseInt(n.literal()) : fallback;
        }

        public boolean flag(String key) {
            return attributes.get(key) == JsonBoolean.TRUE;
        }

        public Pointer site() {
            return site;
        }
    }

    public static final class TypeSystem {
        private final Map<String, TypePlan> roots;
        private final Map<String, RegisteredDomain> domains;
        private final Map<String, Shape> shapes;
        private final Budget budget;
        private final Optional<String> measuredField;

        TypeSystem(PlanCompiler.Compiled graph, PlanAssembly.Settings settings) {
            this.shapes = graph.shapes();
            this.domains = settings.domains();
            this.budget = settings.budget();
            this.measuredField = settings.measuredField();
            var plans = new LinkedHashMap<String, TypePlan>();
            for (String name : graph.roots()) {
                var shape =
                        Objects.requireNonNull(shapes.get(name), "Every compiled root must resolve to a named type");
                plans.put(name, new TypePlan(this, shape));
            }
            roots = Collections.unmodifiableMap(plans);
        }

        public TypePlan root(String name) {
            return Objects.requireNonNull(roots.get(name), "Not a declared root");
        }

        public Declaration declare(DslDocument document) {
            if (document.plan().system != this) return new Rejected(Problems.one(Rule.DECLARATION, Pointer.root()));
            return adopt(document, document.typed.foreign);
        }

        public static final class Builder {
            private final PlanAssembly assembly;

            public Builder(JsonObject specification) {
                assembly = new PlanAssembly(specification);
            }

            public synchronized Builder budget(Budget budget) {
                assembly.budget(budget);
                return this;
            }

            public synchronized Builder parameters(Map<String, Long> values) {
                assembly.parameters(values);
                return this;
            }

            public synchronized Builder measure(String name) {
                assembly.measure(name);
                return this;
            }

            public synchronized Builder register(String name, RegisteredDomain domain) {
                assembly.register(name, domain);
                return this;
            }

            public BuildResult build() {
                var current = assembly.current();
                if (current != null) return current;
                synchronized (this) {
                    return assembly.compile();
                }
            }
        }
    }

    final TypeSystem system;
    final Shape root;

    private TypePlan(TypeSystem system, Shape root) {
        this.system = system;
        this.root = root;
    }

    public Shape root() {
        return root;
    }

    public Optional<TypePlan> field(String name) {
        return Optional.ofNullable(root.fields.get(name)).map(field -> new TypePlan(system, field));
    }

    public long maximumWrittenCodePoints() {
        return new ShapeBounds(this).maximum(root);
    }

    public Optional<TypePlan> namedPlan(String name) {
        return Optional.ofNullable(system.shapes.get(name)).map(shape -> new TypePlan(system, shape));
    }

    public Shape named(String name) {
        return Objects.requireNonNull(system.shapes.get(name));
    }

    public Budget budget() {
        return system.budget;
    }

    RegisteredDomain domain(String name) {
        return Objects.requireNonNull(system.domains.get(name));
    }

    boolean registered(String name) {
        return system.domains.containsKey(name);
    }

    public static InputReading inspect(Bytes bytes, Budget budget) {
        return InputReader.read(bytes, ReadOptions.of(budget), InputReader.Mode.STRICT);
    }

    public InputReading input(Bytes bytes, ReadOptions options) {
        return InputReader.read(bytes, options, InputReader.Mode.STRICT);
    }

    public InputReading input(JsonValue tree, ReadOptions options) {
        return InputReader.read(tree, options);
    }

    public ValueReading validate(InputReading reading, ReadOptions options) {
        return PlanReadings.validate(this, reading, options);
    }

    public DefinitionReading readDraft(Bytes bytes) {
        return readDraft(bytes, input -> Problems.of(List.of()));
    }

    public DefinitionReading readDraft(Bytes bytes, Function<Input, Problems> select) {
        return PlanReadings.draft(this, bytes, select, system.measuredField);
    }

    public DefinitionReading readStrict(Bytes bytes) {
        return readStrict(input(bytes, ReadOptions.of(budget())));
    }

    public DefinitionReading readStrict(InputReading reading) {
        if (reading instanceof Rejected rejected) return rejected;
        Input input = (Input) reading;
        if (!input.options.budget.equals(budget()))
            return new Rejected(Problems.one(Rule.DECLARATION, input.options.prefix));
        return switch (validate(input, input.options)) {
            case Valid valid -> new Strict(new DslDocument(input, valid.value));
            case Rejected rejected -> rejected;
        };
    }

    public record ContentHash(String text) {
        private static final String PREFIX = "sha256:";
        private static final Pattern FORMAT = Pattern.compile(PREFIX + "[a-f0-9]{64}");

        public ContentHash {
            if (!FORMAT.matcher(text).matches()) throw new IllegalArgumentException("Invalid SHA-256 identity");
        }

        static ContentHash of(Bytes digest) {
            return new ContentHash(PREFIX + HexFormat.of().formatHex(digest.toArray()));
        }

        public static ContentHash digest(Bytes bytes) {
            return CanonicalValues.digest(bytes);
        }
    }

    public sealed interface CanonicalWriting permits Written, BudgetRefused {}

    public record Written(Bytes bytes, ContentHash identity) implements CanonicalWriting {}

    public sealed interface CanonicalValueWriting permits CanonicalBytes, ContentDigest, BudgetRefused {}

    public record CanonicalBytes(Bytes bytes, Optional<ContentHash> identity) implements CanonicalValueWriting {}

    public record ContentDigest(ContentHash identity) implements CanonicalValueWriting {}

    public record BudgetRefused(Rule rule) implements CanonicalWriting, CanonicalValueWriting {}

    public CanonicalValueWriting write(TypedValue value, JsonOutput output) {
        if (value.plan != this) throw new IllegalArgumentException("Value belongs to a different plan");
        return CanonicalValues.write(value.canonical, budget(), output);
    }

    public CanonicalWriting canonicalDefinition(Definition definition) {
        return CanonicalValues.definition(this, definition.document.typed);
    }

    public sealed interface Loading extends Reading permits Loaded, Rejected {}

    public record Loaded(Definition definition, Written writing) implements Loading {
        public Problems problems() {
            return Problems.of(List.of());
        }
    }

    public Loading load(Bytes bytes, ContentHash expected, Resolver resolver) {
        return PlanReadings.load(this, bytes, expected, resolver);
    }
}
