# Model client

`libprunus-ai` is a provider-neutral client for model calls: text and structured generation with tools,
embeddings and reranking, and batch submission. It has no HTTP code and no provider knowledge of its own. A
call is described in provider-neutral terms, checked against what the registered model can do, frozen into
bytes, sent through a transport, and answered with a closed outcome that says what is known about it.

Transport and providers are separate modules:

- `ai-http.md` describes the HTTP transport (`libprunus-ai-http`) the client loads at build time.
- `ai-openai.md` describes the OpenAI provider (`libprunus-ai-openai`) and the protocol identifiers it registers.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.libprunus.bom))
    implementation(libs.libprunus.ai)
    runtimeOnly(libs.libprunus.ai.http)
    implementation(libs.libprunus.ai.openai)
}
```

`ModelClient.Builder.build()` loads exactly one `ProtocolTransportFactory` through `ServiceLoader` and
refuses the build with `IllegalArgumentException` when it is missing ("Transport provider is missing"),
ambiguous, not loadable, or not the `libprunus-ai-http` artifact of the same version as the client.

## Conventions

- **Builders are single use.** Every builder refuses a second `build()` with `IllegalStateException`.
- **Construction refuses with `IllegalArgumentException`.** A null, an out-of-range value, a duplicate or a
  violated cross-field rule is refused where it is supplied. The refusing rule is logged at DEBUG on
  `org.libprunus.ai.logging.RuleRefusal` (and on `org.libprunus.ai.cost`, `usage`, `wire`, `observation` and
  `outcome` for the types of those packages). `RefusalRule` is the closed set of rule labels (below).
- **Everything is bounded.** `ConstructionBounds` carries every count and length limit. `ModelClient.builder()`
  uses `ConstructionBounds.PROFILE`; `ModelClient.builder(bounds)` and the `builder(bounds)` or `(..., bounds)`
  overloads of the request and registration types take your own. Build one with `ConstructionBounds.builder()`.
- **Closed results.** Every result a call can produce is a sealed interface or an enum, listed in this
  document. Switch over them exhaustively; there is no "other" branch to forget.
- **Content is kept out of `toString()`.** Types that carry content (`Answer.Text`, `NamedValue`, `ToolChoice`,
  `ToolResult`, `ToolError`) print their size or type. `CredentialSourceId` prints only its class name.

### ConstructionBounds defaults

Each value is positive, except `batchSchemaDepth`, which may be zero. They are defined in `ConstructionBounds.Builder`.

| Setter | Default | Bounds |
| --- | ---: | --- |
| `items(int)` | 1,024 | Elements of any collection of a request, registration or outcome; also the turns of a committed history. |
| `slotCandidates(int)` | 1,024 | `SlotRegistration` candidates. |
| `exclusiveLimits(int)` | 1,024 | `SlotRegistration` exclusive limits. |
| `exclusiveEvidenceBytes(int)` | 16,384 | Evidence of one exclusive slot limit. |
| `erasureEvidenceBytes(int)` | 16,384 | Evidence of a verified erasure. |
| `partitionBytes(int)` | 1,024 | A `CachePartition`. |
| `identifierLength(int)` | 256 | Length of a registered identifier. |
| `identifierAlphabet(IdentifierAlphabet)` | `VISIBLE_ASCII` | `VISIBLE_ASCII` or `UNRESTRICTED`. |
| `instructionVersionLength(int)` | 1,024 | An `InstructionVersion`. |
| `displayNameLength(int)` | 1,024 | A model display name. |
| `proxyHostLength(int)` | 255 | A `ProxyTarget` host. |
| `regionLength(int)` | 64 | A region name. |
| `headerFieldBytes(int)` | 32,768 | One HTTP header field. |
| `usageLexemeLength(int)` | 256 | A usage count spelling. |
| `manifestUtf8Bytes(int)` | 33,554,432 | The instruction manifest and tool descriptions. |
| `batchSnapshotBytes(int)` | 4,194,304 | A saved batch snapshot. |
| `historySnapshotBytes(int)` | 4,194,304 | A saved committed history, including its envelope. |
| `batchSchemaDepth(int)` | unbounded, capped at `items` | Schema nesting in a batch. |
| `batchFileBytes(int)` | 33,554,432 | A batch input file. |
| `cancellationRegistrations(int)` | 1,024 | Registrations on one `CancellationSource`. |
| `publicationCloseTimeout(Duration)` | 10 seconds | HTTP transport shutdown timeout. |

Text values (`NamedValue` names, `VersionedText.text`, tool errors, reranking documents) are limited to
`ConstructionBounds.MAXIMUM_TEXT_UTF16_UNITS` (33,554,432 UTF-16 code units).

## Identifiers

Registered identifiers are final classes built from a string, validated against `identifierLength` and
`identifierAlphabet`, and compared by class and text:

`EndpointId`, `ReceiverId`, `AccountId`, `ModelKey`, `ModelRevision`, `DescriptorId`, `ProtocolId`,
`ProcessingId`, `ToolNamingRuleId`, `CacheDomain`, `QuotaDomain`, `SendDomain`, `CredentialSourceId`,
`CatalogId`, `PriceVersionId`, `MeteringRuleId`, `AdapterName`, `AdapterVersion`,
`RegionId`, `BackendId`, `InstanceId`, `ContextBand`.

Identifiers a caller chooses per use are `CustomId` (a batch member), `BatchId`, `BatchStageId`.
The client assigns the `ExchangeId` of each send.
Identifiers the remote side reports are `ProviderResponseId`, `ProviderCallId`, `ProviderItemId`,
`RemoteBatchId`, `RemoteFileId`, `ObjectVersion`.

`DestinationBinding(EndpointId, ReceiverId, AccountId)` names where a call goes and under which account.
`ModelIdentity(ModelKey, ModelRevision, DescriptorId)` pins a registered model: the key names a model,
the revision and descriptor name the exact registration.

## Building a ModelClient

```java
ModelClient client = ModelClient.builder()
        .endpoint(endpoint)
        .model(model)
        .protocol(OpenAi.protocols())
        .instructions(InstructionBindings.of(List.of(
                new VersionedText(new InstructionVersion("v1"), "Answer briefly."))))
        .credentialSource(new CredentialSourceId("primary"), credentialSource)
        .largeResponsePermits(permits)
        .maximumConcurrentExchanges(4)
        .build();
```

| Builder method | Meaning |
| --- | --- |
| `endpoint(EndpointRegistration)` | Registers an endpoint. A duplicate `EndpointId` is refused. |
| `model(ModelRegistration)` | Registers a model and makes it the current revision of its `ModelKey`. A second current model for one key is refused. |
| `pinnedModel(ModelRegistration)` | Registers a model that is addressable by its full `ModelIdentity` but is not current. |
| `protocol(ProtocolProvider)` | Registers a protocol provider. It must be a `PublishedProtocolProvider`; its protocol identifiers must be nonempty, unique and not registered by another provider. |
| `instructions(InstructionBindings)` | Required. The instruction texts a generation may use. |
| `credentialSource(CredentialSourceId, CredentialSource)` | Registers a source of credentials. |
| `scopedDigest(CacheDomain, UnaryOperator<Bytes>)` | Supplies the keyed digest that prompt-cache keys of a cache domain derive from (see Prompt caching). |
| `directRoutes(VerifiedDirectRoute.Deployment)` | Supplies deployment-verified routes to protocols that need them, such as a local reranking pool. |
| `tlsContext(EndpointId, SSLContext)` | Optional. The TLS context of one endpoint; without it the JVM default applies. |
| `slotRegistration(EndpointId, SlotRegistration)` | Optional. The physical slots of one endpoint (see Admission and limits). An exclusive registration also needs `slotCoordinator`. |
| `slotCoordinator(SlotCoordinator)` | Optional. The client's slot authority. |
| `traceContextSource(TransportConfiguration.TraceContextSource)` | Optional. Supplies the trace context of each exchange; without it no propagation header is sent. |
| `callPolicy(CallPolicy<C, F>)` | Optional. Registers one policy for the client's send, count and batch exchanges. The last registration is used. |
| `firstWriteObservation(FirstWriteObservation)` | Optional. Lets the host prove that the first request byte was written (see Handoff evidence). |
| `largeResponsePermits(LargeResponsePermits)` | Required. Bounds concurrent large response bodies. |
| `frozenRequestBytes(int)` | Largest frozen request. The value is positive and at most 33,554,432 bytes, which is also the default. It also caps the encoded history of a conversation. |
| `maximumConcurrentExchanges(int)` | Required, positive. Size of the shared send capacity. |
| `batchAttempts(BatchAttemptAuthority)`, `batchReads(BatchReadAuthority)` | Enable batches. Both or neither; one without the other is refused. |

The endpoint-keyed settings keep the last value set for an endpoint and may be set before the endpoint is
registered; a setting for an endpoint that is never registered is ignored.

`build()` compiles every model against its protocol, assembles the `ModelCatalog`, resolves registered
credential sources and opens the transport without fetching credentials. It refuses a missing model,
an unregistered endpoint or credential source, a protocol artifact that does not match the loaded
transport, or either batch authority without the other. A failed build closes everything it opened.

`ModelClient` is thread-safe. `catalog()` returns the `ModelCatalog`:

- `models()` lists the current `ModelKey`s.
- `describe(ModelKey)` returns an `Optional` of the current `ModelDescription`, empty for an unknown key.
- `pinned(ModelIdentity)` returns an `Optional` of the description of an exact revision, empty when that
  revision is not registered.
- A `ModelDescription` carries the `registration()`, `destination()`, `adapter()` and a `semantics()` digest.
- `toolName(ToolNamingRuleId, ToolNameInput)` derives the provider-visible name of a tool.

### Endpoints

```java
EndpointRegistration endpoint = EndpointRegistration.builder()
        .destination(new DestinationBinding(
                new EndpointId("main"), new ReceiverId("receiver"), new AccountId("account")))
        .origin(URI.create("https://models.example.com"))
        .region("region-a")
        .sendDomain(new SendDomain("send"))
        .quotaDomain(new QuotaDomain("quota"))
        .cacheDomain(new CacheDomain("cache"))
        .isolation(CacheIsolation.SHARED)
        .connectTimeout(Duration.ofSeconds(5))
        .credentialSource(new CredentialSourceId("primary"))
        .authentication(EndpointAuthentication.bearer())
        .build();
