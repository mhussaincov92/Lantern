# LanternKB LAN connectivity and security follow-ups

**Status:** Planning backlog only — no production implementation in this branch.  
**Planning branch:** `backlog/lantern-kb-integration-security`  
**Created from:** `test/compose-ui-emulator` at `961356a6e965486ebe69b3ddf1549f80ecfd7c28` (the open, draft PR #5 head at the time this branch was created).  
**Owner:** Lantern Android repository for client-side work. Server-side changes belong in the separate LanternKB repository.  
**Release boundary:** Do not mix this backlog into LanternKB 2.0.5 preview or silently change the current Android work. Select and implement items in a later, explicitly scoped change.

## 1. The key question: will localhost be detected by Lantern Android?

**No — not when LanternKB is running on the Acer and Lantern Android is running on the Moto G55.**

`localhost` / `127.0.0.1` always means *this same device*:

- On the Acer, `127.0.0.1:8080` means the Acer itself.
- On the Moto, `127.0.0.1:8080` means the Moto itself.
- The Moto cannot use its own `localhost` address to reach the Acer.

A localhost-only LanternKB listener is therefore appropriate for clients running on the Acer, but it cannot serve Lantern Android on another device.

For LAN use, LanternKB must listen on a network interface, for example:

- Server bind address: `0.0.0.0` (all IPv4 interfaces), or the Acer's specific LAN address.
- Client URL entered on the Moto: `http://<ACER-LAN-IP>:8080`, for example `http://192.168.1.20:8080`.
- Windows Firewall: allow TCP port 8080 only on the intended private network/profile and from the intended devices where practical.

**Do not enter `0.0.0.0` as the phone's server URL.** It is a server bind address, not the Acer's destination address. The phone needs the Acer's actual LAN IP or a working local hostname.

Guest Wi-Fi/client isolation, VPN routing, multiple network interfaces, subnet boundaries and Windows Firewall rules can still prevent access even when the server is listening on a LAN interface.

## 2. What already exists in Lantern Android

The current Android development branch already has meaningful LanternKB compatibility:

1. LanternKB uses the OpenAI-compatible `GET /v1/models` and `POST /v1/chat/completions` routes. Android does not need a special chat protocol for it.
2. The manual Server Setup screen accepts a server URL and an optional API key, then offers **Test & Connect** and model selection.
3. The subnet scanner includes port `8080` in its standard scan list, alongside other local model-server ports.
4. The Android client first probes the OpenAI-compatible `/v1/models` catalogue. After that succeeds, it checks `/health` for LanternKB-specific fingerprint fields and can label the server as LanternKB.
5. The Android client understands that a degraded RAG cache is not necessarily a disconnected chat proxy. A cache-readiness warning must not be translated into a false network-disconnected state.
6. Saved credentials are scoped to the exact normalised endpoint. A key from another host or merely the same port must not be reused.

Relevant current source:

- [Lantern Android integration contract](../LANTERNKB_ANDROID_INTEGRATION.md)
- [Android server discovery and LanternKB fingerprinting](../../app/src/main/java/com/localchat/app/MainActivity.kt)
- [Android URL transport policy](../../app/src/main/java/com/localchat/app/ServerUrlValidator.kt)
- [Android LAN/mDNS discovery helper](../../app/src/main/java/com/localchat/app/LanMdnsDiscovery.kt)

## 3. The known automatic-discovery gap

The subnet scanner probes candidate hosts without a user-supplied LanternKB key. When LanternKB has `LANTERN_KB_API_KEY` configured, its authentication middleware protects `/v1/models` and `/health`. An unauthenticated scan therefore receives an authentication failure and cannot complete the current LanternKB fingerprint flow.

This means:

- **Unauthenticated LAN listener:** the current subnet scan can discover LanternKB on port 8080, provided routing and firewall rules allow the requests.
- **Authenticated LAN listener:** automatic unauthenticated discovery does not currently identify LanternKB.
- **Manual connection:** the user can enter the Acer's LAN URL and the matching client-to-proxy API key, then test the connection and select a model.

The current Android mDNS helper searches LM Studio service types. It does not currently discover a LanternKB-specific DNS-SD service. LanternKB is instead found by the IPv4 subnet scanner using its known port and OpenAI-compatible API.

Do not solve this by turning off LanternKB authentication. That would make discovery easier by weakening the proxy.

## 4. Current security behaviour to preserve and improve

### LanternKB server

The 2.0.5 preview defaults to loopback-only listening. A deliberately configured non-loopback listener emits a startup warning:

- With `LANTERN_KB_API_KEY`, the warning confirms authentication is enabled but explains that plain HTTP does not encrypt Bearer tokens.
- Without `LANTERN_KB_API_KEY`, the warning states that any reachable device can use the proxy and recommends configuring the key and restricting the Windows Firewall port.

The current warning is advisory: the server does not yet refuse every non-loopback configuration that lacks client authentication. This is a priority candidate for the post-preview security review.

Server references:

- [LanternKB startup network/OCR warnings](https://github.com/mhussaincov92/lantern-kb/blob/release/v2.0.5-preview/lantern_kb.py#L3370-L3405)
- [LanternKB API-key middleware](https://github.com/mhussaincov92/lantern-kb/blob/release/v2.0.5-preview/lantern_kb.py#L2366-L2375)
- [LanternKB Windows portable quick start](https://github.com/mhussaincov92/lantern-kb/blob/release/v2.0.5-preview/WINDOWS_PORTABLE_QUICK_START.md)

### Lantern Android client

The Android client supports private-LAN HTTP for local model servers, but it explains that the connection is unencrypted. Public HTTP endpoints are blocked; HTTPS is supported. Redirects are disabled and credentials are scoped to the exact server URL.

Keep those safeguards. In particular, never send a Bearer key to a different host merely because it was discovered on the same port.

## 5. Follow-up work to plan after the preview

### A. First-run One-Time Setup (OTS) and understandable LAN use

**Priority: High — core plug-and-play experience**

The first launch of a fresh installation should present an accessible **One-Time Setup (OTS)** experience. It should explain the choices in plain language and work with keyboard navigation and screen readers. This must not be a command-line exercise that expects users to edit JSON, generate API keys, copy secrets, or create firewall rules manually.

The initial choices should be:

1. **Use this PC only (recommended):** keep the listener on `127.0.0.1`. Do not open the firewall or expose the service to the LAN.
2. **Pair a phone or another trusted device:** start a guided, user-approved pairing flow. Explain the network and transport implications before enabling access.
3. **Set this up later:** retain the safe loopback-only defaults and let the user reopen OTS from Settings.

OTS requirements:

- Show OTS on the first launch of a fresh installation, then remember that setup has been completed. Do not repeatedly interrupt normal launches.
- Make OTS accessible: meaningful control labels, logical focus order, announced errors/status, keyboard-only operation and screen-reader-compatible instructions.
- Use a safe local-only default. No network listener or firewall change may be enabled without explicit user choice and clear confirmation.
- Do not ask the user to generate, view, copy, paste or manually store a reusable API key. Generate credentials internally.
- For pairing, use a short-lived, single-use approval process and create a unique revocable credential for each paired device. The design must authenticate the server and protect credential exchange in transit; do not transmit a reusable Bearer token over ordinary unencrypted HTTP.
- Offer an accessible numeric-code/manual confirmation path as well as any visual QR option. A QR code must not be the only way to pair.
- Show the device being paired and require approval on the host. Expire pairing requests quickly, limit guesses, and never publish secrets in mDNS/DNS-SD advertisements or subnet probes.
- Configure the narrowest practical Windows Firewall rule for the selected Private network and selected service. Explain exactly what will change and provide a way to remove the rule.
- After setup, show connection status and paired devices. Provide accessible actions to revoke a device, rotate its credential, disable LAN access and return to local-only mode.
- Let the user reopen the setup and network/device controls from Settings after first boot. “One-time” means the initial guided experience is not repeated automatically, not that recovery or later changes are impossible.

The current 2.0.5 console preview does not implement this OTS experience. These are product requirements for a later change; do not imply that the existing preview already offers them.

Supporting LAN requirements:

- Keep same-device/loopback use and trusted-LAN use as distinct, clearly explained modes.
- Make it explicit that loopback is not remotely discoverable from a phone.
- Never present `0.0.0.0` as the phone's destination URL.
- Keep the default installation loopback-only; do not silently expose a fresh install to the network.

### B. Let authenticated LanternKB be discovered without leaking credentials

**Priority: High — Android and protocol design**

- Keep discovery probes credential-free. Never spray one saved API key across every host in a subnet.
- When a candidate responds with an authentication challenge, allow the user to identify it and enter the key through an accessible, masked control.
- Verify the supplied key against that exact endpoint using the model catalogue and LanternKB health fingerprint.
- Save the key only against the exact normalised URL, using the existing credential-vault and credential-scoping rules.
- Never reuse the key for another host, another scheme, another port or a changed IP address without an exact saved profile and user confirmation.
- Do not log, announce, include in errors, or export the key.
- Preserve the manual URL/API-key path as a reliable fallback even if automatic discovery is unavailable.

### C. Harden non-loopback server exposure

**Priority: High — LanternKB security review**

- Evaluate making client authentication mandatory whenever the listener is non-loopback. Prefer failing closed at startup if no key is configured, unless a deliberate and clearly documented insecure-development override is selected.
- Keep `LANTERN_KB_API_KEY` separate from upstream provider credentials. Android receives only the client-to-proxy key; it must never receive `UPSTREAM_API_KEY`.
- Review key length, generation guidance, rotation, revocation and safe recovery after a key change.
- Review request-size limits, rate limits, connection/time limits, logging redaction and abuse resistance for LAN clients.
- Keep Windows Firewall guidance specific to Private networks; do not recommend a broad Public-profile rule.
- Test that unauthenticated requests cannot read models, health data, documents, retrieval results or operational endpoints when authentication is required.

### D. Decide how to protect LAN traffic in transit

**Priority: High — security architecture**

- Plain HTTP on a private LAN is still unencrypted. A Bearer key and prompts/attachments may be visible to devices able to observe that network.
- Document HTTPS through a secured local reverse proxy or private tunnel as the stronger transport option.
- Evaluate first-class TLS support only with certificate validation and an understandable trust/onboarding experience. Do not add a "trust any certificate" shortcut.
- Keep public HTTP blocked in Lantern Android.
- Make the HTTP warning accessible to TalkBack/SandFly and repeat it at the point where a user saves or connects to an unencrypted private endpoint.

### E. Improve deterministic discovery

**Priority: Medium — only after the authenticated flow is designed**

- Consider advertising LanternKB over DNS-SD/mDNS with a dedicated service type, or another local discovery mechanism that does not depend solely on scanning every host in an IPv4 subnet.
- If service advertisement is added, publish only the service address/port and non-secret capabilities. Never publish API keys, document names, database paths or private health details.
- Retain subnet scanning and manual URL entry as fallbacks.
- Account for Android local-network permission changes on future target SDK upgrades and for routers that block multicast.
- Make discovery cancellation, progress and failures understandable to screen-reader users.

## 6. Required acceptance tests

Do not mark phone-to-proxy support as validated using a localhost emulator test alone. Use an isolated test configuration and a real Acer/Moto pair on the same trusted Wi-Fi network.

1. **Loopback boundary:** show that `127.0.0.1:8080` on the Acer is not reachable from the Moto.
2. **LAN reachability:** bind the test proxy to a LAN interface, use the Acer's real LAN IP from the Moto, and verify the TCP/HTTP route works through the intended Windows Firewall rule.
3. **Unauthenticated rejection:** when a key is configured, calls without a key and with a wrong key receive the expected authentication failure on every protected route.
4. **Authenticated connection:** enter the exact client key in Lantern Android, load `/v1/models`, identify LanternKB through `/health`, select a model and complete a controlled chat request.
5. **Discovery:** verify both the current credential-free discovery behaviour and the planned user-assisted authenticated discovery flow. No credential may be sent to unrelated subnet hosts.
6. **Credential isolation:** verify a key is not reused after changing host, port, scheme or selected server.
7. **RAG semantics:** show that a degraded cache is reported as degraded while the proxy's chat endpoint may remain reachable; do not misreport this as a lost network.
8. **Network boundaries:** test a trusted private Wi-Fi, guest/client-isolated Wi-Fi, VPN/interface changes and relevant IPv4/IPv6 paths.
9. **Accessibility:** verify all warnings, connection states, API-key entry, scan progress, discovered-server choices and recovery instructions with TalkBack/SandFly and keyboard navigation.
10. **No implicit maintenance:** Android must never call `POST /reindex` automatically as part of discovery, health checks, model selection or chat.

Use disposable test documents/databases. Do not point integration tests at the user's live knowledge store.

## 7. Suggested implementation order

1. Design and review the accessible first-run OTS, including local-only default, pairing approval, device revocation and recovery.
2. Agree the transport/security protocol for pairing before implementing any credential exchange; never send reusable credentials over plain HTTP.
3. Implement the server-side OTS, per-device credentials, fail-closed non-loopback policy and narrow firewall integration in the LanternKB repository.
4. Implement matching authenticated discovery/pairing and its accessibility coverage in Lantern Android.
5. Add deterministic discovery/optional mDNS only where it improves the approved pairing flow without publishing secrets.
6. Complete real Acer/Moto LAN, credential-isolation, revocation, recovery and security acceptance before advertising plug-and-play integration as fully verified.

## 8. Boundaries

- This branch is planning/documentation only.
- It does not change the active Lantern Android feature branch or draft PR #5.
- It does not modify the LanternKB repository, the user's Acer installation, its configuration, databases or documents.
- It does not change the LanternKB 2.0.5 preview release candidate.
- No merge, release, tag or publication is implied by this backlog.
