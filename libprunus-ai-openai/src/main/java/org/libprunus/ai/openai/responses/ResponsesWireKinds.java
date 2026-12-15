package org.libprunus.ai.openai.responses;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

final class ResponsesWireKinds {
    private ResponsesWireKinds() {}

    enum ServiceTier {
        AUTO("auto"),
        DEFAULT("default"),
        FLEX("flex"),
        SCALE("scale"),
        PRIORITY("priority"),
        FAST("fast"),
        ULTRAFAST("ultrafast");

        static final String FIELD = "service_tier";
        private static final Map<String, ServiceTier> BY_SPELLING = index(values(), tier -> tier.spelling);

        private final String spelling;

        ServiceTier(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable ServiceTier of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }

        String spelling() {
            return spelling;
        }
    }

    enum ObjectKind {
        RESPONSE("response"),
        INPUT_TOKEN_COUNT("response.input_tokens");

        private static final Map<String, ObjectKind> BY_SPELLING = index(values(), kind -> kind.spelling);

        private final String spelling;

        ObjectKind(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable ObjectKind of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum Status {
        IN_PROGRESS("in_progress"),
        COMPLETED("completed"),
        INCOMPLETE("incomplete");

        private static final Map<String, Status> BY_SPELLING = index(values(), status -> status.spelling);

        private final String spelling;

        Status(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable Status of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }

        boolean terminal() {
            return switch (this) {
                case COMPLETED, INCOMPLETE -> true;
                case IN_PROGRESS -> false;
            };
        }
    }

    enum ItemKind {
        REASONING("reasoning"),
        MESSAGE("message"),
        FUNCTION_CALL("function_call"),
        WEB_SEARCH_CALL("web_search_call"),
        FUNCTION_CALL_OUTPUT("function_call_output");

        private static final Map<String, ItemKind> BY_SPELLING = index(values(), kind -> kind.spelling);

        private final String spelling;

        ItemKind(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable ItemKind of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum Role {
        USER("user"),
        ASSISTANT("assistant");

        private static final Map<String, Role> BY_SPELLING = index(values(), role -> role.spelling);

        private final String spelling;

        Role(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable Role of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum Phase {
        COMMENTARY("commentary"),
        FINAL_ANSWER("final_answer");

        private static final Map<String, Phase> BY_SPELLING = index(values(), kind -> kind.spelling);
        private final String spelling;

        Phase(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable Phase of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum InputPart {
        TEXT("input_text");

        private static final Map<String, InputPart> BY_SPELLING = index(values(), kind -> kind.spelling);
        private final String spelling;

        InputPart(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable InputPart of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum PartKind {
        OUTPUT_TEXT("output_text"),
        REFUSAL("refusal");

        private static final Map<String, PartKind> BY_SPELLING = index(values(), kind -> kind.spelling);

        private final String spelling;

        PartKind(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable PartKind of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum SummaryKind {
        TEXT("summary_text");

        private static final Map<String, SummaryKind> BY_SPELLING = index(values(), kind -> kind.spelling);
        private final String spelling;

        SummaryKind(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable SummaryKind of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    enum IncompleteReason {
        MAX_OUTPUT_TOKENS("max_output_tokens"),
        CONTENT_FILTER("content_filter");

        private static final Map<String, IncompleteReason> BY_SPELLING = index(values(), reason -> reason.spelling);
        private final String spelling;

        IncompleteReason(String spelling) {
            this.spelling = spelling;
        }

        static @Nullable IncompleteReason of(@Nullable String spelling) {
            return spelling == null ? null : BY_SPELLING.get(spelling);
        }
    }

    static <T extends Enum<T>> Map<String, T> index(T[] constants, Function<T, @Nullable String> spelling) {
        var byName = new HashMap<String, T>();
        for (var constant : constants) {
            String name = spelling.apply(constant);
            if (name != null) {
                byName.put(name, constant);
            }
        }
        return Map.copyOf(byName);
    }
}
