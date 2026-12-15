# OpenAI provider

`libprunus-ai-openai` is the OpenAI provider for [`libprunus-ai`](ai.md). It publishes one `ProtocolProvider`
that registers three protocols:

| Protocol id | What it speaks | Operations |
| --- | --- | --- |
| `openai-responses` | The OpenAI Responses API (`/v1/responses`) and its file-based Batch API (`/v1/files`, `/v1/batches`) | `GENERATE` |
| `llama-cpp-responses` | A Responses endpoint at the registered origin | `GENERATE` |
| `llama-cpp-rerank` | A `/v1/rerank` endpoint of a self-hosted server. It is not an OpenAI service. | `RERANK` |

The module sends nothing itself. It compiles registrations into a `ProtocolPlan`, encodes and decodes wire bytes,
and leaves delivery to the HTTP transport in [`libprunus-ai-http`](ai-http.md).
The OpenAI wire facts below follow the OpenAI API reference (Responses: Create, Batch, Files) and the guides on
structured outputs, reasoning, prompt caching, file inputs, images and vision, and error codes.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.ai.openai)
}
```

The module exposes `libprunus-ai` as an API dependency and brings `libprunus-ai-http` in at runtime.
Named consumers declare `requires org.libprunus.ai.openai;`. The module exports
`org.libprunus.ai.openai.registration`, which contains `OpenAi`. The HTTP transport is discovered on the
runtime class path as described in [HTTP transport wiring](ai-http.md#wiring).

## What can be called

| Protocol | Route | Status |
| --- | --- | --- |
| `openai-responses` | `GENERATE` with `Delivery.BATCH` | Callable through the batch client. Members are answer-only. |
| `openai-responses`, `llama-cpp-responses` | `GENERATE` with `Delivery.SINGLE` or `Delivery.STREAM` | Callable through `ModelClient.prepare` and `send`, with functions, hosted search and committed history. See "Ordinary calls". |
| `llama-cpp-rerank` | `RERANK` with `Delivery.SINGLE` | Callable through `ModelClient`. |

Batch members and ordinary calls share the answer formats, schema dialect, media, reasoning and usage rules below.
Tools, hosted search and conversation history are never offered to a batch member (`BatchFreezer` refuses them
with `BatchPreparationProblem.MEMBER_INVALID`); they belong to ordinary calls only.

## Registering the provider

```java
ModelClient.Builder builder = ModelClient.builder()
        .protocol(OpenAi.protocols())
        .endpoint(endpointRegistration)
        .model(modelRegistration);
```

`OpenAi.protocols()` is declared as a `ProtocolProvider`; the instance is a `PublishedProtocolProvider`, which
`ModelClient.Builder.protocol` requires. It accepts only published providers, and refuses a provider whose protocol ids are already registered.
The same provider also feeds `ProtocolCompiler.compile(List.of(OpenAi.protocols()), registrations, ConstructionBounds.PROFILE)`,
which returns `CompiledProtocols`; its `plans()` lists the `ProtocolPlan` of each registration.

- **Batch composition.** `OpenAi.protocols()` compiles `openai-responses` with the file batch protocol attached.
  A route with `Delivery.BATCH` gets the batch operations `AdmissionOperation.UPLOAD` and
  `AdmissionOperation.FILE_CREATION` plus a `BatchProtocol.Disposal`. A registration without a batch route gets
  neither.
- **Failures.** Every refusal surfaces from `ProtocolCompiler.compile` as an `IllegalArgumentException`, with a
  rule that depends on the step. A refusal thrown in the provider's own compile step (the list below) is reported
  as `RefusalRule.FAILED`, "Protocol compilation failed". Earlier and later checks use other rules: a protocol
  identifier no provider supports, or a route that conflicts with the model's registered operations, deliveries
  or batch and embedding facts, is `RefusalRule.CONSTRAINT`; a duplicate protocol identifier is
  `RefusalRule.DUPLICATE`; a list of providers, registrations, processing profiles, routes, cache profiles, erasures
  or resource constraints beyond the construction bounds is an item-count refusal.

### What an `openai-responses` registration must satisfy

A registration is refused when any of these holds:

- The model's protocol is not `openai-responses`.
- The endpoint origin is not exactly `https://api.openai.com`. A transport proxy can connect to that origin.
- The model declares protected reasoning blocks.
- A processing profile declares a physical resource constraint.
- A route's operation is not `Operation.GENERATE`.
- A route does not carry the retention mechanisms `RetentionMechanism.STORED_RESPONSE` and
  `RetentionMechanism.PROMPT_CACHE`, or the model offers `Strictness.STRICT` but a route lacks
  `RetentionMechanism.GRAMMAR_CACHE`.
- A route's `transport().encodedRequestBytes()` exceeds 33,554,432 bytes.
- A `Delivery.BATCH` route has no batch limits (`RouteConstraints.batch()`) or no
  `RetentionMechanism.REMOTE_FILE` retention.

The model name sent on the wire is `ModelRegistration.remoteModel()`.

### What a Responses registration may declare

Each Responses protocol identifier has its own registration policy.