```

For bearer or raw-header authentication, provide the ID of a registered source. Omitting
`authentication` with a source uses the protocol default, including API-key authentication for Messages.
For an unauthenticated endpoint, explicitly set `.authentication(EndpointAuthentication.none())` and omit
the source. The proxy is optional.

- **Origin.** `http` or `https`, with a host, and no user info, query or fragment. An IP literal must parse.
  The default length limit is 2,048 UTF-16 units, changed with `originLength(int)`.
- **Region.** ASCII letters, digits, `.`, `_` and `-`, at most 64 characters.
- **Connect timeout.** Positive.
- **Isolation.** `CacheIsolation`: `SHARED`, `VERIFIED_PRIVATE`.
- **Domains.** The send, quota and cache domains name the pools that admission, quotas and prompt caches
  are shared within.
- **Proxy.** `proxy(ProxyTarget)` takes an `InetSocketAddress` with a nonzero port and a host without control
  characters.

TLS trust, slot registration and the other transport settings belong to the transport configuration, see
`ai-http.md`.

### Model registrations

A `ModelRegistration` states what a model can do. A call is refused at preparation when it asks for more.

```java
ModelRegistration model = ModelRegistration.builder()
        .identity(new ModelIdentity(
                new ModelKey("example-model"), new ModelRevision("r1"), new DescriptorId("edition-1")))
        .displayName("Example model")
        .endpoint(new EndpointId("main"))
        .protocol(new ProtocolId("openai-responses"))
        .remoteModel("example-remote-model")
        .namingRule(new ToolNamingRuleId("functions"))
        .operations(new OperationCapabilities(Map.of(Operation.GENERATE, Set.of(Delivery.SINGLE))))
        .toolsAndOutput(ToolOutputCapabilities.builder()
                .tools(Set.of(ToolCount.NONE, ToolCount.SINGLE))
                .answers(Set.of(AnswerKind.TEXT, AnswerKind.JSON_SCHEMA))
                .strictness(Set.of(Strictness.STRICT))
                .schema(EnumSet.allOf(SchemaFeature.class))
                .media(Set.of())
                .build())
        .search(SearchCapabilities.builder().domains(Map.of()).canForceSearch(false).build())
        .reasoning(ReasoningCapabilities.builder()
                .efforts(Set.of(ReasoningEffort.NONE))
                .mayOmit(true)
                .summaries(false)
                .protectedBlocks(List.of())
                .build())
        .processing(List.of(processing))
        .routes(Map.of(route, constraints))
        .build();
```

The protocol identifier and `remoteModel` come from the provider module (`ai-openai.md`). `processing`,
`route` and `constraints` are built as shown below. The sections of a registration:

| Part | Type | Content |
| --- | --- | --- |
| `operations` | `OperationCapabilities(Map<Operation, Set<Delivery>>)` | Which operation is served in which delivery. |
| `toolsAndOutput` | `ToolOutputCapabilities` | Tool counts, answer kinds, strictness levels, schema features, media kinds. |
| `search` | `SearchCapabilities` | Hosted search: the domains covered per active mode and whether search can be forced. |
| `reasoning` | `ReasoningCapabilities` | Efforts, whether effort may be omitted, summaries, protected blocks. |
| `processing` | `List<ProcessingProfile>` | Per processing mode: cache profile, residency, resource limits, reconciliation window. |
| `routes` | `Map<OperationRoute, RouteConstraints>` | Per `OperationRoute(Operation, Delivery, ProcessingId)`: retention, transport, cache, and optionally embedding and batch limits. |

```java
OperationRoute route = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId("standard"));
CacheProfile cacheProfile = CacheProfile.builder()
        .domain(new CacheDomain("cache"))
        .mechanism(CacheMechanism.DISABLED_EXPLICIT)
        .allowedUses(Set.of(CacheUse.DISABLED))
        .boundaries(Set.of())
        .reuseControls(Set.of())
        .clearControls(Set.of())
        .build();
RegionCoverage regions = new RegionCoverage(Set.of(new RegionId("region-a")), Residency.PINNED_REGION);
ProcessingProfile processing = ProcessingProfile.builder()
        .id(route.processing())
        .cache(cacheProfile)
        .resources(ResourceConstraints.builder()
                .limits(List.of(new ResourceLimit(
                        ResourceKind.INPUT, 8_192L, ResourceUnit.TOKENS, new CapabilityScope(route, Optional.empty()))))
                .physical(List.of())
                .build())
        .residency(ResidencyPolicy.builder()
                .endpoint(new EndpointId("main"))
                .processing(route.processing())
                .processingRegions(regions)
                .retentionRegions(regions)
                .build())
        .reconciliation(new Reconciliation(Duration.ofMinutes(1), ReconciliationStart.SENT_COMMIT))
        .build();
RouteConstraints constraints = RouteConstraints.builder()
        .retention(RetentionPolicy.builder().mechanisms(Map.of()).build())
        .transport(new TransportLimits(
                1_048_576L, ReceptionLimits.builder().recordBytes(1_048_576).records(1).build()))
        .cache(new RouteCacheRestrictions(Set.of(CacheUse.DISABLED), Set.of(cacheProfile)))
        .build();
