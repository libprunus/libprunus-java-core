package org.libprunus.ai.request;

public sealed interface ModelInput permits Generation, Embedding, Reranking {}
