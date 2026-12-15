package org.libprunus.json.type;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.libprunus.core.bytes.Bytes;
import org.libprunus.json.JsonArray;
import org.libprunus.json.JsonObject;
import org.libprunus.json.type.TypePlan.Adopted;
import org.libprunus.json.type.TypePlan.BudgetRefused;
import org.libprunus.json.type.TypePlan.ContentHash;
import org.libprunus.json.type.TypePlan.Declaration;
import org.libprunus.json.type.TypePlan.DefinitionReading;
import org.libprunus.json.type.TypePlan.Draft;
import org.libprunus.json.type.TypePlan.Input;
import org.libprunus.json.type.TypePlan.InputReading;
import org.libprunus.json.type.TypePlan.Issue;
import org.libprunus.json.type.TypePlan.Loaded;
import org.libprunus.json.type.TypePlan.Loading;
import org.libprunus.json.type.TypePlan.Pending;
import org.libprunus.json.type.TypePlan.Pointer;
import org.libprunus.json.type.TypePlan.Problems;
import org.libprunus.json.type.TypePlan.ReadOptions;
import org.libprunus.json.type.TypePlan.Rejected;
import org.libprunus.json.type.TypePlan.Resolver;
import org.libprunus.json.type.TypePlan.Rule;
import org.libprunus.json.type.TypePlan.Strict;
import org.libprunus.json.type.TypePlan.ValueReading;
import org.libprunus.json.type.TypePlan.Written;

final class PlanReadings {
    private PlanReadings() {}

    static ValueReading validate(TypePlan plan, InputReading reading, ReadOptions options) {
        if (reading instanceof Rejected rejected) return rejected;
        Input input = (Input) reading;
        if (!input.options().equals(options)) return new Rejected(Problems.one(Rule.DECLARATION, options.prefix()));
        return new PlanValidator(plan, input).validate(plan.root());
    }

    static DefinitionReading draft(
            TypePlan plan, Bytes bytes, Function<Input, Problems> select, Optional<String> measuredField) {
        var reading = InputReader.read(bytes, ReadOptions.of(plan.budget()), InputReader.Mode.DRAFT);
        if (reading instanceof Rejected rejected) return rejected;
        Input input = (Input) reading;
        if (!(input.tree() instanceof JsonObject object)) return new Rejected(Problems.one(Rule.TYPE, Pointer.root()));
        var selection = select.apply(input);
        if (!selection.clear()) return new Rejected(selection);
        var issues = plan.validate(input, input.options()).problems().details();
        var invalid = new ArrayList<Issue>();
        var unfinished = new ArrayList<Issue>();
        for (var issue : issues) {
            if (issue.rule() == Rule.MISSING) unfinished.add(issue);
            else invalid.add(issue);
        }
        var measured = new LinkedHashMap<String, Long>();
        measuredField.ifPresent(field -> measured.put(
                field, CanonicalValues.size(TypePlan.member(object, field).orElseGet(() -> new JsonArray(List.of())))));
        return new Draft(bytes, input, Problems.of(invalid), Problems.of(unfinished), measured);
    }

    static Loading load(TypePlan plan, Bytes bytes, ContentHash expected, Resolver resolver) {
        var checked = plan.input(bytes, ReadOptions.of(plan.budget()));
        if (checked instanceof Rejected rejected) return rejected;
        if (!expected.equals(ContentHash.digest(bytes)))
            return new Rejected(Problems.one(Rule.CONTENT, Pointer.root()));
        var reading = plan.readStrict(checked);
        if (reading instanceof Rejected rejected) return rejected;
        Declaration declaration = plan.system.declare(((Strict) reading).document());
        while (declaration instanceof Pending pending)
            declaration = pending.use(resolver.resolve(pending.foreign().getFirst()));
        if (declaration instanceof Rejected rejected) return rejected;
        var definition = ((Adopted) declaration).definition();
        var writing = plan.canonicalDefinition(definition);
        if (writing instanceof BudgetRefused refused) return new Rejected(Problems.one(refused.rule(), Pointer.root()));
        var written = (Written) writing;
        if (!bytes.equals(written.bytes())) return new Rejected(Problems.one(Rule.CONTENT, Pointer.root()));
        return new Loaded(definition, written);
    }
}