```

`RouteConstraints.Builder` also has `embedding(EmbeddingCapability)` (required for `Operation.EMBED`) and
`batch(BatchLimits)` (required for `Delivery.BATCH`). `CapabilityScope(route, Optional<InvocationKind>)` narrows a limit to one invocation kind. A route need not register an `INPUT` or `SHARED_WINDOW` limit; limits that are registered are published unchanged;
`PhysicalResourceConstraint` ties a scope to a `SlotTopology`. `RetentionPolicy.mechanisms` maps each
`RetentionMechanism` the route uses to its `RetentionBounds` (minimum life, maximum retention, verified erasures).

`ReceptionLimits` bounds what the client accepts from the wire. Its builder defaults are
`recordBytes` 8,388,608 (never above the frozen request budget), `records` 1,024, `headerCount` 100,
`headerBytes` 32,768, `jsonDepth` 1,000, `observationBytes` 16,384, `bodyIdle` 10 seconds, and `wireBytes` and
`decodedBytes` 201,392,128 each. `ReceptionLimits.builder(maximumFrozenBytes)` states the frozen budget that
`recordBytes` must fit in.

`BatchLimits(int maximumMembers, Duration resultWindow)` requires a positive count and a positive window.

#### Capability and registration vocabularies

| Type | Constants |
| --- | --- |
| `Operation` | `GENERATE`, `EMBED`, `RERANK` |
| `Delivery` | `SINGLE`, `STREAM`, `BATCH` |
| `ToolCount` | `NONE`, `SINGLE`, `PARALLEL` |
| `AnswerKind` | `TEXT`, `JSON_OBJECT`, `JSON_TEXT`, `JSON_SCHEMA` |
| `Strictness` | `RELAXED`, `STRICT` |
| `SchemaFeature` | `OBJECT`, `CLOSED_PROPERTIES`, `REQUIRED`, `ITEMS`, `ENUM`, `CONST` |
| `MediaKind` | `PNG`, `JPEG`, `PDF` (`image/png`, `image/jpeg`, `application/pdf`) |
| `SearchMode` | `OFF`, `OFFLINE`, `NETWORK` (only `OFFLINE` and `NETWORK` are active) |
| `ReasoningEffort` | `NONE`, `MINIMAL`, `LOW`, `MEDIUM`, `HIGH`, `XHIGH`, `MAX` |
| `ProtectedBlockKind` | `THINKING`, `REDACTED_THINKING` |
| `Preservation` | `AS_RECEIVED`, `NOT_APPLICABLE` |
| `InvocationKind` | `INITIAL`, `CONTINUATION`, `ANSWER_ONLY` |
| `ResourceKind` | `INPUT`, `OUTPUT`, `SHARED_WINDOW`, `REQUEST`, `CUMULATIVE_RECEPTION`, `CONCURRENCY` |
| `ResourceUnit` | `TOKENS`, `CODE_POINTS`, `BYTES`, `RECORDS`, `CALLS` |
| `Residency` | `DECLARED_REGION`, `PINNED_REGION` |
| `ReconciliationStart` | `SENT_COMMIT`, `BATCH_ACCEPTED_COMMIT` |
| `RetentionMechanism` | `PROMPT_CACHE`, `STORED_RESPONSE`, `GRAMMAR_CACHE`, `PROTECTED_BLOCK`, `KV`, `REMOTE_FILE` |
| `Pooling` | `MEAN`, `CLS`, `LAST` |
| `VectorNormalization` | `NONE`, `L2` |

`SearchDomains` is `All` or `Named(List<DomainName>)`; a named set refuses duplicate names, and `SearchCapabilities`
drops a named domain already covered by a parent domain. `EmbeddingProjection` is `Remote` or `Local(Pooling, VectorNormalization)`.
`EmbeddingCapability(defaultDimension, requestedDimensions, projection)` states which dimensions an
embedding request may ask for.

### Instructions

`InstructionBindings.of(List<VersionedText>)` installs the instruction texts a generation may use, keyed by
`InstructionVersion`. A version may repeat only with identical text. A `Generation` carries its instruction as
a `VersionedText`; the text must encode to exactly the installed UTF-8 bytes for that version, otherwise
preparation refuses with `PreparationProblem.CALL_INVALID`. The manifest is bounded by `manifestUtf8Bytes`.

### Credentials

Register a deployment-provided `org.libprunus.core.credential.CredentialSource` with
`ModelClient.Builder.credentialSource(id, source)`. The deployment owns the source and its lifetime.
The client obtains credentials from the registered source without starting a publisher or watching for changes.

Each credentialed exchange calls `useOnce(CredentialUseRequest, CredentialConsumer)` with the actual
model key. Models sharing an endpoint can select different credentials. Input counting, generation and
each batch operation acquire credentials separately, including after recovery. The source lends the
current material to `CredentialConsumer.use(char[])` synchronously on the calling thread and clears the
buffer on exit. It returns `CredentialUseResult.USED` or `CredentialUseResult.UNAVAILABLE`.

If acquisition fails before dispatch, the exchange stops with `CREDENTIALS` and sends nothing.
There is no automatic retry or fallback to anonymous access. Explicit `none()` skips acquisition.
`CachePartition` scopes cache reuse independently of credential selection.

### Large response permits and send capacity

`maximumConcurrentExchanges` sizes one `SendCapacityPool` shared by all endpoints. A send takes one slot of it
(see Sending).

`LargeResponsePermits` bounds how many large response bodies are read at once. When a response body passes
`thresholdBytes()` the transport pauses reading and calls `acquire(CallWindow, CancellationSignal)`. The
result is a `PermitResult`: `Acquired(LargeResponsePermit)` resumes the body and closing the permit releases
it; `WindowClosed` and `Cancelled` close the exchange.

```java
Semaphore large = new Semaphore(2);
LargeResponsePermits permits = new LargeResponsePermits() {
    @Override
    public long thresholdBytes() {
        return 1_048_576L;
    }

    @Override
    public PermitResult acquire(CallWindow window, CancellationSignal cancellation) {
        try {
            if (!large.tryAcquire(window.remaining().total().toNanos(), TimeUnit.NANOSECONDS)) {
                return new PermitResult.WindowClosed();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new PermitResult.Cancelled();
        }
        AtomicBoolean released = new AtomicBoolean();
        return new PermitResult.Acquired(() -> {
            if (released.compareAndSet(false, true)) {
                large.release();
            }
        });
    }
};
```

`thresholdBytes()` must be positive. `LargeResponsePermit.close()` must be idempotent. A permit shared by several
clients is the way to bound memory across them.

## Making a request

A call is two steps: `prepare` turns a `CallRequest` into a `Preparation`, which is `Prepared(FrozenCall)` or
`Refused(PreparationProblem)`, and `send` sends the `FrozenCall`. Nothing is
written to the wire before `send`.

```java
CallRequest request = CallRequest.builder()
        .route(RouteSelection.builder()
                .model(model.identity())
                .delivery(Delivery.SINGLE)
                .processing(new ProcessingId("standard"))
                .build())
        .cache(CacheIntent.DISABLED)
        .input(generation)
        .notAfter(Instant.now().plusSeconds(60))
        .build();

switch (client.prepare(request)) {
    case Preparation.Refused refused -> report(refused.problem());
    case Preparation.Prepared prepared -> {
        CallResult result = client.send(
                prepared.call(),
                SendOptions.builder().window(CallWindow.starting(Duration.ofSeconds(30))).build());
        report(result.outcome());
    }
}
```

`CallRequest` holds the `RouteSelection` (model identity, `Delivery`, `ProcessingId`), the `ModelInput`,
the cache intent, an optional `CachePartition`, an optional `notAfter` instant and an optional store choice.
`ModelInput` is sealed: `Generation`, `Embedding`, `Reranking`.

`CallRequest.Builder.storeResponse(boolean)` lets each request choose whether the provider may store the
response; `storeResponse()` reads it back as an `Optional<Boolean>`. When it is not set, the protocol omits its
store field; when set, the value is passed on as given. The library imposes no policy on it and derives it from
neither caching nor deployment settings, so the caller decides per request. Whether a protocol has such a field
is protocol specific; see `ai-openai.md` for the Responses wire field.

### Generation

```java
Generation generation = Generation.builder()
        .instruction(new VersionedText(new InstructionVersion("v1"), "Answer briefly."))
        .versionContext(List.of())
        .media(List.of())
        .shared(List.of())
        .turn(List.of(new NamedValue("question", new JsonString("What is a tide?"))))
        .history(CommittedHistory.empty())
        .format(new AnswerFormat.Text())
        .tools(new ToolOffer.AnswerOnly())
        .search(new SearchRequest.Off())
        .reasoning(new ReasoningRequest(Optional.empty(), SummarySelection.OMIT))
        .maximumOutputTokens(512)
        .build();
```

Every field except `runInstructions` is required; collections may be empty.

| Field | Type | Meaning |
| --- | --- | --- |
| `instruction` | `VersionedText` | Installed instruction (see Instructions). |
| `versionContext` | `List<NamedValue>` | Named JSON values that change only with the instruction version. |
| `media` | `List<InlineMedia>` | Inline content: `MediaType`, bytes, and the SHA-256 digest of the bytes (checked at preparation). The model must register the `MediaKind`. |
| `runInstructions` | `RunInstructions` (optional) | UTF-8 text, nonempty and valid, that holds for one run. |
| `shared` | `List<NamedValue>` | Values shared across the turns of a run. |
| `turn` | `List<NamedValue>` | Values of this call. |
| `history` | `CommittedHistory` | The turns already committed (see Tools and history). |
| `format` | `AnswerFormat` | The wanted answer shape. |
| `tools` | `ToolOffer` | The tools offered. |
| `search` | `SearchRequest` | Hosted search. |
| `reasoning` | `ReasoningRequest(Optional<ReasoningEffort>, SummarySelection)` | Reasoning effort and whether a summary is wanted. |
| `maximumOutputTokens` | `int` | Positive output budget. |

`SummarySelection` is `OMIT` or `REQUEST`. An absent effort is allowed only when the model registers
`mayOmit`; a present effort must be one of the registered efforts.

### Answer formats

`AnswerFormat` is sealed:

| Constant | Meaning | Capability needed |
| --- | --- | --- |
| `Text()` | Free text. | `AnswerKind.TEXT` |
| `JsonObject()` | Any JSON object. | `AnswerKind.JSON_OBJECT` |
| `JsonText(JsonValue schema)` | Text constrained to JSON by a schema the protocol conveys. | `AnswerKind.JSON_TEXT` |
| `JsonSchema(JsonValue schema, Strictness strictness)` | Output enforced against a schema. | `AnswerKind.JSON_SCHEMA` and the `Strictness` |

A JSON answer arrives as `Answer.Text` holding the JSON; the library does not parse it for you.

### Tools and history

Offering tools means supplying a `ToolOffer.Offered(List<FunctionTool>, ToolSelectionMode)` instead of
`ToolOffer.AnswerOnly`. `ToolSelectionMode` is `SINGLE` or `PARALLEL`; the model must register the matching
`ToolCount`.

```java
FunctionTool lookup = FunctionTool.builder()
        .reference(new ToolReference("lookup", contentHash))
        .description("Looks up an item by name.")
        .inputSchema(inputSchema)
        .outputSchema(outputSchema)
        .strictness(Strictness.STRICT)
        .annotations(FunctionTool.Annotations.builder()
                .readOnlyHint(true)
                .openWorldHint(false)
                .build())
        .origin(FunctionTool.Origin.DEPLOYMENT)
        .build();
```

`ToolReference(name, contentHash)` identifies a tool by name and a 32-byte SHA-256 of its definition; the
hash is checked for width only. `FunctionTool.Origin` is `BUNDLED` or `DEPLOYMENT`. Hints (`readOnly`,
`destructive`, `openWorld`, `idempotent`) come from the trusted registration host and are not instructions to
the model. Two offered tools that map to the same provider name, or a tool whose strictness the model does not
register, are refused as `SCHEMA_OR_TOOL_LIMIT`.

A turn that ends in tool calls is continued as follows:

1. `send` returns `CallOutcome.ToolCalls` with one `ToolChoice(ToolReference tool, ProviderCallId call,
   JsonValue arguments)` per call.
2. The application runs the tools and answers each call with a `ToolResult`, in the order of the choices:
   `ToolResult.Output(call, value)` or `ToolResult.ClosedError(call, ToolError)`. Only the producer decides
   which kind a result is; the shape of a value never turns it into an error.
3. `client.commit(HistoryCommitRequest)` records the turn:

```java
HistoryCommit committed = client.commit(HistoryCommitRequest.builder()
        .prior(CommittedHistory.empty())
        .call(prepared.call())
        .result(result)
        .toolResults(List.of(new ToolResult.Output(choice.call(), outputValue)))
        .build());
```

4. A `HistoryCommit.Committed(history)` is passed as `history` of the next `Generation`.

A turn with `Answered(Invalid(TOOL_SELECTION_INVALID))` can be committed only if the reply contains a verified,
ordered group of invocations with at least one rejection. Supply one `ToolResult` per invocation in the original
call order. Each rejected invocation requires a `ToolResult.ClosedError` with its call id. Each accepted
invocation still requires a matching result. Committing the turn leaves the invalid outcome and the original
output observation unchanged. A preview, a structurally invalid group and an uncertain outcome cannot be committed.

`HistoryCommit` is `Committed` or `Refused(PreparationProblem)`. A commit is refused when the result is not
the result of that call, the exchange has no handoff proof, the prior history differs from the one the call
used, or the outcome is neither a candidate answer, `ToolCalls` nor the verified invalid selection described
above (`HISTORY_UNAVAILABLE`). Tool results that do not match the invocations by count, order, tool or call id,
or that accompany a candidate answer, give `CALL_INVALID`. A commit is also refused if the history already holds the maximum
number of turns (`ConstructionBounds.items`) or bytes (`frozenRequestBytes`). A `CommittedHistory` is
issued by the client that committed it and is bound to one model identity; another client or model refuses it
as `HISTORY_UNAVAILABLE`. Committing an answer takes no tool results.

### Saving and restoring committed history

Call `client.saveHistory(history)` with the history returned by `HistoryCommit.Committed`. Store the returned
`Bytes` in application-managed storage. When persisting a committed turn, write the snapshot in the same
transaction. The snapshot carries the ordered replay data and the model identity. Saving throws
`IllegalArgumentException` if the history belongs to another client or the encoded snapshot exceeds
`ConstructionBounds.historySnapshotBytes()`. An empty history can also be saved.

After a restart, read the stored bytes and pass them to `client.restoreHistory(snapshot, authority)`.
Implement `HistoryRecoveryAuthority.verified(Bytes)` to confirm the exact supplied bytes are a genuine
snapshot for the conversation, for example by comparing them with the bytes in its trusted stored turn.
On `HistoryRestoration.Restored(history)`, pass the restored history to the next `Generation` for the saved
model identity. The restored history belongs to the client that restored it. An oversized or undecodable
snapshot, including one with an unsupported version, or an authority that declines or throws a runtime
exception returns `HistoryRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)`.

### Embeddings and reranking

```java
CallRequest embeddings = CallRequest.builder()
        .route(route)
        .cache(CacheIntent.DISABLED)
        .input(new Embedding(List.of("first text", "second text"), Optional.of(256)))
        .build();

CallRequest ranking = CallRequest.builder()
        .route(rankRoute)
        .cache(CacheIntent.DISABLED)
        .input(new Reranking("query text", List.of("first candidate", "second candidate"), 1))
        .build();
