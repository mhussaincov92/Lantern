# Lantern Android backend compatibility

This document records the Android client's current backend adapters. It describes what Lantern itself does; it does not change, configure, or operate any upstream server.

## Compatibility matrix

| Server | Identification | Model catalogue | Chat transport | Additional information |
|---|---|---|---|---|
| Ollama | `/api/tags` | Native model list | `/api/chat` | Version, loaded models, context and keep-alive settings |
| LM Studio v1 | `/api/v1/models` after OpenAI model-list probe | Native `models` array | `/v1/chat/completions` | Vision/tool/reasoning/context metadata; model loading through v1 |
| LM Studio v0 | `/api/v0/models` fallback | Legacy `data` array | `/v1/chat/completions` | Model list and chat; load/context management must be performed in LM Studio itself |
| KoboldCpp | `/api/extra/version` fingerprint | `/v1/models` | `/v1/chat/completions` | Optional read-only diagnostics from `/props`, `/api/extra/true_max_context_length` and `/api/extra/perf` |
| llama.cpp | OpenAI model list with documented `architecture` metadata | `/v1/models` | `/v1/chat/completions` | Input/output modalities; `/health` reports model readiness |
| LanternKB | Distinctive `/health` cache fields plus successful OpenAI model list | `/v1/models`, preserving `cached`/`loaded` flags | `/v1/chat/completions` | RAG readiness and optional embedding-provider identity |
| Other OpenAI-compatible | `/v1/models` | OpenAI `data` array | `/v1/chat/completions` | Generic fallback; capabilities remain unknown unless explicitly advertised |

## Discovery

Lantern first validates API responses rather than trusting a port number. The known-port subnet scan remains available. LM Studio identity probes are only attempted after a host has answered the OpenAI-compatible model-list request, limiting the additional requests during a scan.

A best-effort Android `NsdManager`/DNS-SD pass now runs before the subnet fallback for two service types used by an independent Android LM Studio client: `_lmstudio._tcp.` and `_lmstudio-server._tcp.`. These service names are discovery hints, not a guaranteed LM Studio contract. Every result is still verified by Lantern's HTTP API probe, and the subnet scan remains the fallback when mDNS is unavailable or filtered by the network.

## Product-specific safeguards

- LM Studio v0 and v1 have different model response shapes. v0 support is list/chat compatibility only; Lantern must not show a v1-only model-load control on v0 servers.
- llama.cpp returns HTTP 503 from `/health` while a model is loading. That response means the server is reachable but not ready for inference; it must not be treated as a dead host.
- KoboldCpp exposes several API families at the same server port. Lantern currently uses OpenAI-compatible chat; its native KoboldAI API is not silently mixed into that transport. Diagnostics use read-only GET endpoints.
- LanternKB's `status: ok` and cache `readiness` describe different things. A degraded retrieval cache does not itself prove that the chat upstream is unavailable.
- LanternKB's `/v1/models` catalogue can mark models as cached/loaded. Lantern preserves those flags and does not call the unrelated `/openai/loadedmodels` endpoint against this proxy.
- Lantern never calls LanternKB's `POST /reindex` automatically. Reindex remains an explicit operation owned by the proxy administrator.
- The Android server key is the client-to-server Bearer credential. For LanternKB it corresponds to `LANTERN_KB_API_KEY`; the proxy's `UPSTREAM_API_KEY` stays on the proxy and is never sent to Android.

## Upstream references

- [Ollama API](https://github.com/ollama/ollama/blob/main/docs/api.md)
- [LM Studio REST API](https://lmstudio.ai/docs/developer/rest)
- [KoboldCpp API overview](https://koboldcpp.net/docs/api/overview/)
- [KoboldCpp endpoint reference](https://koboldcpp.net/docs/api/endpoints/)
- [llama.cpp server](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md)
- [Android NsdManager](https://developer.android.com/reference/android/net/nsd/NsdManager)

## Verification limits

Unit tests cover pure metadata parsing, model-flag preservation, address formatting, backup extraction cleanup, and SQLite snapshot trigger verification. Live LAN discovery, router multicast behaviour, real-server version matrices, TalkBack sessions, and physical-device network transitions still require device testing.