| Policy | Protocol id | Origin | Batch | Hosted search | Cache |
| --- | --- | --- | --- | --- | --- |
| Cloud | `openai-responses` | Must be `https://api.openai.com` | Allowed, when batch composition is supplied | Encodable modes `NETWORK` and `OFFLINE`; forced only for the models the adapter lists | The automatic profile the adapter defines, on the endpoint's cache domain |
| Local | `llama-cpp-responses` | Any origin the registration's endpoint names | Refused (`IllegalArgumentException`, "Protocol compilation failed") | Encodable modes are the registration's declared search domains; never forced | Exactly the allowed uses and profiles the registration declares |

Both share the same encoder, decoders and count reader, and both are refused for a model with protected
reasoning blocks or physical resource claims. The local protocol does not inherit the cloud origin, forced-search model list or batch ability. Counting for a registered local origin sends to that origin; nothing is probed.

Cloud registration requires both `STORED_RESPONSE` and `PROMPT_CACHE` retention facts. Local registration
follows the retention requirements of its declared cache profiles. Both require `GRAMMAR_CACHE` when strict
output is supported.

## What the Responses adapter sends

A batch member is one `Generation`. Its request body is built from the `Generation` and the registered model; the
member is wrapped as one JSON line of the batch input file (see the batch section). An ordinary call builds the
same body and adds the fields listed under "Ordinary calls".

| Wire field | Source |
| --- | --- |
| `model` | `ModelRegistration.remoteModel()` |
| `max_output_tokens` | `Generation.maximumOutputTokens()` |
| `truncation` | Always `disabled`. A request that does not fit the context window fails instead of being cut. |
| `input` | See below |
| `text.format` | The answer format, see "Structured output" |
| `reasoning` | See "Reasoning" |

The adapter sets no `store`, `prompt_cache_key`, `stream`, `tools`, `tool_choice` or `include` field on a batch
member. The input list below is the batch member layout; an ordinary call places committed history and the
`{}` placeholder as described under "Ordinary calls".

`input` is a list of message items, in this order:

1. A `developer` message with the instruction text.
2. For `AnswerFormat.JsonText` only, a `developer` message with the schema.
3. One `user` message per version-context value.
4. One `user` message per media item.
5. A `developer` message with the run instructions, when present.
6. One `user` message per shared value, then one per turn value.

A text message carries one `input_text` content part; a media message carries one `input_image` (PNG, JPEG) or
`input_file` (PDF) part. Named values are encoded by the shared binding encoder of
`libprunus-ai`. When version context, shared values and turn values are all empty, a `user` message holding `{}` is
added so the request always has user input.

### Structured output

| `AnswerFormat` | Sent as | Reply check |
| --- | --- | --- |
| `Text` | `text.format` of type `text` | Any non-empty text. |
| `JsonObject` | type `json_object` | The text must parse to a JSON object. |
| `JsonText` | type `text`, with the schema as a developer message | The text must parse and satisfy the schema. |
| `JsonSchema` | type `json_schema`, name `answer`, the schema, and `strict` | The text must parse and satisfy the schema. |

`strict` is `true` for `Strictness.STRICT` and `false` for `Strictness.RELAXED`.
The registered model must declare the answer kind (`AnswerKind`: `TEXT`, `JSON_OBJECT`, `JSON_TEXT`,
`JSON_SCHEMA`) and, for `JsonSchema`, the strictness; otherwise the member is refused.

The adapter accepts a narrower schema dialect than OpenAI does, and the same dialect is used to check replies:

- The root is an object schema. Every schema node has a `type` of `object`, `array`, `string`, `integer`,
  `number`, `boolean` or `null`.
- Allowed keywords are `type`, `properties`, `required`, `additionalProperties`, `items`, `enum`, `const`,
  `description` and `title`. `additionalProperties` may only be `false`. `enum` and `const` values must be scalars
  of the node's type. An array node must declare `items`. Every name in `required` must be a declared property.
- Any other keyword (for example `anyOf`, `pattern`, `format`, `$ref`) is refused.
- Each keyword group must also be declared by the model's `SchemaFeature` set: `OBJECT`, `CLOSED_PROPERTIES`,
  `REQUIRED`, `ITEMS`, `ENUM`, `CONST`.
- With `Strictness.STRICT`, every object must set `additionalProperties` to `false` and list every declared
  property in `required`. OpenAI's Structured Outputs guide states the same two requirements.

### Media inputs

`Generation.media()` items become `user` messages. A PNG or JPEG becomes an `input_image` part with a base64 data
URL; a PDF becomes an `input_file` part named `media-<n>.pdf` with a base64 `file_data` data URL.
OpenAI documents data-URL images and base64 `file_data` in the images and vision guide and the file inputs guide.

A media item is refused when its type is not one of `MediaKind` (`PNG`, `JPEG`, `PDF`), when the model does not
declare that kind, when the SHA-256 of its content differs from its declared content hash, or when the encoded
member would exceed the route's request budget. File ids and file URLs are never used; media is always inline.

### Reasoning