```

- `Embedding(List<String> inputs, Optional<Integer> requestedDimension)` needs at least one input. The
  requested dimension must be one the route's `EmbeddingCapability.requestedDimensions` lists; when absent the
  capability's default dimension applies. The answer is `Answer.Vectors`: a list of `EmbeddingVector`
  (`size()`, `at(int)`, finite values) and the common `dimension()`.
- `Reranking(String query, List<String> documents, int resultLimit)` needs at least one document and a
  result limit between 1 and the document count. The answer is `Answer.Ranking`: `RankedDocument(int index,
  BigDecimal score)` entries.
- Neither takes a conversation, tools or search. Both go through `Delivery.SINGLE` (or the route the model
  registers); which providers serve them is in `ai-openai.md`.
- `Reranking` against a local ranking server relies on a `VerifiedDirectRoute.Deployment`, which hands the
  protocol a `RankPool` of the model, route, origin and destination, evidence of the processing mode that
  served a call (`ExchangeEvidence`).

### Hosted search and reasoning evidence

`SearchRequest` is `Off()`, `OnDemand(SearchMode, SearchDomains)` or `Forced(SearchMode, SearchDomains)`. The
mode must be active (`OFFLINE` or `NETWORK`), registered for the model, and, for `Forced`, the model must
register `canForceSearch`. A named domain set must lie inside the registered one.

For a call that asks for hosted search, the call-level `searchExecution()` is empty when search was `Off`;
otherwise it says `EXECUTED` when a verified search action was observed, `NOT_EXECUTED` when the reply was
verified to hold none, and `UNVERIFIED` when neither can be shown (an invalid, incomplete or uncertain call, or
unrecognized or conflicting items). Observed actions are evidence and are not turned into a billed quantity
unless the protocol registers the conversion; see `ai-openai.md` for the Responses adapter.

What the provider reports comes back on the `Observation` of an outcome: `search()` (a list of
`SearchObservation` with identity, `SearchItemStatus`, `SearchCompleteness`, a `SearchAction` and the
`SearchIncompleteReason`s), `answerCitations()` (`AnswerCitation` with an optional `CitationSpan`), `searchExecution()`,
`reasoningSummary()` and `accompanyingText()`.

| Type | Constants |
| --- | --- |
| `SearchRequest` | `Off`, `OnDemand`, `Forced` |
| `SearchExecution` | `EXECUTED`, `NOT_EXECUTED`, `UNVERIFIED` |
| `SearchItemStatus` | `IN_PROGRESS`, `COMPLETED`, `FAILED`, `UNRECOGNIZED` |
| `SearchCompleteness` | `COMPLETE`, `INCOMPLETE`, `CONFLICT` |
| `SearchIncompleteReason` | `ACTION_MISSING`, `ACTION_UNRECOGNIZED`, `FIELDS_MISSING`, `ITEM_CONFLICT` |
| `SearchAction` | `Search(queries, reportedQuery, sources)`, `Open(target)`, `Find(target, pattern)`, `Unknown` |
| `ReportedUrl` | `Absent`, `Null`, `Value(text)` |

Each `SearchAction.Search` exposes `queriesState()`, `reportedQueryState()` and `sourcesState()`. The
`SearchAction.Presence` values `ABSENT`, `NULL` and `VALUE` distinguish missing fields, explicit nulls and
reported values, including empty lists. Each `SearchSource` preserves its type and URL state. Its `title()`,
`content()` and individual `supplements()` entries use `SearchSource.Text` with `Absent`, `Null` and
`Value(text)` variants. Missing supplements have no map entry. A discovery URL alone gives no readable text.

`Observation.answerCitations()` carries annotations on a candidate answer or the accompanying text of an
accepted tool selection. An annotation may include a provider excerpt in `AnswerCitation.citedText()`.
Reported offsets belong to the identified content block. Only a verified span locates a citation in the
accepted text. Tool arguments never supply citation text or positions.

### Preparation refusals

`prepare` returns `Preparation.Prepared(FrozenCall)` or `Preparation.Refused(PreparationProblem)`.
`prepare` refuses `Delivery.BATCH`; batches go through `batches()`.

| `PreparationProblem` | Cause |
| --- | --- |
| `CALL_INVALID` | Unknown model identity or revision, an instruction text that is not the installed one, a media digest that does not match, or an otherwise inconsistent request. |
| `CAPABILITY_UNSUPPORTED` | The route is not registered, or the model does not register the effort, summary, answer kind, strictness, tool count, media kind, search mode or embedding dimension the request asks for. |
| `HISTORY_UNAVAILABLE` | The history is not owned by this client and model. |
| `RETENTION_UNAVAILABLE` | The route does not allow the requested cache use. |
| `SCHEMA_OR_TOOL_LIMIT` | Too many tools, a tool strictness the model does not register, or two tools with one provider name. |
| `TRANSPORT_UNREPRESENTABLE` | The protocol cannot express the request on the route, or physical restrictions of the route forbid it. |
| `REQUEST_TOO_LARGE` | The encoded request exceeds the smallest of `frozenRequestBytes`, the route's `encodedRequestBytes` and any `REQUEST`-in-`BYTES` limit. |

## Sending

`client.send(FrozenCall, SendOptions)` returns a `CallResult` and does not throw for transport or provider
failures; they are outcomes. A `FrozenCall` is single use and belongs to the client that prepared it; a second
send returns `StoppedBeforeHandoff(ADMISSION)`, and a call of another client is refused with
`IllegalArgumentException`.

| `SendOptions.Builder` method | Meaning |
| --- | --- |
| `window(CallWindow)` | Required. The original window of the call (see Call windows). |
| `capacity(SendOptions.Capacity)` | `IMMEDIATE` (default) or `WAIT`. |
| `cancellation(CancellationSignal)` | Cooperative cancellation. Default `CancellationSignal.none()`. |
| `attempt(SendOptions.Attempt)` | Hook that records the attempt durably before the first write; see below. |
| `callValues(CallPolicy<C, F>, C)` | Supplies typed header values for this send or input-token count. Use the policy instance registered on the client. |
| `preview(PreviewOptions)` | Observes released text of a `Delivery.STREAM` call. See Streaming. |
| `searchObserver(SearchObserver)` | Observes search progress of a `Delivery.STREAM` call. See Streaming. |
| `citationDestination(Predicate<ReportedUrl.Value>)` | Decides which citation URLs are kept. Default: none. |

- **Capacity.** `IMMEDIATE` takes a slot of the shared capacity pool or returns
  `StoppedBeforeHandoff(ADMISSION)` at once. `WAIT` waits for a slot within the window; a transport that cannot
  wait stops with `ADMISSION`.
- **Attempt.** `SendOptions.Attempt` exposes the `ExchangeId` and `consume()`, which returns
  `SendOptions.Start`: `ALLOW`, `CLOSED`, `UNAVAILABLE`. It runs before the request is executed, so a host
  can record "sent" durably and refuse a resend. `CLOSED` and `UNAVAILABLE` stop the call before
  handoff with `AUTHORITY`. Without an attempt hook the client generates a random `ExchangeId`.
- **Preview.** `org.libprunus.ai.client.PreviewOptions.builder(PreviewObserver)` takes an optional `PreviewScanner`. The scanner
  opens a `PreviewScan` per call, sees each suffix once with a `PreviewScanBoundary` and answers a
  `PreviewScanResult`: `Release(safeCharacters)` or `Stop`. The observer receives `PreviewObservation`s.
  Preview and search observers run on virtual threads off the response reader, and only for `Delivery.STREAM`.

### Call headers

Declare up to 64 fields in an enum implementing `CallPolicy.Field`. Each constant supplies its header name
and declares `REQUIRED` or `OPTIONAL` presence. The policy writes the per-call value object through
`Sink<F>`, which accepts the constants of that enum. A null value or an omitted field sends no header.
An empty string is present. The policy takes its header field byte limit from the supplied
`ConstructionBounds` and refuses transport-owned names during construction.

Each successful exchange carries the fixed headers. With no offered values, a policy whose fields are all
optional sends just the fixed headers. Missing required values, invalid header values, writer failures and
values offered for an unregistered policy instance stop the exchange with `ADMISSION` before credential use.
Call headers leave the frozen request and its body intact.

```java
record CallContext(String account, @Nullable String requestId) {}

enum CallField implements CallPolicy.Field {
    ACCOUNT("X-Call-Account", CallPolicy.Presence.REQUIRED),
    REQUEST("X-Request-Id", CallPolicy.Presence.OPTIONAL);

    private final String headerName;
    private final CallPolicy.Presence presence;

    CallField(String headerName, CallPolicy.Presence presence) {
        this.headerName = headerName;
        this.presence = presence;
    }

    public String headerName() { return headerName; }
    public CallPolicy.Presence presence() { return presence; }
}

var policy = new CallPolicy<CallContext, CallField>(CallField.class, bounds,
        Header.builder(bounds).name("X-Client-Tag").value("gateway").build()) {
    @Override
    protected void write(CallContext context, Sink<CallField> sink) {
        sink.put(CallField.ACCOUNT, context.account());
        sink.put(CallField.REQUEST, context.requestId());
    }
};
ModelClient client = clientBuilder.callPolicy(policy).build();
var prepared = (Preparation.Prepared) client.prepare(request);
var context = new CallContext(account, requestId);
CallResult result = client.send(prepared.call(),
        SendOptions.builder().window(sendWindow).callValues(policy, context).build());
InputTokenCountResult count = client.countInputTokens(prepared.call(),
        SendOptions.builder().window(countWindow).callValues(policy, context).build());
