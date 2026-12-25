# Lantern Android integration with LanternKB

This document records the client-side contract between the Android repository and the separate `mhussaincov92/lantern-kb` service. This work changes the Android client only. It does not change the proxy repository.

## Connection model

LanternKB is an OpenAI-compatible server, normally listening on port `8080`. Lantern uses the same routes as other compatible servers:

- `GET /v1/models`
- `POST /v1/chat/completions`

The client must not add a LanternKB-only chat transport. Direct Ollama connections to port `11434` remain a separate native-Ollama path.

## Product identification

The proxy's `GET /health` response includes a distinctive group of fields:

- `cache_ready`
- `cache_generation`
- `cache_model`
- `configured_embed_model`
- `cached_rows`

A response with those fields can identify LanternKB more reliably than the port number. The health endpoint may require the proxy's client Bearer key when `LANTERN_KB_API_KEY` is configured.

Newer LanternKB builds may also report `embedding_provider` and `embedding_storage_identity`. These are optional diagnostic fields; older builds remain compatible. They let Lantern announce the active embedder without depending on the proxy's internal provider implementation.

The proxy's health semantics are deliberately split:

- `status: ok` reports process liveness.
- `readiness: ready|degraded` and `cache_ready` describe the knowledge retrieval cache.
- A degraded knowledge cache does not, by itself, prove the chat upstream is unavailable. The proxy can continue forwarding a chat request without retrieved context.

Do not turn a degraded RAG cache into a false "server disconnected" state.

## Model catalogue

LanternKB returns its upstream-confirmed model IDs in the OpenAI `data` array and includes `cached: true` and `loaded: true` for models it advertises. The Android client should preserve those fields and must not call the unrelated `/openai/loadedmodels` route against LanternKB.

The catalogue is refreshed and briefly cached by the proxy. During an upstream outage the proxy can serve its last successful catalogue during its backoff interval. Therefore, a listed model is not a guarantee that the upstream will successfully complete the next generation request; chat errors still need to be reported accurately.

## Authentication boundary

- Android's saved-server API key is the client-to-proxy Bearer credential.
- `LANTERN_KB_API_KEY` is configured on the proxy and validates the Android client.
- `UPSTREAM_API_KEY` is configured on the proxy and authenticates the proxy to a custom upstream provider.
- These credentials are not interchangeable. Android must never attempt to discover or store the proxy's upstream credential.

If proxy authentication is enabled, automatic unauthenticated LAN probes cannot identify the server. The user must add the server manually with its client key. Do not log or announce the key.

## Streaming and cancellation

The proxy uses an async HTTPX client and forwards the upstream event stream. The Android client must:

- Keep parsing OpenAI-compatible `data:` SSE lines.
- Ignore blank event separators.
- Tolerate the `[DONE]` terminator.
- Surface HTTP error responses before attempting to parse a stream.
- Cancel its OkHttp call when the user stops generation or leaves the active request.

The proxy is designed to propagate downstream cancellation to its upstream response. Client cancellation is therefore part of the resource-management contract, not merely a UI convenience.

## Explicit maintenance operations

The Android client must not automatically call `POST /reindex`. Reindexing scans the configured document source and rebuilds the knowledge cache. It remains an explicit maintenance action performed by the user or administrator.

## Compatibility boundaries

- No changes to `lantern-kb` are made from this repository.
- No changes to the Python proxy's SQLite database or document ingestion are made from the Android client.
- No changes to the user's separate LanternKB service configuration are implied by adding Android client support.