`ReasoningRequest.effort()` is sent as `reasoning.effort` with the `ReasoningEffort` spelling (`none`, `minimal`,
`low`, `medium`, `high`, `xhigh`, `max`). `SummarySelection.REQUEST` is sent as `reasoning.summary` of `auto`;
`OMIT` sends nothing.
A member is refused when its effort is not in the model's registered efforts, when no effort is given but the
model cannot omit one, or when a summary is requested from a model that does not declare summaries.
Encrypted reasoning content is never requested and protected reasoning blocks are refused at registration, so
reasoning is not carried from one call to the next. Reasoning items in a reply are skipped.

### Prompt caching

The adapter declares one cache profile for each `openai-responses` route: mechanism `CacheMechanism.AUTOMATIC`, uses
`CacheUse.REUSE` and `CacheUse.DISABLED`, reuse controls `CacheReuseControl.OPTIMIZATION_KEY` and
`CacheReuseControl.AUTOMATIC`, boundary `CacheBoundary.BASE`, and no clear controls. A `llama-cpp-responses`
route uses the cache settings from its registration.
OpenAI's prompt caching guide describes caching as automatic, with `prompt_cache_key` optional: it separates cache accounting, and is
recommended for routing on models before GPT-5.6. A batch member sends no `prompt_cache_key`, so batch members rely on automatic caching only; an ordinary call
sends one under the conditions listed under "Ordinary calls".
Cached and cache-written input tokens come back in the usage fields mapped below.

### Tools and hosted search

Ordinary calls encode function tools (flat `type: function` objects with `name`, `description`, `parameters` and
an explicit `strict`) and the hosted `web_search` tool (`external_web_access`, `filters.allowed_domains`, and
`include` of `web_search_call.action.sources`). Batch members must be `ToolOffer.AnswerOnly` with
`SearchRequest.Off`, so neither is reachable from a batch.
Cloud routes offer hosted search in `SearchMode.NETWORK` and `SearchMode.OFFLINE`. A cloud registration can enable
forced search for `gpt-6.1-terra` or `gpt-6-luna`. Local routes offer on-demand search in the modes in their
registration. The compiler refuses a registration that enables forcing a search mode the selected protocol and
model cannot force. See "Ordinary calls" for what is sent.

## Replies and outcomes

### A batch member reply

Each line of the batch output file is decoded on its own. A line yields no result (the core treats the member as
undecodable) unless all of these hold:

- `custom_id` is a string naming a member of the batch.
- `error` is `null`, and `response.status_code` is `200` with an object `body`.
- The body has `object` equal to `response`, `model` equal to the registered remote model, `status` equal to
  `completed` or `incomplete`, and no `error`.

A decodable line becomes `CallOutcome.Answered`, with the answer below and the usage below, observed with
transport status 200.

| Reply | `ExecutedAnswer` |
| --- | --- |
| `status` `incomplete`, any `incomplete_details.reason` (the Responses reference lists `max_output_tokens`, `max_messages`, `content_filter` and `steered`) | `Invalid(OutputProblem.INCOMPLETE)` |
| Output is not an array, or holds an item other than `reasoning` and an assistant `message` with status `completed` | `Invalid(OutputProblem.OUTPUT_INVALID)` |
| A message part that is neither `output_text` nor `refusal` | `Invalid(OutputProblem.OUTPUT_INVALID)` |
| A `refusal` part and no text | `Refusal(ExecutedRefusal.PROVIDER_REFUSAL)` |
| A `refusal` part together with text | `Invalid(OutputProblem.OUTPUT_INVALID)` |
| Empty text, or text that fails its answer-format check | `Invalid(OutputProblem.OUTPUT_INVALID)` |
| Valid text | `Candidate(Answer.Text)` |

`OutputProblem` has the constants `INCOMPLETE`, `OUTPUT_INVALID` and `TOOL_SELECTION_INVALID`; a batch member
never produces `TOOL_SELECTION_INVALID`. `ExecutedRefusal` has the single constant `PROVIDER_REFUSAL`.
OpenAI's structured outputs guide describes the `refusal` content part and the incomplete status handled above.

### Usage

Usage is read from the response `usage` object into a `NormalizedUsage` whose input partition is
`TOTAL_INCLUDES_DISJOINT_CACHE` (the total input count includes the cached counts).

| Wire field | `Dimension` |
| --- | --- |
| `input_tokens` | `TOTAL_INPUT` |
| `input_tokens_details.cached_tokens` | `CACHE_READ` |
| `input_tokens_details.cache_write_tokens` | `CACHE_WRITE` |
| `output_tokens` | `OUTPUT` |
| `output_tokens_details.reasoning_tokens` | `REASONING` |

A field that is absent is not reported; a field that is present but not a number is recorded as an explicit null.
For batch members and ordinary calls with search off, `SEARCH` is `NotApplicable`. With search on, cloud routes
report the billable request count when the reply contains a valid count. Local routes leave it unreported.
See "Hosted search observations and facts". Write-tier dimensions are `WriteContainer.NOT_APPLICABLE`.
The fields are those of the `usage` object in the OpenAI Responses reference.