```

A client without a policy uses the ordinary send options.

```java
ModelClient client = clientBuilder.build();
var prepared = (Preparation.Prepared) client.prepare(request);
CallResult result = client.send(prepared.call(), SendOptions.builder().window(window).build());
```

### Streaming

The same `Generation` can be sent with `Delivery.SINGLE` or `Delivery.STREAM` when the protocol registers both
routes. A `STREAM` call returns one `CallResult` like any other; the preview and search observers are side
channels and the result never depends on them.

- **Preview is only verified, continuous text.** The protocol hands the scanner text increments only while the
  event sequence is unbroken and every increment belongs to the answer text. The first break (a gap or
  reordering, an unexpected item, unknown data) stops the preview for the rest of the exchange: the scanner's
  unreleased tail is discarded, not released at the end, a later clean increment does not restart it, and the
  observer sees `PreviewObservation.Interrupted`. An observer that leaves, a scanner that answers `Stop` or an
  exceeded observation limit likewise close only that observer.
- **The terminal still settles.** Breaking or stopping the preview does not stop the read. When the same
  response delivers a consistent terminal event and the stream ends with a verified end, the outcome is the
  normal one. Preview text is never the answer; the answer comes from the terminal response.
- **Search observer.** Each completed hosted-search item is delivered once as a `SearchObservation`, in
  arrival order, with the size in bytes of the record it came from. It runs independently of the preview, and
  items already received are still delivered when the call ends `Uncertain`.
- **A broken or cancelled stream is `Uncertain`.** Cancellation after the request may have been written, an
  elapsed window, a missing or conflicting terminal event or a connection that ends before the end is verified
  all give `CallOutcome.Uncertain`: no candidate, no tool choices, nothing to commit, and the call-level
  `searchExecution()` is `UNVERIFIED`. The `Observation` keeps the search actions that were independently
  verified before the stream broke and the transport evidence; it does not report a trusted completion. Nothing
  is resumed or resent.
- **Refusals arrive as JSON.** A non-success reply to a `STREAM` request is read as one JSON error object and
  classified as `Refused`, `TurnedAway` or `Uncertain` by the protocol; the stream format is not assumed.

| Type | Constants |
| --- | --- |
| `SendOptions.Capacity` | `IMMEDIATE`, `WAIT` |
| `SendOptions.Start` | `ALLOW`, `CLOSED`, `UNAVAILABLE` |
| `PreviewObservation` | `Released(sequence, text)`, `ScanStopped`, `Interrupted`, `Ended` |
| `PreviewScanResult` | `Release(safeCharacters)`, `Stop` |
| `PreviewScanBoundary` | `INCREMENT`, `END` |

### Outcomes

`CallResult` holds the `exchange()` identity, the `outcome()`, the `handoff()` evidence and a
`lateFirstWrite()` stage (see Handoff evidence). `CallOutcome` is sealed and closed:

| Outcome | Meaning | What it is safe to do |
| --- | --- | --- |
| `Answered(ExecutedAnswer, Observation)` | The provider answered; the answer may still be a refusal or invalid. | Use the answer when it is a `Candidate`. |
| `ToolCalls(List<ToolChoice>, Observation)` | The model chose tools. | Run them and commit. |
| `Refused(RefusalReason, Observation)` | The provider confirmed it refused the request. | Do not resend unchanged. |
| `TurnedAway(RetryAfter, Observation)` | The provider asked to retry later; nothing was executed. | Resend after the delay. |
| `Uncertain(Observation)` | The request may or may not have been executed. | Do not resend without your own proof; see `lateFirstWrite()` and handoff. |
| `Redirected(RedirectResponse)` | The provider answered with a 3xx; nothing was followed. | Decide yourself; the response carries status, headers, body and evidence. |
| `NotStarted` | The window or `notAfter` had closed before the call began. | Resend with a new window. |
| `StoppedBeforeHandoff(HandoffStopReason)` | The client stopped before the first byte could be handed off. | Nothing was sent; resend when the cause is gone. |

`ExecutedAnswer` is `Candidate(Answer)`, `Refusal(ExecutedRefusal)` or `Invalid(OutputProblem)`. `Answer` is
`Text(String)`, `Vectors` or `Ranking`.

| Type | Constants |
| --- | --- |
| `ExecutedRefusal` | `PROVIDER_REFUSAL` |
| `OutputProblem` | `INCOMPLETE`, `OUTPUT_INVALID`, `TOOL_SELECTION_INVALID` |
| `RefusalReason` | `AUTHENTICATION`, `PERMISSION`, `SPEND_LIMIT`, `BILLING`, `CONFLICT`, `TOO_LARGE`, `MODEL_OR_RESOURCE_UNAVAILABLE`, `INVALID_REQUEST`, `OTHER_CONFIRMED` |
| `HandoffStopReason` | `CREDENTIALS`, `CANCELLED`, `AUTHORITY`, `COOLDOWN`, `ADMISSION`, `CLIENT_CLOSED`, `FINANCIAL_ADMISSION`, `HANDOFF_PROOF_REGISTRATION_REFUSED`, `HANDOFF_PROOF_REGISTRATION_UNAVAILABLE`, `BATCH_ATTEMPT_CONSUMPTION_CLOSED`, `BATCH_ATTEMPT_CONSUMPTION_UNAVAILABLE` |
| `RetryAfter` | `Valid(Duration)`, `Missing`, `Invalid`, `TooLarge(RetryDelayOriginal)` |
| `RetryAfterKind` | `VALID`, `MISSING`, `INVALID`, `TOO_LARGE` |

```java
static String render(CallOutcome outcome) {
    return switch (outcome) {
        case CallOutcome.Answered answered -> switch (answered.answer()) {
            case ExecutedAnswer.Candidate candidate ->
                    candidate.value() instanceof Answer.Text text ? text.text() : "non-text answer";
            case ExecutedAnswer.Refusal refusal -> "provider refusal";
            case ExecutedAnswer.Invalid invalid -> "invalid output: " + invalid.problem();
        };
        case CallOutcome.ToolCalls calls -> calls.choices().size() + " tool calls";
        case CallOutcome.Refused refused -> "refused: " + refused.reason();
        case CallOutcome.TurnedAway turnedAway -> "retry later: " + turnedAway.delay();
        case CallOutcome.Uncertain uncertain -> "uncertain";
        case CallOutcome.Redirected redirected -> "redirected";
        case CallOutcome.NotStarted notStarted -> "not started";
        case CallOutcome.StoppedBeforeHandoff stopped -> "stopped: " + stopped.reason();
    };
}
```

### Observation

Every outcome except `Redirected`, `NotStarted` and `StoppedBeforeHandoff` carries an `Observation`:

| Accessor | Content |
| --- | --- |
| `response()` | `Optional<ResponseIdentity>`: the `ProviderResponseId` and the `ModelIdentity` that answered. |
| `processing()` | `ObservedProcessing`: `Verified(ProcessingId actual, ProcessingEvidenceBasis)` or `Unverified`. |
| `usage()` | The `NormalizedUsage` (see Usage). |
| `transport()` | `TransportEvidence`: optional HTTP status, optional provider code, a set of `ObservationProblem`s and an optional `RetryAfterKind`. |
| `search()`, `answerCitations()`, `searchExecution()` | Hosted search evidence. |
| `reasoningSummary()`, `accompanyingText()` | Optional text the provider reported besides the answer. |

| Type | Constants |
| --- | --- |
| `ProcessingEvidenceBasis` | `TRUSTED_RESPONSE`, `VERIFIED_ROUTE_GUARANTEE` |
| `ObservationProblem` | `RESPONSE_INVALID`, `IDENTITY_MISMATCH`, `TERMINAL_MISSING`, `TERMINAL_CONFLICT`, `ORDER_INVALID`, `RECEIVE_LIMIT`, `OBSERVATION_LIMIT`, `BODY_IDLE`, `START_UNPROVEN`, `TRANSPORT_UNKNOWN` |

### Handoff evidence

`CallResult.handoff()` says whether the client can prove the request reached the provider: `HandoffEvidence`
is `Unproven` or `Proven(ExchangeId, HandoffBasis, Instant observedAt)`; `HandoffBasis` is
`VERIFIED_FIRST_WRITE` (the host's `FirstWriteObservation` saw the first byte written) or `TRUSTED_RESPONSE`
(a trusted response proved it). Only a proven handoff allows `commit`.

When a call ends `Uncertain` or on a timeout, `lateFirstWrite()` completes later with an
`Optional<FirstWriteFact>` (exchange, destination, observation time) if the host's observation saw a first write
after the outcome was fixed. `FirstWriteObservation.watchFirstWrite(ExchangeId, FirstWriteObserver)` returns an
`Optional<FirstWriteWatch>`; the observer's `written(FirstWriteFact)` fires once.

### Restoring decoding

Save the original `RouteSelection` supplied when building the request. Read the `EffectiveShape`, tools and
history from `FrozenCall.decoding()`. `client.restoreDecoding(DecodingRestoreRequest)` rebuilds the `PreparedDecoding`
from the saved route selection, shape, `DecodingBindings` of tools and history, and `OriginalDecodingEvidence`. The
result is `DecodingRestoration.Restored(PreparedDecoding)` or `Refused(PreparationProblem)`. `EffectiveShape`
is `Generation(format, tools)`, `Embedding(inputCount, dimension)` or `Reranking(inputCount, limit)`.
Supply evidence from the protocol that handled the original exchange. If the selected protocol has no
reader for that evidence or reports it unavailable, restoration returns
`DecodingRestoration.Refused(PreparationProblem.HISTORY_UNAVAILABLE)`.

### Counting input tokens

To inspect the request before recording a count attempt, call `client.prepareInputTokenCount(FrozenCall)`.
The client prepares the adapter's bounded count request once per frozen call. This local step allocates no
exchange, reads no credentials, reserves no capacity and leaves generation available. A call frozen by another
client raises `IllegalArgumentException` for preparation, counting or sending.

- `InputTokenCountPreparation.Prepared` exposes `method()`, `path()`, `headers()` and `body()` for verifying the
  intended request. The immutable list of `InputTokenCountPreparation.Field` preserves public header order,
  spelling and repeated fields through `name()` and `value()`. Authentication and transport-added fields are
  excluded. Treat these fields and the immutable `Bytes` body as sensitive and keep them out of logs.
- `InputTokenCountPreparation.Refused` exposes `problem()`. An unavailable count supplies no token estimate.

Call `client.countInputTokens(FrozenCall, SendOptions)` with the original frozen call. It uses the same
preparation, performing it lazily if needed. A missing capability yields `Unsupported`. Other local preparation
failures yield `StoppedBeforeHandoff(ADMISSION)`. Neither consumes an attempt or sends a request.

- **One exchange per count.** Record each provider count separately. The registered adapter projects the
  same model and ordered count inputs from the frozen generation onto its count endpoint. Its body can differ
  from the generation body. Generation bytes, output limit, streaming and tier stay unchanged. Each count has
  its own `ExchangeId` (from `SendOptions.attempt()` when given), window, cancellation and capacity slot.
  It is sent once with a fresh JSON reader, without retries, redirects to another hop or polling.
- **The frozen call is not claimed.** Counting does not consume the single use of the `FrozenCall`. The call can
  still be sent once afterwards, and it can be counted again; each count is another exchange.
- **Admission.** The attempt is admitted under `AdmissionOperation.INPUT_TOKEN_COUNT`. Window, `notAfter`,
  cancellation, client shutdown, `SendOptions.Capacity` and `SendOptions.Attempt` apply as for `send`. The
  attempt hook is consumed at transport submission. The count opens no preview, hosted-search or citation
  observation.
- **Count evidence.** The result carries no history, generation usage or cost.

Counting is opt-in. Preparation, generation, batch operations and decoding restoration make no implicit
count request. Preparation still enforces the encoded request budget. The caller decides how to use a count
with its registered limits. Responses routes document
their request and reply contract in [Counting input tokens in the OpenAI adapter](ai-openai.md#counting-input-tokens).

`InputTokenCountResult` accessors: `exchange()`, `destination()`, `path()` (the count path, absent when the
exchange never bound a count operation), `outcome()`, `handoff()` (`HandoffEvidence`), `evidence()`
(`TransportEvidence`) and `lateFirstWrite()` (`CompletionStage<Optional<FirstWriteFact>>`). All describe the one
count exchange.

`InputTokenCountOutcome` is closed:

| Variant | Issued when |
| --- | --- |
| `Counted(JsonNumber inputTokens)` | The adapter proved an integer count in a complete reply. The original numeral is kept as a `JsonNumber`; no range or sign gate is applied. |
| `Refused(RefusalReason reason)` | The adapter proved the provider refused the count (the OpenAI adapter issues only `INVALID_REQUEST`; see `ai-openai.md`). |
| `TurnedAway(RetryAfter delay)` | The adapter proved a temporary turn-away. The OpenAI adapter does not issue it. |
| `Uncertain` | The exchange or reply could not be proved. A timeout or interruption with no settled result gives `ObservationProblem.TRANSPORT_UNKNOWN` and no status. An incomplete or out-of-limit reception keeps any verified status and receive problems. A qualifying late first write can still arrive through `lateFirstWrite()`. |
| `Redirected(RedirectResponse response)` | The transport returned a qualifying redirect. |
| `NotStarted` | The window or `notAfter` had already run out before the exchange began. |
| `StoppedBeforeHandoff(HandoffStopReason reason)` | The count was stopped before hand-off: client closed, cancelled, admission (no capacity slot or no usable route), `CREDENTIALS` (raised by the HTTP transport), or `AUTHORITY` when the attempt hook answered `CLOSED` or `UNAVAILABLE`. |
| `Unsupported` | The route's projection has no count operation. The result has no path or proven hand-off and `lateFirstWrite()` completes empty. The library consumes no attempt and reserves and sends nothing. HTTP errors on a count-capable route produce exchange outcomes. |

`Counted`, `Refused`, `TurnedAway` and `Uncertain` form the nested sealed `InputTokenCountOutcome.Reply`, the
only outcomes an adapter may decide from a verified original reception.

The adapter SPI `InputTokenCounting` (package `org.libprunus.ai.protocol`, `@NotApi`) defines
`projectCount(SingleCallProjection.Encoding.Encoded generation)`. It returns a bounded
`SingleCallProjection.Encoding` for the registered count operation. The adapter documents which generation
fields it excludes. `openCountReader(ReceptionLimits)` returns a `Reader` whose `finish` is called only for a normally
completed, verified original reception and returns `Decoded(Reply outcome, Optional<String> providerCode,
Set<ObservationProblem> problems)`. The sender merges the code and problems into the exchange's
`TransportEvidence`; every other transport result is issued by the sender itself.

## Call windows, deadlines and cancellation

A `CallWindow` bounds one call or batch operation.

| Factory | Meaning |
| --- | --- |
| `CallWindow.starting(Duration total)` | Counts down `total` from now on the monotonic clock. Negative is refused. |
| `CallWindow.following(Supplier<CallWindow.Remaining>)` | Follows a window kept elsewhere, such as a run budget. |

`CallWindow.Remaining` (`builder().total(Duration).start(Duration).build()`) has the time left in total and,
optionally, the time left in which the call may still start. A call whose total is not positive or whose start
allowance is not positive is `NotStarted`; a call still in flight when the total elapses ends `Uncertain`.

`CallRequest.Builder.notAfter(Instant)` is an absolute deadline on the wall clock: a call sent at or after that instant
is `NotStarted`.

`CancellationSource.create()` makes a source; `source.signal()` is the `CancellationSignal` to pass in
`SendOptions` or `BatchOptions`, and `source.cancel()` fires it. A cancelled call that has not been handed off is
`StoppedBeforeHandoff(CANCELLED)`. `CancellationSignal.onCancel(Runnable)` returns a
`CancellationRegistration` to close when the action is no longer needed; the number of live registrations is
bounded by `cancellationRegistrations`.

## Prompt caching

Caching is explicit in three places: what the model may do, what the endpoint scopes it to, and what the
request asks for.

- **Registration.** A `CacheProfile` (built with `domain`, `mechanism`, `allowedUses`, `boundaries`,
  `reuseControls`, `clearControls`) states how caching works on a processing mode; a
  `RouteCacheRestrictions(allowedUses, profiles)` restricts it per route. A request whose cache use is not in
  `allowedUses` is refused as `RETENTION_UNAVAILABLE`.
- **Request.** `CacheIntent` is `REUSE` or `DISABLED`. `REUSE` requires a `CachePartition` on the
  `CallRequest`; the partition is an opaque, nonempty byte string (`CachePartition.of(Bytes)`, at most
  `partitionBytes`) that scopes reuse to one tenant or workload.
- **Keys.** For a `REUSE` generation, the client derives a scoped route key only when the builder has a
  `scopedDigest` for the endpoint's `CacheDomain`. The digest is a keyed function you supply, so cache keys
  cannot be forged or compared across domains and partitions. Without it no key is derived.

```java
CallRequest cached = CallRequest.builder()
        .route(route)
        .cache(CacheIntent.REUSE)
        .partition(CachePartition.of(Bytes.copyOf(partitionLabel.getBytes(StandardCharsets.UTF_8))))
        .input(generation)
        .build();
