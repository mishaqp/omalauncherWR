# Third-party material

The MIT license in [LICENSE](LICENSE) covers Omalauncher's own code and artwork.
It does not cover the files below, which stay under their owners' terms.

## Eta native chat

The native chat uses portions of [Eta v4.0.0](https://github.com/Mangi-11/Eta/tree/v4.0.0),
Copyright © 2026 蛮吉 (Mangi-11), under the
[GNU General Public License, version 3](https://github.com/Mangi-11/Eta/blob/v4.0.0/LICENSE).
The launcher includes the [license text](app/src/main/assets/licenses/gpl-3.0.txt).

* `app/src/main/kotlin/dev/omalauncher/eta/EtaStream.kt` adapts the SSE event reader
  from [ProviderSseReader.kt](https://github.com/Mangi-11/Eta/blob/v4.0.0/app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/ProviderSseReader.kt)
  and the indexed tool-call accumulation and assistant message construction from
  [OpenAiChatCompletionsProvider.kt](https://github.com/Mangi-11/Eta/blob/v4.0.0/app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/openai/OpenAiChatCompletionsProvider.kt).
* `app/src/main/kotlin/dev/omalauncher/eta/vendor/AgentLoop.kt` adapts turn completion,
  tool batch recovery decisions, serial host execution and transcript publication from
  [AgentLoop.kt](https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentLoop.kt).
  The launcher supplies its own tool catalog and coroutine lifecycle and bounds each run.
* `eta/vendor/AgentConversationCodec.kt` adapts assistant and tool result serialization
  from [AgentConversationCodec.kt](https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentConversationCodec.kt)
  and interrupted batch recovery from [AgentToolBatchRecovery.kt](https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/AgentToolBatchRecovery.kt).
* `eta/vendor/AgentModelRetry.kt` adapts [AgentModelRetry.kt](https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/agent/model/provider/AgentModelRetry.kt)
  and transient error classification for the launcher's provider requests.
* `app/src/main/kotlin/dev/omalauncher/eta/EtaAgent.kt` adapts Eta's Chat Completions
  request to the launcher's transport and connects its providers to the ported loop.
* `app/src/main/kotlin/dev/omalauncher/eta/EtaTypingIndicator.kt` adapts the typing animation
  from [`AITypingIndicator` in `ChatMessageItem.kt`](https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L211-L238).
* `eta/EtaV4Navigation.kt` and `eta/EtaV4ChatBody.kt` adapt the model picker, conversation pane,
  chat timeline and composer from Eta's native UI. The source headers link the exact donor components.
* WR.71 uses [Eta's mascot](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/res/drawable/ic_splash_mascot.xml)
  with the intrinsic size adjusted to 48 dp for the drawer in
  `app/src/main/res/drawable/ic_eta_mascot.xml`, Copyright © 2026 蛮吉
  (Mangi-11), under [GPL-3.0](app/src/main/assets/licenses/gpl-3.0.txt).
  The conversation drawer follows [Eta's layout](https://github.com/Mangi-11/Eta/blob/87a9f5c12b261abec1a9dddff6fe85f845bf3640/app/src/main/kotlin/io/github/mangi/eta/ui/components/pane/ConversationPaneChrome.kt).
  The launcher's own icon stays unchanged.
* `eta/EtaMarkdownParser.kt` adapts Eta's Markdown document conversion under GPL-3.0-only.
  The original source is linked in the file header. The [JetBrains Markdown JVM library](https://github.com/JetBrains/markdown)
  is bundled at version `0.7.18` under [Apache-2.0](app/src/main/assets/licenses/apache-2.0.txt).
* `eta/EtaCodexAuth.kt`, `eta/EtaCodexOidc.kt`, `eta/EtaCodexProvider.kt` and
  `eta/EtaCodexResponses.kt` adapt Eta's Codex account connection, token handling, model catalogue
  and Responses provider to the launcher. Each source header links the pinned originals.

## Coding agent logos

`art/icons/agent-*.svg`, and the PNGs rendered from them in
`app/src/main/assets/icons/agent-*.png` and `app/src/main/res/drawable-nodpi/agent_*.png`.

The marks are trademarks of their owners. They are used only to identify each
agent in the launcher, which is not affiliated with or endorsed by any of them.

| File | Mark | Owner | Source of the drawing |
|---|---|---|---|
| `agent-claude` | Claude | Anthropic | [simple-icons](https://github.com/simple-icons/simple-icons) (CC0-1.0) |
| `agent-codex` | OpenAI | OpenAI | simple-icons (CC0-1.0) |
| `agent-copilot` | GitHub Copilot | GitHub | simple-icons (CC0-1.0) |
| `agent-cursor-agent` | Cursor | Anysphere | simple-icons (CC0-1.0) |
| `agent-agy` | Antigravity | Google | [@lobehub/icons](https://github.com/lobehub/lobe-icons) (MIT) |
| `agent-grok` | Grok | xAI | @lobehub/icons (MIT) |
| `agent-opencode` | opencode | opencode | @lobehub/icons (MIT) |
| `agent-pi` | Pi | pi.dev | drawn for Omalauncher, a π in the colors of Pi's mark |
| `agent-crush` | Crush | Charm | redrawn from Charm's logo |
| `agent-hermes` | Hermes | Nous Research | the Hermes Agent app icon (MIT) |
| `agent-omp` | Oh My Pi | can1357 | [oh-my-pi](https://github.com/can1357/oh-my-pi)'s icon (MIT) |
| `agent-ori` | OpenRouter | OpenRouter | @lobehub/icons (MIT) |
| `agent-muse` | Meta | Meta | @lobehub/icons (MIT) |
| `agent-kimi` | Kimi | Moonshot AI | @lobehub/icons (MIT) |

## Fonts

`app/src/main/res/font/nerd_symbols.ttf`: symbols from
[Nerd Fonts](https://www.nerdfonts.com) (MIT), [Weather Icons](https://erikflowers.github.io/weather-icons/)
(SIL OFL 1.1) and [Material Design Icons](https://pictogrammers.com/library/mdi/) (Apache-2.0).

`app/src/main/res/font/noto_symbols.ttf`: a subset of [Noto Sans Symbols 2](https://github.com/notofonts/symbols)
(SIL OFL 1.1), Copyright 2022 The Noto Project Authors.

## Omarchy themes

`app/src/main/assets/themes/*.toml` and `app/src/main/assets/theme-backgrounds.txt`
come from [Omarchy](https://github.com/omacom/omarchy), MIT, Copyright (c) David Heinemeier Hansson.
Omalauncher is not affiliated with Omarchy.

## Digital eye wallpaper

`app/src/main/assets/widgets/wallpaper-digital-eye.owl`: by daniil43ru, MIT, from their
[face of the same name](https://github.com/SimonSchubert/omarchy-widgets/tree/main/faces/daniil43ru/digital-eye)
in the widget store. Its digits are a picture rendered from [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono)
(SIL OFL 1.1), Copyright 2020 The JetBrains Mono Project Authors.

## Mesa

`app/src/main/assets/mesa-zink/mesa-zink.tar.xz`: [Mesa](https://mesa3d.org) 26.2.4 with
`scripts/mesa/0001-egl-wayland-keep-zink-on-shm.patch`, built by `scripts/mesa/build-aarch64.sh`.
Mesa is mostly MIT, with other files under the permissive licenses in its `licenses/` directory.
The archive also carries [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) (MIT).
It is installed into the Linux guest when GPU acceleration is turned on for an Adreno GPU.

## Bundled at build time

`scripts/fetch-proot.sh` builds pinned versions of PRoot (GPL-2.0, Termux's fork),
talloc (LGPL-3.0) and libandroid-shmem (BSD-3-Clause) from source; they are not in this
repository. The app lists every component it ships, with its license, under
settings › licenses (`ui/settings/LicensesScreen.kt`, texts in `app/src/main/assets/licenses/`).

## Google Play In-App Updates

The `play` build, the one on Google Play, includes Google's
[Play In-App Updates library](https://developer.android.com/guide/playcore/in-app-updates)
(`com.google.android.play:app-update`) under the
[Play Core SDK Terms](https://developer.android.com/guide/playcore/license). It is not open
source, so it isn't listed under settings › licenses, and the `foss` build (GitHub releases,
F-Droid) leaves it out.
