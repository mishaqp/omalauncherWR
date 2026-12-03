# Embedded Eta Implementation Plan

> **For agentic workers:** Use subagent-driven development and test each behavior before release. Keep tests and source compatible with the launcher APK.

**Goal:** Replace the OpenRouter-only Personal chat with the actual Eta workflow and let it work in the existing Arch and launcher.

**Architecture:** Adapt upstream Eta v4.0.0 `AgentLoop`, provider/authentication components and native chat components under `dev.omalauncher.eta`, injecting launcher tools and context. Keep the existing app ID, encrypted data and shared PRoot. No second application, bridge listener exposed to the LAN, Android-wide automation or second distro.

**Tech Stack:** Kotlin/Compose, Android Keystore, Eta provider SSE, existing Omalauncher Kotlin and PRoot tools.

**Spec:** `docs/superpowers/specs/2026-12-03-embedded-eta-design.md`.

## Task 1. Eta runtime and provider protocol

- [ ] Adapt pinned `AgentLoop` and structured responses in `eta/EtaAgent.kt` and `eta/vendor/`, preserving sequential launcher tool calls, replay protection, cancellation and bounded streaming. Verify by the existing fake provider plus a second-turn tool test.
- [ ] Preserve provider-specific fields and connect straight to DeepSeek. Port the Codex subscription/browser flow and Responses mapping to `eta/EtaCodex*.kt`. Verify fixed provider endpoint, PKCE callback state, official token trust and mock Responses SSE. Account sign-in remains a device check.

## Task 2. UI, navigation and state

- [ ] Adapt original model header/picker, side conversation panel, chat body and composer to the Android host in `eta/EtaChatScreen.kt` and donor UI files. `EtaChatModel` owns the native callbacks and `EtaChatStore` owns encrypted profiles/conversations. Verify old encrypted config/history can still be read and separate sessions retain their own messages.
- [ ] Add origin, selected ID and entry/live page context through Activity/ViewModel and the tool bridge. Reject guesswork for launched or stale targets, say what operation succeeded without pretending it opened visibly.

## Task 3. First-party Arch, Android and widget tools

- [ ] Implement `EtaArchTools` using existing `Runtime.proot.process`, with explicit guest workdir, bounded output and scoped cancel. Prove a failed command returns an actual exit and that timeout doesn't touch an unrelated session. Keep existing serialized pacman, list and launch paths.
- [ ] Implement installed Android app find and open, using `AndroidApp.key` and dispatch status, never generic intents. Test duplicate labels, stale profile and invalid key.
- [ ] Implement `EtaKwgtTools` for a native draft, reading seed/design, bounded updates, tap configuration using the installed app list, and native application. Verify wrong target, revision, or lack of consent does not claim applied state. Preserve existing KWGT position updates and OWL compile-before-replace.

## Task 4. Same-package release

- [ ] Run OWL/JVM suites, both variant lint tasks, sanitizer where supported, then assemble and verify the release APK and same signing certificate, package and native assets against `.panel.15`. Confirm Drive upload by ID, size and digest. No live provider/phone runs here.