```

| Type | Constants |
| --- | --- |
| `CacheIntent` | `REUSE`, `DISABLED` |
| `CacheUse` | `REUSE`, `DISABLED` |
| `CacheMechanism` | `DISABLED_EXPLICIT`, `AUTOMATIC`, `EXPLICIT`, `SLOT_AFFINITY` |
| `CacheBoundary` | `VERSION`, `BASE`, `PRIOR_HISTORY`, `CURRENT_HISTORY` |
| `CacheReuseControl` | `AUTOMATIC`, `OPTIMIZATION_KEY`, `EXPLICIT_MARKER`, `SLOT_AFFINITY` |
| `CacheClearControl` | `DISABLE_EXPLICIT`, `VERIFIED_ERASURE`, `CLEAR_KV` |
| `CacheIsolation` | `SHARED`, `VERIFIED_PRIVATE` |

Cache hits and writes appear in the usage dimensions `CACHE_READ` and `CACHE_WRITE` and are priced by the
registered `PricingTerms`.

## Usage and cost

### Usage

`Observation.usage()` is a `NormalizedUsage`: the counts the provider reported, mapped to closed dimensions.

- `quantity(Dimension)` returns the original `Quantity`: `Reported(long value, QuantitySource)`,
  `Unreported` (no trusted count) or `NotApplicable`.
- `derivedQuantity(Dimension)` returns an `Optional<Quantity.Reported>` the normalizer derived, always with
  source `DERIVED`; derived counts never overwrite original ones.
- `writeTierShape()` says how cache writes were reported, and `checks()` lists the `UsageCheck(UsageIssue,
  Set<Dimension>)` problems found while normalizing. A usage with checks is still returned; decide what to do
  with it.

| Type | Constants |
| --- | --- |
| `Dimension` | `TOTAL_INPUT`, `ORDINARY_INPUT`, `CACHE_READ`, `CACHE_WRITE`, `CACHE_WRITE_FIVE_MINUTES`, `CACHE_WRITE_ONE_HOUR`, `OUTPUT`, `REASONING`, `SEARCH`, `SEARCH_BLOCKS`, `SEARCH_CONTENT_TOKENS` |
| `QuantitySource` | `PROVIDER_FIELD`, `VERIFIED_ZERO`, `DERIVED` |
| `Quantity` | `Reported`, `Unreported`, `NotApplicable` |
| `WriteTierShape` | `ABSENT`, `PARTIAL`, `COMPLETE`, `CONFLICT`, `INVALID_CONTAINER`, `NOT_APPLICABLE` |
| `UsageIssue` | `COUNT_INVALID`, `DERIVED_COUNT_OUT_OF_RANGE`, `WRITE_CONTAINER_INVALID`, `USAGE_PARTITION_CONFLICT` |

`UsageNormalizer` is the builder a protocol adapter uses to turn provider fields into a `NormalizedUsage`
(`number(Dimension, CharSequence)`, `nullCount`, `verifiedZero`, `notApplicable`, plus `UsageNormalizer.InputPartition`:
`TOTAL_INCLUDES_DISJOINT_CACHE`, `ORDINARY_EXCLUDES_DISJOINT_CACHE`, `UNVERIFIED`, and
`UsageNormalizer.WriteContainer`: `ABSENT`, `OBJECT`, `NULL`, `NON_OBJECT`, `NOT_APPLICABLE`). Applications read
usage; they rarely build it.

`MeteringGroup` sums many observations that share the facts needed to price them together: an
`ObservationCount`, a list of `MeteredTotal(Dimension, BigInteger exactSum, QuantityCoverage, QuantitySource)`,
the not-applicable dimensions, a write tier shape and checks. `QuantityCoverage(reported, MissingQuantities)`
counts original observations with and without a count, so a sum never hides a gap.

### Cost

Cost is computed exactly, in `BigDecimal`, from a pinned `PriceVersion`; nothing is estimated silently.

```java
CostInput input = CostInput.builder()
        .pricing(new PriceBasis.Pinned(priceVersion))
        .match(PriceMatch.builder()
                .model(new ModelKey("example-model"))
                .revision(new ModelRevision("r1"))
                .operation(Operation.GENERATE)
                .processing(new ProcessingId("standard"))
                .region("region-a")
                .rule(new MeteringRuleId("standard-rule"))
                .build())
        .metering(new Metering.Call(observation.usage()))
        .profileVerified(true)
        .build();