## Ordinary calls

`ModelClient.prepare` and `send` run a `Generation` against a `Delivery.SINGLE` or `Delivery.STREAM` route of
`openai-responses` or `llama-cpp-responses`. The same `Generation` can be sent with either delivery. A stream
can deliver observations as it receives events.

### What an ordinary call adds to the request

The request is one `POST /v1/responses` body with the fields of "What the Responses adapter sends", plus:

| Wire field | When |
| --- | --- |
| `stream` | `true` for `Delivery.STREAM` only. |
| `store` | Only when `CallRequest.storeResponse(boolean)` was set; the value is written as given. Absent: the field is omitted. The library does not restrict the value or derive it from caching or deployment policy. |
| `tools`, `parallel_tool_calls` | When function tools are offered: one flat `function` object per tool, and `parallel_tool_calls` `false` for `ToolSelectionMode.SINGLE`, `true` for `PARALLEL`. An answer-only generation sends neither functions nor search. |
| `tools` (`web_search`), `include` | `SearchRequest.OnDemand` or `Forced`: a `web_search` tool with `external_web_access` (`true` for `NETWORK`, `false` for `OFFLINE`), `filters.allowed_domains` when the domains are named, and `include` `web_search_call.action.sources`. Functions and search can be offered together. `Off` sends no search. |
| `tool_choice` | `SearchRequest.Forced` only: `allowed_tools` with mode `required` and the single `web_search` tool. |
| `prompt_cache_key` | See "Cache optimization key". |

Input layout differs from a batch member in two places: the committed history of earlier turns follows the
shared values and precedes the turn values (it follows all values when there are no turn values), and the latest
committed turn is last. The `{}` user message is added when version context, shared values and turn values are all
empty.

Preparation refuses a search request with `CAPABILITY_UNSUPPORTED` if it exceeds the registered modes or domain
coverage, or if it requests forcing on a model whose registration allows only on-demand search. An encoded body
over the effective byte limit is `REQUEST_TOO_LARGE`; a body exactly at the limit is accepted. When the input
exceeds the context window, `truncation` `disabled` makes the provider refuse the request.

### Cache optimization key

`prompt_cache_key` is written only when all of these hold:

- the request uses `CacheIntent.REUSE` (which needs a `CachePartition`);
- the client builder has a `scopedDigest` for the endpoint's `CacheDomain`;
- a cache profile of the route allows `CacheUse.REUSE`, lists `CacheReuseControl.OPTIMIZATION_KEY` and has
  `CacheBoundary.BASE`. The default profile for `openai-responses` has all three.

The key is computed from the offered tool definitions, the instruction, the schema of a `JsonText` or `JsonSchema`
format, and every value and media block that precedes the first turn value. Turn values and committed history do
not enter it. With `CacheIntent.DISABLED` or no digest, no key is sent.

### Delivery and preview

`Delivery.SINGLE` expects one JSON reply (`application/json`); `Delivery.STREAM` expects `text/event-stream`.
A non-200 reply is always read as one JSON error object, whichever delivery was requested, so a `STREAM` call
that receives a JSON rejection is still classified (see "Rejections and refusals").

For `STREAM` the decoder checks each event: the SSE event name must equal the JSON `type`, `sequence_number` must
be present, and the response id, model and `object` must agree across events. An event whose sequence number was
already seen is ignored when its bytes are identical; different bytes under a seen number stop the preview, and
invalidate the call when the stream is already terminal or the event is `response.completed` or
`response.incomplete`. A `response.failed` or `error` event invalidates the call.

Preview (`SendOptions.preview`) releases only a continuous, verified run of assistant text:

- Text is taken from `response.output_text.delta` events of assistant `message` items whose output index, item id
  and content index match the items announced before them, in sequence-number order starting at 0.
- The first break stops the preview for the rest of the exchange: a missing or out-of-order sequence number, an
  output item that is not an assistant message (a function call, reasoning or web search item), an unknown event
  type, or a mismatch of positions. Text still waiting in the scanner is discarded, not released, and a clean
  delta that arrives later does not resume it. The preview then ends as `PreviewObservation.Interrupted`.
- Function arguments, reasoning and `encrypted_content` never reach the preview.
- Stopping the preview does not stop the exchange. If the same response then delivers a consistent terminal
  event and the stream ends cleanly, the call settles normally; the answer is read from the terminal response,
  never assembled from preview text.

### Settling an exchange

A call settles from the terminal response only when the reply was HTTP 200 and the exchange ended with a verified
end of stream, with proven handoff and no recorded problems. Anything else, including a missing, conflicting or
malformed terminal event, a response with another model or id, or a connection that ends before the stream end is
verified, is `CallOutcome.Uncertain`: no candidate, no tool choices and no committable turn.

The terminal response must have status `completed`, or `incomplete` with `incomplete_details.reason` of
`max_output_tokens` or `content_filter`; it must hold an `output` array and no `error`. Output is then read
with the rules of "A batch member reply", with these additions:

