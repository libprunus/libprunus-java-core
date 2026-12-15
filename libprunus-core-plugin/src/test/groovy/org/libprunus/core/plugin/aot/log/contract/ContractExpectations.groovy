package org.libprunus.core.plugin.aot.log.contract

/** Only method overrides inherit a non-Plain annotation when their own layer is Plain. */
final class ContractExpectations {

    private static final List<String> ROOT_ACCESSES = ['public', 'protected', 'package', 'private']
    // The three-level inheritance fixtures place every layer in the same runtime package, so
    // package-private inherited fields stay visible; only private fields are dropped.
    private static final List<String> INHERITED_ACCESSES = ['public', 'protected', 'package']

    private enum AnnotationKind { Plain, Sensitive, DoNotLog, DoLog }

    private static final Map<String, AnnotationKind> ANNOTATIONS_BY_NAME =
            AnnotationKind.values().collectEntries { kind -> [(kind.name()): kind] }

    private enum FieldPolicy { SUPPRESS, MASK, PASS_THROUGH }

    static String expectedChildToString(String childAnno, String parentAnno, String grandparentAnno) {
        String effectiveChildAnnotation = childAnno
        String effectiveParentAnnotation = parentAnno
        String effectiveGrandparentAnnotation = grandparentAnno

        String childName = "ThreeLevelChild${childAnno}FromParent${parentAnno}Grandparent${grandparentAnno}Subject"
        String parentName = "ThreeLevelParent${parentAnno}FromGrandparent${grandparentAnno}Subject"
        String grandparentName = "ThreeLevelGrandparent${grandparentAnno}Subject"

        List<Map> rendered = []
        rendered.addAll(layerFields(childName, effectiveChildAnnotation, ROOT_ACCESSES))
        rendered.addAll(layerFields(parentName, effectiveParentAnnotation, INHERITED_ACCESSES))
        rendered.addAll(layerFields(grandparentName, effectiveGrandparentAnnotation, INHERITED_ACCESSES))

        Set<String> shadowed = findShadowedNames(rendered)

        String body = rendered.collect { Map f ->
            String label = shadowed.contains(f.name) ? "${f.name}(${f.owner})" : f.name
            "${label}=${f.display}"
        }.join(', ')

        "${childName}(${body})"
    }

    private static AnnotationKind firstNonPlain(List<String> annotations) {
        String selected = annotations.find { it != AnnotationKind.Plain.name() } ?: AnnotationKind.Plain.name()
        ANNOTATIONS_BY_NAME.get(selected)
    }

    /** Returns the ordered list of fields a layer contributes to the rendered toString. */
    private static List<Map> layerFields(String owner, String effectiveClassAnno, List<String> accessFilter) {
        List<Map> out = []
        for (AnnotationKind kind : AnnotationKind.values()) {
            for (String access : ROOT_ACCESSES) {
                if (!accessFilter.contains(access)) continue
                FieldPolicy fieldPolicy = resolveFieldPolicy(kind, effectiveClassAnno)
                String display
                switch (fieldPolicy) {
                    case FieldPolicy.SUPPRESS:
                        continue
                    case FieldPolicy.MASK:
                        display = '***'
                        break
                    case FieldPolicy.PASS_THROUGH:
                        String prefix = kind == AnnotationKind.Plain ? 'plain' : kind.name().toLowerCase()
                        display = prefix + "-${access}-value"
                        break
                }
                String name = access + kind.name()
                out << [name: name, owner: owner, display: display]
            }
        }
        out
    }

    private static FieldPolicy resolveFieldPolicy(AnnotationKind fieldKind, String effectiveClassAnno) {
        switch (fieldKind) {
            case AnnotationKind.DoNotLog:
                return FieldPolicy.SUPPRESS
            case AnnotationKind.Sensitive:
                return FieldPolicy.MASK
            case AnnotationKind.DoLog:
                return FieldPolicy.PASS_THROUGH
            case AnnotationKind.Plain:
                switch (ANNOTATIONS_BY_NAME.get(effectiveClassAnno)) {
                    case AnnotationKind.DoNotLog:
                        return FieldPolicy.SUPPRESS
                    case AnnotationKind.Sensitive:
                        return FieldPolicy.MASK
                    case AnnotationKind.DoLog:
                    case AnnotationKind.Plain:
                        return FieldPolicy.PASS_THROUGH
                    default:
                        throw new IllegalArgumentException("unknown class anno: ${effectiveClassAnno}")
                }
            default:
                throw new IllegalArgumentException("unknown field kind: ${fieldKind}")
        }
    }