CostResult cost = Cost.calculate(input);
```

| Type | Role |
| --- | --- |
| `PriceVersion` | `identity(PriceIdentity(CatalogId, PriceVersionId))`, optional `currency(Currency)`, `schedules(List<PriceSchedule>)`. At most one schedule per full `PriceMatch`. |
| `PriceSchedule` | A `match`, optional `ContextRule`, `independent` `PricingTerms` and per-`ContextBand` terms. |
| `PricingTerms` | `rates(List<Rate>)`, `writes(WriteAccounting)`, `reasoning(Overlap)`, `searchContent(Overlap)`, `search(List<SearchCharge>)`, `contentCharge(SearchContentCharge)`. `SearchContentCharge` is `Free`, `Fixed(QuantitySelection blocks, Optional<UnitRate> perBlock)` over `SEARCH` or `SEARCH_BLOCKS`, or `Metered(QuantitySelection tokens, Optional<UnitRate> perToken)` over `SEARCH_CONTENT_TOKENS`; it is a separate charge, so `searchContent(Overlap.INCLUDED)` refuses it. |
| `Rate` | `(QuantitySelection quantity, Optional<UnitRate> price, RateMode mode)`; `UnitRate(BigDecimal amount, RateUnit unit)`. |
| `ContextRule` | `(QuantitySelection, List<ContextThreshold(ContextBand, BigInteger maximumInclusive)>, MissingContextBand)`; thresholds strictly increase. |
| `Metering` | `Call(NormalizedUsage)` or `Group(MeteringGroup, ContextSelection)`. |
| `CostInput` | Pricing basis, match, metering, and whether the processing profile was verified. |

`Cost.calculate(CostInput)` returns a `CostResult` with itemized charges in `components()`, an optional
`currency()`, an optional `subtotal()` and a set of `issues()`. Each component identifies the dimension,
its optional quantity and amount, and any issues. Check `issues()` before using `subtotal()`.
When issues are present, the subtotal may be absent or partial.

| Type | Constants |
| --- | --- |
| `CostIssue` | `VERSION_MISSING`, `CURRENCY_MISSING`, `RATE_MISSING`, `QUANTITY_MISSING`, `PROFILE_UNVERIFIED`, `JOINT_QUANTITY_CONFLICT` |
| `PriceBasis` | `Pinned(PriceVersion)`, `Missing` |
| `RateUnit` | `ONE`, `THOUSAND`, `MILLION` (price per 1, 1,000 or 1,000,000 units) |
| `RateMode` | `INDEPENDENT`, `INCLUDED` |
| `WriteAccounting` | `REPLACES_ORDINARY`, `ADDED_TO_ORDINARY` |
| `Overlap` | `INCLUDED`, `SEPARATE` |
| `ContextSelection` | `Selected(ContextBand)`, `Fallback(ContextBand)`, `NoPricedBand` |
| `MissingContextBand` | `Unpriced`, `Fixed(ContextBand)` |

## Admission and limits

Limits apply in layers, each refusing with its own closed result:

1. **Construction bounds** (`ConstructionBounds`): `IllegalArgumentException` when a value is supplied.
2. **Capability and request-size limits** at `prepare`: `PreparationProblem` (see Preparation refusals).
3. **Send capacity**: the shared `SendCapacityPool` of `maximumConcurrentExchanges` slots. `SendOptions.Capacity`
   chooses to fail at once or wait. A lost race ends `StoppedBeforeHandoff(ADMISSION)`.
4. **Large response permits**: `LargeResponsePermits` (see above).
5. **Reception limits** (`ReceptionLimits`): a response that exceeds a limit ends with an
   `ObservationProblem` such as `RECEIVE_LIMIT` or `OBSERVATION_LIMIT` in the transport evidence, and the call
   is `Uncertain` when the answer cannot be trusted.

The admission and slot types below support hosts that run an exclusive local inference server. Configure an
endpoint's slots with `ModelClient.Builder.slotRegistration(EndpointId, SlotRegistration)`. Exclusive
registrations also need `ModelClient.Builder.slotCoordinator(SlotCoordinator)`.

- `CallAdmission.acquire(AdmissionRequest, CallWindow, CancellationSignal)` returns an `AdmissionDecision`:
  `Granted(CallReservation)` or `Denied`. `HostCallAdmission.create(SendCapacityPool)` is the host
  implementation: it denies a cancelled call or one outside its window, then takes a slot. A `CallReservation`
  is closed to give the slot back, or `finish(ReservationOutcome)`ed once the outcome is known.
- `AdmissionRequest` names an `AdmissionOperation`, the destination, the model, and optionally the batch
  stage, slot and `notAfter`.
- A `SlotRegistration` holds `Set<SlotCandidate>` and per-`PhysicalSlot` `ExclusiveLimit`s (hard task bound,
  maximum predicted tokens, server task limit, evidence; the hard bound must cover the server limit). A
  `SlotTopology`, built with `SlotTopology.builder()` from a registration, a `SlotMode` and candidates, selects
  the candidates in that mode.
- `LocalSlotAuthority.create(registration, verifiedEmptySlots)` is an in-process `SlotAuthority`.
  `SlotCoordinator.create(authority)` adds validation and the release and recovery operations. A local timeout
  never releases a held slot; the trusted host supplies the release or recovery basis.

| Type | Constants |
| --- | --- |
| `AdmissionDecision` | `Granted`, `Denied` |
| `AdmissionOperation` | `SINGLE`, `INPUT_TOKEN_COUNT`, `UPLOAD`, `FILE_CREATION`, `INLINE_CREATION`, `LOOKUP`, `STATUS`, `RETRIEVAL`, `CLEANUP`, `SLOT_CHECK` |
| `ReservationOutcome` | `NOT_HANDED_OFF`, `FINISHED`, `UNKNOWN` |
| `SlotMode` | `AFFINITY`, `EXCLUSIVE` |
| `SlotHolding` | `Held`, `Busy`, `Unavailable` |
| `SlotReading` | `Held`, `Empty`, `Unavailable` |
| `SlotProbeResult` | `Conclusive`, `Unavailable`, `Inconclusive` |
| `SlotReleaseBasis` | `NOT_HANDED_OFF`, `VERIFIED_FINISH`, `VERIFIED_NEW_GENERATION` |
| `SlotReleaseResult` | `RELEASED`, `ALREADY_RELEASED`, `REFUSED`, `UNAVAILABLE` |
| `PermitResult` | `Acquired`, `WindowClosed`, `Cancelled` |

## Batches

A batch submits many generations as one remote job and reads the results later. It is enabled by registering
both authorities on the builder, and a model must register a `Delivery.BATCH` route with `BatchLimits`.
`client.batches()` returns the `BatchClient`, or refuses with `IllegalArgumentException` when the authorities
are missing.

The host-owned authorities make every step durable and resumable:

| Authority | Method | Contract |
| --- | --- | --- |
| `BatchAttemptAuthority` | `consume(BatchAttempt)` | Records the attempt before the first write. Returns `BatchAttemptClaim`. |
| | `read(OriginalBatchStage)` | Reads back the attempt: `Reading.Sent(BatchAttempt)`, `NotHandedOff(Optional<BatchAttempt>)` or `Unavailable`. |
| | `consumeDeletion(BatchObject, ExchangeId)` | Optional deletion handoff, default none. |
| `BatchReadAuthority` | `recordAccepted(BatchAcceptance)`, `accepted(BatchAcceptance)` | Records and reads the acceptance of a batch: `BatchAcceptanceReading` (`Recorded(AcceptanceTiming)` or `Unavailable`). |
| | `start(BatchRead)` | Fences a retrieval read. Returns `BatchReadStart`. |
| `BatchRecoveryAuthority` | `verified(Bytes snapshot, BatchRecoveryPurpose)` | Confirms a saved snapshot is genuine before `restore` uses it. |
| | `verifiedImmutable(ProtocolId, AdapterIdentity, BatchObject)` | Confirms the object is immutable for the saved protocol and adapter. Defaults to `false`. After verifying the snapshot, `restore` calls this for an `ObjectLocator.Immutable` object in an upload, retrieval or cleanup snapshot. |

### Manifest and submission

```java
BatchPreparation preparation = BatchPreparation.builder()
        .id(new BatchId("batch-1"))
        .stage(new BatchStageId("upload-1"))
        .members(List.of(new BatchInput(new CustomId("member-1"), request)))
        .build();

BatchClient batches = client.batches();
BatchOptions options = BatchOptions.builder()
        .window(CallWindow.starting(Duration.ofSeconds(60)))
        .build();

if (batches.prepare(preparation) instanceof BatchPreparing.Prepared prepared
        && prepared.stage() instanceof FrozenBatchStage.Upload upload) {
    BatchWriteResult written = batches.upload(upload, options);
    // written.outcome() is a BatchSubmission; written.handoff() is the handoff evidence
}
```

- A `BatchInput(CustomId, CallRequest)` is one member; each request's route must use `Delivery.BATCH` and the
  model of the batch. `BatchPreparation` names the `BatchId`, the `BatchStageId` and the members.
- `prepare` returns `BatchPreparing.Prepared(FrozenBatchStage)` or `Refused(BatchPreparationProblem)`.
  The frozen stage provides `original()` for lookup and `manifest()` for the batch id, digest, and ordered
  `BatchMember(CustomId, ordinal)` entries.
- `upload(FrozenBatchStage.Upload, options)` writes the input file. On `BatchSubmission.Accepted(object)` the
  object is a `BatchAcceptedObject.File(UploadedFile)`.
- `fileCreation(UploadedFile, FileCreationStage(BatchStageId, Optional<Instant> earliestMemberStart))` and
  `prepareCreation(...)` freeze the creation stage; `createFile(FrozenBatchStage.FileCreation, options)`
  creates the remote batch. Accepted, the object is `BatchAcceptedObject.Container(AcceptedBatch)`.
- An `AcceptedBatch` has the `RemoteBatchId`, the original stage, the manifest and the `AcceptanceTiming`
  (`acceptedAt`, `resultDeadline`).
- `BatchOptions` takes a required `window` and an optional `cancellation`.
  Use `callValues(policy, values)` to supply values for the
  registered [call policy](#call-headers). Fixed and per-call headers apply to each batch exchange,
  including upload, creation, lookup, status, retrieval and cleanup. Batch member lines are unchanged.

A write is one of seven `BatchSubmission` results; a lost or ambiguous write is `Uncertain` and is settled with
`lookup`.

| Type | Constants |
| --- | --- |
| `BatchSubmission` | `Accepted`, `Refused(CallOutcome.Refused)`, `TurnedAway(CallOutcome.TurnedAway)`, `NotStarted`, `StoppedBeforeHandoff(HandoffStopReason)`, `Uncertain(TransportEvidence)`, `Redirected` |
| `BatchAcceptedObject` | `File`, `Container` |
| `BatchPreparing` | `Prepared`, `Refused` |
| `BatchPreparationProblem` | `MEMBER_INVALID`, `DUPLICATE_MEMBER`, `LIMIT_EXCEEDED`, `BINDING_MISMATCH`, `CAPABILITY_UNSUPPORTED` |
| `BatchStageKind` | `UPLOAD`, `FILE_CREATION` |
| `BatchAttemptClaim` | `CONSUMED`, `CLOSED`, `UNAVAILABLE` |
| `BatchAttemptAuthority.Reading` | `Sent`, `NotHandedOff`, `Unavailable` |
| `BatchAcceptanceReading` | `Recorded`, `Unavailable` |

### Lookup, status and retrieval

- `lookup(OriginalBatchStage, options)` finds out what became of a stage whose outcome is unknown. The result
  is a `BatchLookup`: `Found(BatchAcceptedObject)`, `NotHandedOff`, `Uncertain` or `Redirected`.
- `status(AcceptedBatch, options)` returns a `BatchStatus`: `Pending`, `Ready(List<BatchObject>)`,
  `Failed(TransportEvidence)`, `Unavailable` or `Redirected`. A `BatchObject` has a `BatchObjectKind`, a
  provider id and an `ObjectLocator` (`Versioned(ObjectVersion)` or `Immutable`).
- `retrieve(BatchRead, options)` reads results in pages. A `BatchRead` is built with the `batch`, the result
  `object`, a `ReadCheckpoint` (`ReadCheckpoint.beginning(object)` to start), a `ReadReservation` (attempt,
  permit and fence identifiers and a `RetrievalLimit(bytes, records)`) and the `resultDeadline`.

```java
BatchRead read = BatchRead.builder()
        .batch(accepted)
        .object(resultObject)
        .checkpoint(ReadCheckpoint.beginning(resultObject))
        .reserved(ReadReservation.builder()
                .attempt(new ReadAttemptId("attempt-1"))
                .permit(new ReadPermitId("permit-1"))
                .fence(new ReadFenceId("fence-1"))
                .limit(new RetrievalLimit(1_048_576L, 100))
                .build())
        .resultDeadline(accepted.timing().resultDeadline())
        .build();