| Reply | `CallOutcome` |
| --- | --- |
| `status` `incomplete` | `Answered(Invalid(INCOMPLETE))`, even when the text is valid JSON. |
| Function calls whose names and arguments match the offered tools (arguments parse to an object that satisfies the tool's input schema, call ids present and unique) | `ToolCalls`; text in the same reply is kept as `Observation.accompanyingText()`. |
| An unknown tool name, a namespace, a missing or repeated call id, bad arguments, a status other than `completed`, or more than one call under `ToolSelectionMode.SINGLE` | `Answered(Invalid(TOOL_SELECTION_INVALID))` for the whole reply; no choice is executable. |
| A `refusal` part together with text or function calls | `Answered(Invalid(OUTPUT_INVALID))`. |

Usage is kept for every one of these. `Observation.processing()` is always `ObservedProcessing.Unverified`; the
requested processing profile is not taken as proof of the tier that served the call.

`ToolCalls` and valid answers carry a continuation that `ModelClient.commit` uses: it checks the tool results
against the offered functions, writes the model's function calls and one `function_call_output` per result in
order, and accepts a candidate text answer only with no results. A preview, a structurally invalid
group and an uncertain outcome never yield a committable turn.

An invalid selection can be committed only when the terminal response establishes a verified, ordered group
with at least one rejected invocation. Supply one result per call in the original order. Each rejected call
requires a matching `ToolResult.ClosedError`, and each accepted call still requires a matching result.
The outcome remains `Answered(Invalid(TOOL_SELECTION_INVALID))`. The original output observation is unchanged.

### Cancellation and timeouts

A cancellation after the request may have been written, an elapsed call window, or an interrupted sending thread
ends the call as `Uncertain` unless the verified terminal was already settled. Before the first write the same
signal gives `StoppedBeforeHandoff(CANCELLED)`. The `Uncertain` outcome keeps the search actions the stream had
already delivered and independently verified (in arrival order) on `Observation.search()`, `searchExecution()`
`UNVERIFIED`, and no completion or usage facts. Queued search observations are still delivered to the
`SearchObserver` before it is closed; preview text not yet released is discarded and the preview is interrupted.
Nothing is resent or resumed.

### Rejections and refusals

For an ordinary call, the adapter checks that the reply belongs to the original exchange, that handoff is proven
and that reception reached a verified end without transport problems. The status must match the response head.
For the table below, the error response must have status 400 or higher, the JSON media type and a single JSON
object containing an `error` object. A bare error status or an invalid envelope yields `Uncertain`.

| Status and error | `CallOutcome` |
| --- | --- |
| 400 | `Refused(INVALID_REQUEST)` |
| 401 | `Refused(AUTHENTICATION)` |
| 403 | `Refused(PERMISSION)` |
| 404 | `Refused(MODEL_OR_RESOURCE_UNAVAILABLE)` |
| 413 | `Refused(TOO_LARGE)` |
| 429 with `error.type` `insufficient_quota` or an `error.code` in `ResponsesRejection.EXHAUSTED`, including `organization_spend_limit_exceeded` | `Refused(SPEND_LIMIT)` |
| Other 429 or 503 | `TurnedAway` with the `Retry-After` inspection result |
| Every other status | `Uncertain` |

The adapter treats a verified 503 rejection or a verified 429 rejection without a quota or spend marker as a
temporary refusal before execution. This is the protocol rule behind `TurnedAway`. An unknown or absent
`error.code` does not override that rule. The code, when present, is retained as `TransportEvidence.providerCode()`.

`Retry-After` describes timing only. The result can be `Valid`, `Missing`, `Invalid` or `TooLarge`. None of these
values establishes whether the request ran. Use the classified outcome when deciding whether to retry.
[Batch write replies](#write-replies-upload-and-create) use a separate mapping.

### Hosted search observations and facts

With search enabled, the response's completed `web_search_call` items become `SearchObservation`s: `search`
actions keep their queries, reported query and sources; `open_page` keeps the reported URL and `find_in_page` the
URL and pattern. A missing action, an unknown action type or missing fields is kept as an incomplete observation
with its `SearchIncompleteReason`. An item seen again is deduplicated when identical, completed with newly
reported fields when it only adds, and marked `ITEM_CONFLICT` on inconsistent identity or query evidence.
When a matching terminal action supplies a revised source list, that list replaces the earlier list in full.
The settled actions follow output order. A `STREAM` call delivers each completed item to the `SearchObserver`
as soon as it is read, within the route's observation byte limit. Items still arrive when the preview has stopped.
`SINGLE` calls deliver nothing to observers; the observations are on the `Observation`.

`Observation.searchExecution()` is empty when search was `Off`. Otherwise:

- `EXECUTED` when at least one completed search item has a recognized, non-conflicting action;
- `UNVERIFIED` when a search item is unrecognized or conflicting, a search item did not complete, or the reply
  was invalid or incomplete with no such action found;
- `NOT_EXECUTED` only when the settled reply holds no search item and is otherwise valid.

An `Uncertain` outcome with search on is always `UNVERIFIED`.

With search off, `Dimension.SEARCH` is `NotApplicable`. With search on, the cloud protocol reports the billable
request count from the response's top-level `tool_usage.web_search.num_requests`. The quantity is `Unreported`
if the count is missing or invalid. The local protocol leaves `SEARCH` unreported with search on. Search actions
are recorded separately as evidence.

Annotations of type `url_citation` on nonempty `output_text` blocks of a candidate answer or text accompanying
an accepted function selection become `Observation.answerCitations()`. Each carries the answer content identity,
the offsets as reported, the URL, the optional title and whether `SendOptions.citationDestination` accepted the URL.
The unit of the reported offsets is unverified, so no span is derived. URLs are never fetched.
A reasoning summary is kept only when requested, registered for the model, and taken from completed reasoning
items within the observation byte limit.

## Counting input tokens

`ModelClient.countInputTokens` is available on `SINGLE` and `STREAM` generation routes registered as
`openai-responses` or `llama-cpp-responses`. Batch operations and reranking have no count operation.

- **Preparation.** `ModelClient.prepareInputTokenCount(call)` returns a prepared request view or a local
  refusal without contacting the provider or claiming generation. The client prepares the count once per
  frozen call. Each send uses a separate exchange. A local refusal sends nothing and supplies no token count.
- **Cloud input.** The adapter renders generation once. For `openai-responses`, it reuses the exact `model`,
  ordered `input` (including instructions, history and media), `text`, `truncation` and any emitted `reasoning`,
  `tools`, `parallel_tool_calls` and `tool_choice`. Nested names and values stay intact. The count excludes
  top-level `max_output_tokens`, `stream`, `store`, `service_tier`, `prompt_cache_options`, `prompt_cache_key`,
  `include` and `max_tool_calls`. Generation keeps its original bytes and output limit. The count uses the same
  request byte bound and accepts at most 131072 input items. An unclassified body annotation or a reopened
  wire without the original typed input prevents cloud count preparation.
- **Request.** For `llama-cpp-responses`, the count carries the whole frozen generation body. Both protocols
  preserve the method and ordered headers and post to `/v1/responses/input_tokens` at the frozen call's
  registered origin without probing or falling back to another origin. A stream route receives its count as JSON.
- **`200`.** The reader requires exactly one `Content-Type` of `application/json`, optionally with
  `charset=utf-8`, and one complete JSON record. The record must have an `object` member equal to
  `response.input_tokens` and a numeric `input_tokens` that is an integer.
  Member order is free. Integrality is decided from the numeral alone (`3`, `3.0` and `3e0` count; `3.5` and
  `1e-1` do not), without expanding the exponent. The result is `Counted` with the original numeral as a
  `JsonNumber`: no range, sign or window comparison, and a value above `long` is kept exactly. A missing or
  mistyped field, a wrong `object`, a non-integer, a repeated member, or an invalid body gives `Uncertain`,
  with `ObservationProblem.RESPONSE_INVALID` in the evidence. A refused media type also gives `Uncertain`.
- **`400`.** A complete `ErrorResponse` (an `error` object with string `type` and `message`, and `code` and
  `param` each a string or `null`) gives `Refused(RefusalReason.INVALID_REQUEST)`. A recordable string `code`
  becomes provider-code evidence. The evidence excludes the error message. An incomplete `400` body gives
  `Uncertain`.
- **Other errors.** A bare error status or an error outside the proven `400` contract yields `Uncertain`.
  For example, a `429` can carry a provider code and `Retry-After` evidence while the outcome is still
  `Uncertain`. A qualifying redirect is reported by the transport as `Redirected`. The adapter reads an
  outcome from a body only after a verified end of reception with proven hand-off.
- **Policy.** Each protocol applies its [registration policy](#what-a-responses-registration-may-declare).
- **Upstream.** The count follows the OpenAI OpenAPI description at commit `d06ec3a`: operation
  `POST /responses/input_tokens` and the schemas `TokenCountsBody`, `TokenCountsResource`, `ErrorResponse` and
  `TooManyRequests`.
- **Deployment compatibility.** Both protocols use the same reply reader.
  Field-combination support on the count endpoint and compatibility with a particular llama.cpp release
  remain deployment-specific.

## The file-based batch protocol


`OpenAi.protocols()` attaches a `BatchProtocol.Disposal` to a batch route.
Its wire constants are the completion window `24h`, the upload file name `input.jsonl`, the purpose `batch`
and the endpoint `/v1/responses`. The batch client of `libprunus-ai` drives the steps; the maximum members and the
result window come from the route's `BatchLimits`.

| Step | Request | Accepted reply |
| --- | --- | --- |
| Member | One JSON line `{"custom_id", "method": "POST", "url": "/v1/responses", "body": ...}` | - |
| Upload | `POST /v1/files`, multipart with a `file` part (`input.jsonl`, `application/jsonl`) and a `purpose` part `batch` | HTTP 200, JSON, an object `file` with `purpose` `batch` and `filename` `input.jsonl` |
| Create | `POST /v1/batches` with `input_file_id`, `endpoint`, `completion_window` | HTTP 200, JSON, an object `batch` that echoes the input file id, endpoint and window |
| Status | `GET /v1/batches/{id}` | HTTP 200, JSON, bound to the same endpoint and window |
| Retrieve | `GET /v1/files/{id}/content` for the output file or the error file | HTTP 200; one page, no continuation |
| Cleanup | `DELETE /v1/files/{id}` | HTTP 200, JSON, object `file` with `deleted` `true` |

- **Members.** `encodeMember` accepts only a frozen `POST /v1/responses` request whose only header is
  `Content-Type: application/json`, and refuses one that sets `stream` to anything but `false`. A line larger
  than the smallest of the route's request budget, the JSON writer's limit and the byte limit passed to
  `encodeMember` is refused as too large.
  An unusable member is refused as invalid; a request whose input is not a `Generation` as a binding mismatch.
- **Upload framing.** The multipart boundary must be 1 to 70 characters of `A-Z`, `a-z`, `0-9` and `-`.
- **Identifiers.** A remote file or batch id must be a single path segment: it is refused when empty, `.` or `..`,
  or when it holds `/`, `\`, `%` or a control character.
- **Locators.** Files are addressed by id only; a locator that is not immutable is refused.
- **No lookup.** Files and batches carry no key that proves an original submission, so `encodeLookup` and
  `decodeLookup` throw `UnsupportedOperationException` and `maximumLookupPages()` is `1`. A submission whose
  outcome is uncertain cannot be recovered by lookup.
- **No continuation.** A read with a cursor is refused.

### Write replies (upload and create)

An accepted reply binds the new object to the original submission. Any other reply is classified by status:

| Status | `WriteResponse` |
| --- | --- |
| 200 with a matching body | `Accepted` |
| 400, 422 | `Refused(RefusalReason.INVALID_REQUEST)` |
| 401 | `Refused(RefusalReason.AUTHENTICATION)` |
| 402 | `Refused(RefusalReason.BILLING)` |
| 403 | `Refused(RefusalReason.PERMISSION)` |
| 404 | `Refused(RefusalReason.MODEL_OR_RESOURCE_UNAVAILABLE)` |
| 409 | `Refused(RefusalReason.CONFLICT)` |
| 413 | `Refused(RefusalReason.TOO_LARGE)` |
| 429 with a `Retry-After` inspection result | `TurnedAway` with that result, including `Missing`, `Invalid` or `TooLarge` |
| 429 without an inspection result, 200 with a body that does not match, and every other status | `Uncertain`, with `ObservationProblem.RESPONSE_INVALID` added for a 2xx status |

Batch write replies never produce `SPEND_LIMIT` or `OTHER_CONFIRMED`. For ordinary calls, a 429 with
`error.code` set to `organization_spend_limit_exceeded` produces `Refused(SPEND_LIMIT)`.
See [Rejections and refusals](#rejections-and-refusals).

### Status replies

A status reply that is not HTTP 200 JSON, or that does not echo the registered endpoint and window, is
`StatusResponse.Unavailable`. Otherwise the batch `status` maps as follows.

| Batch `status` | `StatusResponse` |
| --- | --- |
| `validating`, `in_progress`, `finalizing`, `cancelling` | `Pending` |
| `completed` | `Ready` with the output and error file ids that are present; `Unavailable` when neither is present |
| `expired`, `cancelled` | `Ready` when an output or error file exists, otherwise `Failed` |
| `failed` | `Failed`, carrying the provider status as the provider code |
| any other value | `Unavailable` |

`output_file_id` and `error_file_id` must each be a string or `null` when present.

### Results

`openResults` verifies the read (HTTP 200 on an immutable object) and decodes the file line by line as described
under "A batch member reply". A member that failed on OpenAI's side appears in the error file or with a non-200
`status_code`; the adapter returns no result for it.

### Cleanup

`encodeCleanup` deletes one file. `verifiedAbsent` accepts only an HTTP 200 JSON reply of object `file` with
`deleted` `true`, and returns the file id it names.

## Reranking

`llama-cpp-rerank` targets a self-hosted server's `/v1/rerank` endpoint and requires a verified direct route for
llama.cpp build `b11556`.

- **Registration.** The model must offer exactly `Operation.RERANK` with `Delivery.SINGLE`, no tools, no answer
  kinds, strictness, schema features or media, no reasoning efforts, summaries or protected blocks, and no physical
  resource constraints. Every route must be `RERANK` with `Delivery.SINGLE`, with no batch limits, embedding facts or
  retention mechanisms. Each route also needs a verified direct route for that server build, supplied through
  `ModelClient.Builder.directRoutes(VerifiedDirectRoute.Deployment)`; direct routes are not available behind a
  proxy.
- **Caching.** The only cache use is `CacheUse.DISABLED` (`CacheMechanism.DISABLED_EXPLICIT`). A request must use
  `CacheIntent.DISABLED`.
- **Request.** A `Reranking` input (`new Reranking(query, documents, resultLimit)`; at least one document, and a
  result limit between one and the document count) is sent as `POST /v1/rerank` with `model`, `query`,
  `documents` and `top_n`, where `top_n` is the document count. The request is refused when it does not match the
  compiled route, or holds more documents than the construction bounds allow.
- **Reply.** HTTP 200 with a single JSON content type and one record. The body must have `object` equal to `list`,
  `model` equal to the registered remote model, a `results` array of `index` and `relevance_score`, and no
  `error`. The results must cover every input index exactly once. They are sorted by score, highest first, ties
  broken by the lower index, and cut to the result limit, giving `Candidate(Answer.Ranking)`.
- **Outcomes.** A result set that is not a full permutation gives `Invalid(OutputProblem.OUTPUT_INVALID)`. A reply
  that is not HTTP 200 JSON, is malformed, or cannot be tied to the original attempt gives
  `CallOutcome.Uncertain`.
- **Usage.** `prompt_tokens` is `TOTAL_INPUT`; `total_tokens` is accepted as an alias that must agree
  (`UsageIssue.USAGE_PARTITION_CONFLICT` otherwise), and a malformed count gives `UsageIssue.COUNT_INVALID`.
  `OUTPUT`, `REASONING` and `SEARCH` are `NotApplicable`.

## Test support

The `test-fixtures` variant of `libprunus-ai-openai` carries reply builders for the Responses, files and batches
wire shapes (`ResponsesPeerReplies`, `FilesAndBatchesReplies`) and a ready registration (`ResponsesRegistration`).
They return `PeerReply` values for the scripted model peer of `libprunus-ai`, which the variant exposes as an API
dependency.

```kotlin
testImplementation(testFixtures("org.libprunus:libprunus-ai-openai:<version>"))
```

```xml
<dependency>
    <groupId>org.libprunus</groupId>
    <artifactId>libprunus-ai-openai</artifactId>
    <version>${libprunus.version}</version>
    <type>jar</type>
    <classifier>test-fixtures</classifier>
    <scope>test</scope>
</dependency>
<dependency>
    <groupId>org.libprunus</groupId>
    <artifactId>libprunus-ai</artifactId>
    <version>${libprunus.version}</version>
    <type>jar</type>
    <classifier>test-fixtures</classifier>
    <scope>test</scope>
</dependency>
```

For Maven, declare both classified JARs alongside the ordinary `libprunus-ai-openai` dependency. Gradle Module
Metadata supplies the fixture variant's dependency on `libprunus-ai` fixtures when Gradle selects the variant.

A peer answering every Responses call with the default completed reply, and the endpoint registration that
reaches it:

```java
EndpointRegistration endpointThroughPeer(ModelPeer peer, DestinationBinding destination) {
    var registration = new ResponsesRegistration();
    registration.proxy = Optional.of(peer.proxyTarget());
    return registration.endpoint(destination);
}

void serve(
        DestinationBinding destination,
        ModelRegistration model,
        InstructionBindings instructions,
        LargeResponsePermits permits,
        Consumer<ModelClient> calls) throws InterruptedException {
    var completed = ResponsesPeerReplies.envelope(new JsonObject(List.of()));
    Function<PeerRequest, PeerReply> responder = request ->
            ResponsesPeerReplies.completed(Delivery.SINGLE, completed);
    try (var peer = ModelPeer.proxying(URI.create("https://api.openai.com"), responder)) {
        var client = ModelClient.builder()
                .protocol(OpenAi.protocols())
                .endpoint(endpointThroughPeer(peer, destination))
                .model(model)
                .instructions(instructions)
                .largeResponsePermits(permits)
                .maximumConcurrentExchanges(4)
                .tlsContext(destination.endpoint(), peer.tlsContext())
                .build();
        try {
            calls.accept(client);
        } finally {
            client.shutdown();
            client.awaitTermination(Duration.ofSeconds(30));
        }
    }
}
```

## What the adapter deliberately does not support

- **Other cloud origins.** `openai-responses` requires `https://api.openai.com` as the origin. Register a local
  Responses endpoint with `llama-cpp-responses`.
- **Other operations.** No embeddings. `Operation.EMBED` is refused by the Responses protocol, and reranking is a
  separate protocol.
- **Tools, hosted search and history in batch members.** Members are answer-only, single-turn.
- **Conversation state held by OpenAI.** No `previous_response_id`; history is replayed from the client's
  `CommittedHistory`. `store` is written only when the caller sets `CallRequest.storeResponse`, and never on a
  batch member. The adapter never uses `truncation` `auto`.
- **Reconnecting or resending a stream.** A broken stream is not resumed; see "Ordinary calls".
- **Carried reasoning.** No encrypted reasoning content and no protected reasoning blocks.
- **Media beyond `PNG`, `JPEG` and `PDF`,** and any media by file id or URL. OpenAI accepts more; the adapter does
  not send it.
- **JSON Schema beyond the dialect above.**
- **Batch variations.** A completion window other than `24h`, creating a batch from inline requests
  (`AdmissionOperation.INLINE_CREATION`), cancelling a batch, recovering a submission by lookup, and paged or
  continued result reads.
- **Physical resource constraints** (slots, affinity) on `openai-responses` and `llama-cpp-rerank` profiles.