    private static Set<String> findShadowedNames(List<Map> rendered) {
        Set<String> seen = new HashSet<>()
        Set<String> dups = new LinkedHashSet<>()
        for (Map f : rendered) {
            if (!seen.add(f.name as String)) {
                dups << (f.name as String)
            }
        }
        dups
    }

    static List<String> expectedCallsiteForChild(String childAnno, String parentAnno, String grandparentAnno) {
        AnnotationKind selfEffectiveChildAnnotation = ANNOTATIONS_BY_NAME.get(childAnno)
        AnnotationKind selfEffectiveParentAnnotation = ANNOTATIONS_BY_NAME.get(parentAnno)
        AnnotationKind selfEffectiveGrandparentAnnotation = ANNOTATIONS_BY_NAME.get(grandparentAnno)
        AnnotationKind overrideEffectiveChildAnnotation = firstNonPlain([childAnno, parentAnno, grandparentAnno])
        AnnotationKind overrideEffectiveParentAnnotation = firstNonPlain([parentAnno, grandparentAnno])
        AnnotationKind overrideEffectiveGrandparentAnnotation = selfEffectiveGrandparentAnnotation

        String childClass = "ThreeLevelChild${childAnno}FromParent${parentAnno}Grandparent${grandparentAnno}Subject"
        String parentClass = "ThreeLevelParent${parentAnno}FromGrandparent${grandparentAnno}Subject"
        String grandparentClass = "ThreeLevelGrandparent${grandparentAnno}Subject"

        List<String> lines = []

        lines << "INFO  boundary - ===BOUNDARY grandparentOwn==="
        lines.addAll(simpleMethodLines(grandparentClass, 'grandparentOwn', selfEffectiveGrandparentAnnotation))

        lines << "INFO  boundary - ===BOUNDARY parentOwn==="
        lines.addAll(simpleMethodLines(parentClass, 'parentOwn', selfEffectiveParentAnnotation))

        lines << "INFO  boundary - ===BOUNDARY childOwn==="
        lines.addAll(simpleMethodLines(childClass, 'childOwn', selfEffectiveChildAnnotation))

        lines << "INFO  boundary - ===BOUNDARY inheritedMethod==="
        lines << enterLine(childClass, 'inheritedMethod', overrideEffectiveChildAnnotation)
        lines << enterLine(parentClass, 'inheritedMethod', overrideEffectiveParentAnnotation)
        lines << enterLine(grandparentClass, 'inheritedMethod', overrideEffectiveGrandparentAnnotation)
        lines << exitLine(grandparentClass, 'inheritedMethod', overrideEffectiveGrandparentAnnotation)
        lines << exitLine(parentClass, 'inheritedMethod', overrideEffectiveParentAnnotation)
        lines << exitLine(childClass, 'inheritedMethod', overrideEffectiveChildAnnotation)

        lines << "INFO  boundary - ===BOUNDARY END==="
        lines
    }

    private static List<String> simpleMethodLines(
            String declaringClass, String methodName, AnnotationKind effectivePolicy) {
        [enterLine(declaringClass, methodName, effectivePolicy), exitLine(declaringClass, methodName, effectivePolicy)]
    }

    private static String enterLine(String declaringClass, String methodName, AnnotationKind effectivePolicy) {
        String arguments = switch (effectivePolicy ?: AnnotationKind.Plain) {
            case AnnotationKind.DoNotLog -> 's=***, l=arg-l'
            case AnnotationKind.Sensitive -> 'x=***, s=***, l=arg-l'
            case AnnotationKind.Plain, AnnotationKind.DoLog -> 'x=arg-x, s=***, l=arg-l'
        }
        "INFO  ${declaringClass} - |> [ENTER] ${declaringClass}.${methodName}(${arguments})"
    }

    private static String exitLine(String declaringClass, String methodName, AnnotationKind effectivePolicy) {
        String result = switch (effectivePolicy ?: AnnotationKind.Plain) {
            case AnnotationKind.DoNotLog -> ''
            case AnnotationKind.Sensitive -> 'value=***'
            case AnnotationKind.Plain, AnnotationKind.DoLog -> 'value=arg-x'
        }
        "INFO  ${declaringClass} - |< [EXIT] ${declaringClass}.${methodName}(${result})"
    }
}
