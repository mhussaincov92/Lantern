# Lantern-KB discovery and authentication handshake

**Status: proposal for cross-repository agreement.** This document does not describe an implemented endpoint. The endpoint name, schema, and cryptographic details must be agreed with Lantern-KB before either client or server ships the protocol.

## Confirmed current behaviour

Android discovery probes `/v1/models` without a credential, then tries the Lantern-KB-specific `/health` fingerprint. Lantern-KB's `LANTERN_KB_API_KEY` middleware currently protects every HTTP route, including both of those paths. Its README also says authenticated instances must currently be added manually. As a result, an authenticated Lantern-KB instance cannot be identified by the current unauthenticated discovery flow.

Lantern's credential policy is intentionally endpoint-scoped: the active key is reusable only for the same normalized endpoint, and a saved profile can supply a key only for that exact endpoint. A different IP on the same port does not inherit the key. This behaviour must remain intact.

## Security requirements

1. Discovery must not send an API key, including the currently active key, to a candidate.
2. A generic `/v1/models` response or generic `/health` response must never be enough to classify a service as Lantern-KB.
3. The server must expose only a small, non-sensitive bootstrap identity response without authentication. `/health`, `/v1/models`, `/v1/chat/completions`, `/reindex`, and every other operational route remain behind the existing middleware when a key is configured.
4. A saved Bearer key is eligible only when both the normalized endpoint and a previously paired Lantern-KB server identity match. A matching port, matching subnet, matching product string, or matching instance label alone is insufficient.
5. On first pairing, or when a legacy saved profile has no pinned identity, require explicit user action before sending a supplied key. Save the identity only after the user has paired and authenticated successfully.
6. A DHCP address change is a new endpoint. Discovery may report that it appears to be the same Lantern-KB installation, but must not move the saved credential or send it to the new address automatically. Ask the user to verify/re-pair; retain the old profile until they choose to update it.
7. Wrong or missing credentials are an authentication/pairing state, not proof that the host is offline. Preserve the discovered candidate and show an actionable key prompt rather than silently classifying it as an incompatible server.
8. Unsupported protocol versions and incomplete identity responses fail closed. Never fall back to sending a saved key to a generic OpenAI-compatible candidate.

## Proposed bootstrap exchange (subject to agreement)

Candidate route: `GET /.well-known/lantern` (name is provisional).

The unauthenticated response should contain only stable identification and negotiation fields, for example:

```json
{
  "product": "lantern-kb",
  "protocol": "lantern-discovery",
  "protocol_version": 1,
  "instance_id": "stable-random-installation-id",
  "auth_required": true,
  "auth_scheme": "bearer",
  "api_base": "/"
}
```

The server should persist `instance_id` across restarts and must not reuse it for a different installation. Do not include model catalogues, document names, document/chunk counts, filesystem paths, upstream URLs, configuration, or secrets.

**Important identity limitation:** a public JSON product string or random instance ID is identification, not cryptographic authentication. To prevent a different device at a reused DHCP address from impersonating a paired server, the final protocol should include a persistent server identity public key and proof of possession (for example, a signed client nonce). The client pins that identity at the user's first explicit pairing. A previously pinned key must match before a stored Bearer key is sent. If the chosen design cannot prove identity securely, retain the explicit-confirmation requirement instead of silently reusing a saved key.

The bootstrap route should be the only authentication-middleware exception, and only for the exact method and path. It must have a small response-size limit, no redirects, no secret-bearing headers, and no side effects. The current health and model endpoints must not be made public as a shortcut.

## Android client sequence

1. Scan using the existing subnet and mDNS mechanisms. For each candidate, make only the unauthenticated bootstrap request.
2. Validate the exact product/protocol identifier and supported version. This is the Lantern-KB fingerprint; generic OpenAI-compatible servers continue down the existing generic probe path.
3. If authentication is not required, fetch the normal model catalogue and health details using the agreed API.
4. If authentication is required, look up credentials only by exact normalized endpoint. Reuse a saved credential only if the profile also contains a matching, previously paired server identity. Otherwise show the candidate as identified but locked and ask the user to enter/confirm its key.
5. Validate the key against the protected model endpoint. Only after success save the exact endpoint, credential, and pinned identity together. Do not write a credential to a profile merely because the bootstrap endpoint answered.
6. On reconnect, re-run identity discovery. Do not use the old endpoint's credential if the URL changed. A new address remains unpaired until the user confirms it.
7. Keep authentication failures visible and distinct from network loss. Never automatically switch to another discovered host.

## Cross-repository acceptance tests

- Auth disabled: bootstrap, health, model list, and chat work as expected.
- Auth enabled: bootstrap succeeds without a key; health, model list, chat, and reindex reject missing/wrong keys and accept the correct key.
- Bootstrap is the only middleware exception; unrelated paths and methods remain protected.
- A generic OpenAI-compatible service cannot be misclassified as Lantern-KB from `/v1/models` or generic health fields.
- Android discovers an authenticated Lantern-KB service without sending any saved key during scanning.
- A previously paired exact endpoint and matching pinned identity can reconnect using its saved key.
- Same IP/port with a different identity receives no saved key.
- Same installation at a different DHCP address receives no saved key until the user re-pairs.
- Old profiles without a pinned identity require one-time confirmation.
- Invalid identity, bad signature, unsupported version, TLS failure, and HTTP 401/403 never trigger a credential fallback to another candidate.

## Current implementation status

No bootstrap route or Android handshake is implemented by this proposal. The currently deployed Lantern-KB contract remains the one documented in its README: when `LANTERN_KB_API_KEY` is enabled, add the service manually and enter the key. Implement the server contract first (or jointly), agree its exact schema and identity proof, then implement the Android client against that version.