BatchRetrieval page = batches.retrieve(read, options);
```

A `RetrievalPage` carries the `members()` (`BatchMemberResult(CustomId, CallOutcome)`), the next `checkpoint()`,
the `used()` `RetrievalUsage`, the `conflicts()` (members whose result appeared twice with different content) and
`lateMembers()` (a member read at or after the result deadline; reading stops there). Resume a partial read by building the next
`BatchRead` from the returned checkpoint. A member result is an ordinary `CallOutcome`, interpreted as for a
single call. `client.batchDecoding(manifest, member)` returns an `Optional<PreparedDecoding>` for a member, empty when the
manifest records no decoding for it.

| Type | Constants |
| --- | --- |
| `BatchLookup` | `Found`, `NotHandedOff`, `Uncertain`, `Redirected` |
| `BatchStatus` | `Pending`, `Ready`, `Failed`, `Unavailable`, `Redirected` |
| `BatchObjectKind` | `INPUT`, `RESULT`, `ERROR`, `CONTAINER` |
| `ObjectLocator` | `Versioned`, `Immutable` |
| `BatchRetrieval` | `Page`, `Ended`, `BudgetExhausted`, `Interrupted(page, evidence)`, `Unavailable`, `Redirected` |
| `BatchReadStart` | `STARTED`, `CLOSED`, `INDETERMINATE` |

### Cleanup

`clean(BatchObject, options)` deletes a remote object, returning a `BatchCleanup`: `State.VERIFIED` (deletion
confirmed), `State.PENDING`, `State.UNAVAILABLE`, or `Redirected(RedirectResponse)`. Clean the uploaded input
file (`UploadedFile.cleanupTarget()`) and the result objects after reading.

### Saving and restoring

Each long-lived step can be saved as bytes and resumed in another process:
`saveLookup(FrozenBatchStage)`, `saveUpload(UploadedFile)`, `saveAccepted(AcceptedBatch)`, `saveRead(BatchRead)`
and `saveCleanup(BatchObject)`. `restore(Bytes snapshot, BatchRecoveryAuthority)` returns a `BatchRestoration`:
`Lookup(OriginalBatchStage)`, `Upload(UploadedFile)`, `Accepted(AcceptedBatch)`, `Read(BatchRead)`,
`Cleanup(BatchObject)` or `Refused`. The authority's `verified(snapshot, BatchRecoveryPurpose)` must confirm the
snapshot for the purpose (`LOOKUP`, `UPLOADED_FILE`, `ACCEPTED_BATCH`, `RETRIEVAL`, `CLEANUP`); snapshots are
bounded by `batchSnapshotBytes`.

## Refusal rules

`RefusalRule` labels the rule behind an `IllegalArgumentException` and appears in the DEBUG log. The constants:

`ACTIVE_DOMAIN_COVERAGE`, `ACTIVE_MODE`, `AUTHORITY_FAILURE`, `BINDING`, `BINDING_CONFLICT`, `BLANK_FIELD`,
`BUILDER_LIFECYCLE`, `CANCELLATION`, `CAPACITY`, `CONFLICT`, `CONSISTENCY`, `CONSTRAINT`,
`CONTAINER_FORMAT`, `CURRENCY`, `DUPLICATE`, `DUPLICATE_FIELDS`, `END`, `FAILED`, `FINITE`, `FORMAT`,
`GENERATION`, `INCREMENT`, `INTERLEAVED_REPEATED_FIELD`, `INVALID_CHARACTER_BOUNDARY`,
`INVALID_INPUT`, `INVALID_SEQUENCE`, `INVALID_SYNTAX`, `LIMIT_EXCEEDED`,
`LITERAL_SYNTAX`, `MALFORMED_FIELD`, `MISSING_AUTHORITY_RESULT`,
`NANOSECOND_RANGE`, `NONEMPTY`, `NONEMPTY_WELL_FORMED_TEXT`, `NONNEGATIVE`,
`NOT_CONFIGURED`, `OCCUPANCY`, `OPERATION`, `ORIGINAL_RESERVATION`, `ORIGINAL_SLOT_PROOF`, `OVERFLOW`, `PAIR`,
`PHYSICAL_SLOT`, `PHYSICAL_SLOT_MISMATCH`, `POSITIVE`, `RANGE`, `RECOVERY_REQUIRED`, `REGISTRATION`,
`RELEASE_DELIVERY_FAILED`, `REQUIRED`, `REQUIRED_ENTRY_MISSING`,
`RESERVATION_MISMATCH`, `SCHEME`, `SOURCE`,
`TERMINAL_DELIVERY_FAILED`, `UNPAIRED_SURROGATE`, `UNREGISTERED_PHYSICAL_SLOT`, `UTF16_LENGTH_LIMIT`,
`WINDOW`.

`RuleRefusal.record(RefusalRule, String subject)` writes the same DEBUG line for a refusal your own code makes.

## Shutdown

```java
void stop(ModelClient client) throws InterruptedException {
    client.shutdown();
    if (!client.awaitTermination(Duration.ofSeconds(30))) {
        // exchanges are still in flight
    }
}
```

- `shutdown()` stops admission and asks the transport and the observer workers to stop. Calls started
  afterwards end `StoppedBeforeHandoff(CLIENT_CLOSED)`; exchanges already running continue to completion.
  It returns at once.
- `awaitTermination(Duration)` waits up to the timeout for the transport and observers and returns `true`
  when both have terminated. It throws `InterruptedException`.
- `isTerminated()` reports the same state without waiting.

## Test support

The scripted model peer and its helpers are published as the `test-fixtures` variant of `libprunus-ai`
(`org.libprunus.ai.client.fixture`). Declare it for tests only:

```kotlin
testImplementation(testFixtures("org.libprunus:libprunus-ai:<version>"))
```

```xml
<dependency>
    <groupId>org.libprunus</groupId>
    <artifactId>libprunus-ai</artifactId>
    <version>${libprunus.version}</version>
    <type>jar</type>
    <classifier>test-fixtures</classifier>
    <scope>test</scope>
</dependency>
```

For Maven, declare the classified JAR alongside the ordinary `libprunus-ai` dependency.

`ModelPeer` is a local HTTP/1.1 server answering every request through one function from `PeerRequest` to
`PeerReply`; `PeerScript` is such a function that replays ordered replies. `ModelPeer.proxying` serves an
endpoint registered at its real origin through `proxyTarget()`, and `tlsContext()` trusts the certificate the peer
generated for the run. A consumer writes no TLS code.

```java
ModelClient clientThroughPeer(
        ModelPeer peer,
        URI origin,
        ModelRegistration model,
        ProtocolProvider protocol,
        InstructionBindings instructions,
        LargeResponsePermits permits) {
    var destination = new DestinationBinding(
            new EndpointId("primary"), new ReceiverId("receiver"), new AccountId("account"));
    var endpoint = EndpointRegistration.builder()
            .destination(destination)
            .origin(origin)
            .region("region")
            .sendDomain(new SendDomain("send"))
            .quotaDomain(new QuotaDomain("quota"))
            .cacheDomain(new CacheDomain("cache"))
            .isolation(CacheIsolation.SHARED)
            .connectTimeout(Duration.ofSeconds(1))
            .proxy(peer.proxyTarget())
            .build();
    return ModelClient.builder()
            .endpoint(endpoint)
            .model(model)
            .protocol(protocol)
            .instructions(instructions)
            .largeResponsePermits(permits)
            .maximumConcurrentExchanges(4)
            .tlsContext(destination.endpoint(), peer.tlsContext())
            .build();
}
```

The peer comes from `try (var peer = ModelPeer.proxying(origin, responder))`; the `model` registration must name
the endpoint's `EndpointId`.

`ModelPeer.onLoopback` and `ModelPeer.onLoopbackWithTls` serve a registration whose origin is `origin()`.
`requests()` lists the completed requests in record order and `connectionCount()` the accepted connections.
Shut the client down and await its termination before closing the peer.

## Spring Boot

`libprunus-spring` registers `ModelAiAutoConfiguration` (listed in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`). It builds the client from
registrations that are Spring beans and closes it with the context. `libprunus-ai` is a compile-only
dependency of `libprunus-spring`: add `libprunus-ai` to the application yourself. `libprunus-spring` puts
`libprunus-ai-http` on the runtime classpath.

### When the ModelClient bean is created

All of the following must hold:

- The class `org.libprunus.ai.client.ModelClient` is on the classpath.
- The property `libprunus.ai.enabled` is `true`. It has no default; absent or `false` creates nothing.
- The context has no other `ModelClient` bean. A host-defined `ModelClient` is used as is and the context does
  not shut it down.
- The context has a `ModelClient.Builder` bean. It is required and has no default; the application supplies
  it with everything the properties do not cover (the protocol providers, instructions, large response
  permits, digests, direct routes and batch authorities). A missing bean fails the
  context. The builder is single use, so it must not be shared with another client.

```java
@Bean
ModelClient.Builder modelClientBuilder(LargeResponsePermits permits, InstructionBindings instructions) {
    return ModelClient.builder()
            .protocol(OpenAi.protocols())
            .instructions(instructions)
            .largeResponsePermits(permits);
}
```

The auto-configuration then adds the endpoints, models and credential sources named by properties and calls
`build()`. It exposes two beans: `managedModelClient` (the owner that closes the client) and `modelClient`
(the `ModelClient` itself, with no destroy method of its own).

### Properties

The auto-configuration reads these properties with the Spring `Binder` and defines no
`@ConfigurationProperties` type, so no property metadata is generated for them.

| Property | Type | Default | Validation and effect |
| --- | --- | --- | --- |
| `libprunus.ai.enabled` | boolean | none | Must be `true` to activate. |
| `libprunus.ai.maximum-concurrent-exchanges` | `Integer` | none | Passed to `ModelClient.Builder.maximumConcurrentExchanges`. Required on the builder or here; a missing or non-positive value fails the build ("Exchange capacity must be positive"). |
| `libprunus.ai.frozen-request-bytes` | `Integer` | 33,554,432 | Passed to `ModelClient.Builder.frozenRequestBytes`. The value is positive and at most 33,554,432 bytes. |
| `libprunus.ai.stop-timeout` | `Duration` | `30s` | How long closing the context waits for the client to drain. Must be positive; zero or negative fails the context with "libprunus.ai.stop-timeout must be positive". |
| `libprunus.ai.endpoints` | list of bean names | empty | Each entry names an `EndpointRegistration` bean, registered with `Builder.endpoint`. |
| `libprunus.ai.models` | list of bean names | empty | Each entry names a `ModelRegistration` bean, registered with `Builder.model` (current revision). |
| `libprunus.ai.credential-sources` | map of identity to bean name | empty | Each key is a `CredentialSourceId`; each value names a `CredentialSource` bean, registered with `Builder.credentialSource`. |

The values of `endpoints`, `models` and `credential-sources` are bean names, never secrets or addresses. A
name that is not a bean, a bean of another type, or a value that does not bind fails the context with
`IllegalStateException` "<property> has no usable registered value"; the message names the property and never
echoes the rejected value, so a secret pasted in place of a bean name is not leaked. A registration the
`Builder` bean already holds (same endpoint, current model key or credential source id) is refused as a
duplicate. Everything not listed here (pinned models, scoped digests, direct routes, batch
authorities) is configured on the `ModelClient.Builder` bean.

### Safe actuator settings

While the auto-configuration is active, `management.endpoint.env.show-values` and
`management.endpoint.configprops.show-values` must be `never` (the default when unset, compared
case-insensitively). Any other value, or a value that does not bind, fails the context with "<property> must
be never", so credentials held in properties cannot reach the actuator.

### Shutdown wait

The context closes the client through `managedModelClient`: it calls `shutdown()` and then
`awaitTermination(stop-timeout)`. When the timeout expires with exchanges in flight it throws
`IllegalStateException` "Model client did not drain within libprunus.ai.stop-timeout"; the client keeps
draining in the background. When the closing thread is interrupted it restores the interrupt flag and
rethrows the `InterruptedException`.
