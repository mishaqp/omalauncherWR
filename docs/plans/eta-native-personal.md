# Native Eta in Omalauncher Personal

## First release

Launch Eta as a private native screen in the existing Personal APK. Keep the existing application ID, signature, Arch setup, widget configuration, and Codex entry points. Start with one configurable OpenRouter model. Borrow and attribute selected Eta v4.0.0 chat and streaming code, rather than bundling a second Android app, Linux installation, or Android root features.

## Integration

- The Home menu and main Settings open the assistant. The selected widget's actions can open the same screen with that widget's identity as context.
- The agent receives instructions about the current launcher and available tools. Only registered typed tools execute. Plain model text never executes on its own. A tool response, not an assistant claim, determines whether a change was applied.
- Reuse the launcher's existing OWL compiler and runtime, KWGT draft handling, and Arch process runner. An install request is for one named package from the existing package repositories, and an open request resolves an installed desktop entry. No second root filesystem or additional Android permission is introduced.
- Keep provider credentials and chat history out of the guest filesystem and ordinary Android backups. Do not copy a user's credentials from another app or send credentials to a tool.

## Acceptance

- From the native chat, discover an existing KWGT overlay and move it once without changing its ID or replacing its preset.
- From the same chat, install a named package using the existing Arch environment and open an identified installed Linux desktop app.
- Create a new OWL face or edit the selected widget only after a compiler check. Invalid or stale input leaves the working file unchanged.
- Run mocked-provider and tool validation tests, the existing OWL and launcher suites, lint, and APK signing checks. On-device and live-provider behavior are not claimed without an actual test.

The first release is intentionally not full Eta parity. The Android agent screen is native and is not an OWL app.
