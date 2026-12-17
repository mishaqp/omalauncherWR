# Предупреждения WR.66 и проверка WR.66.1

В первом полном прогоне WR.66.1 до разделения ресурсов Android lint нашёл **42 предупреждения в FOSS и 59 в Play**. По сравнению с WR.66 это на 81 и 65 меньше. В обеих версиях ошибок lint нет. Число подсказок сократилось с 10 до 5 на вариант. Правила lint сохранены. Новых исключений для проверок нет.

| Вариант Debug | WR.66 | WR.66.1 до переноса | Из них OML | Из них WR | Ушло | Добавилось |
|---|---:|---:|---:|---:|---:|---:|
| FOSS | 123 | 42 | 38 | 4 | 81 | 0 |
| Play | 124 | 59 | 39 | 20 | 81 | 16 |

В таблице учтены только предупреждения. Все 42 сообщения FOSS повторяются в Play. Из исходных 72 предупреждений форка в обоих вариантах остались четыре в Eta. Два касаются порядка параметра `Modifier`, ещё два относятся к формам слов при фиксированных числовых пределах.

**Все 17 дополнительных предупреждений Play** относятся к `UnusedResources`. Строка `screen_lock_description` нужна службе блокировки FOSS ещё с WR.66. Для новых 16 ключей `wr_update_*` в `strings_wr_updates.xml` (строки 2–17) проверены основной набор и 20 переводов. Все 16 ключей используют только классы FOSS — `WrUpdatePanel`, `LauncherUpdates` и `WrPackage`. В Play обновлениями управляет Google Play.

После переноса `strings_wr_updates.xml` из `app/src/main/res/values*` в `app/src/foss/res/values*` ожидаются **42 предупреждения в FOSS и 43 в Play**. Прогноз учитывает исключение всех 16 ключей из ресурсов Play. Числа после переноса требуют подтверждения повторным запуском lint.

Приоритет 1 означает проверку границы доверия, 2 — риск для поведения, производительности или совместимости, 3 — стиль, сопровождение и ограничения сборки. Это порядок проверки. Сам сигнал lint не доказывает сбой или утечку.

## Android lint

Столбцы OML и WR показывают происхождение сообщений Play в WR.66. Для WR.66.1 приведён результат первого полного прогона до переноса строк обновления. При расхождении указаны числа FOSS / Play. Числа рядом с файлами обозначают номера строк WR.66, знак × — несколько сообщений на одной строке. Суффиксы `.kt` и `.xml` опущены. Подсказки отмечены как Hint.

| Проверка | Приоритет | OML | WR | WR.66.1 | Разбор | Позиции WR.66 |
|---|---:|---:|---:|---:|---|---|
| `CustomX509TrustManager` | 1 | 1 | 0 | 1 | В режиме заданного отпечатка сверяется SHA-256 первого сертификата. Проверка имени хоста заменена закреплением сертификата только для этих соединений. Запросы обновлений используют штатный TLS. | `Http` 46 |
| `UnspecifiedRegisterReceiverFlag` | 1 | 1 | 0 | 1 | Начиная с API 33 явно передаётся RECEIVER_NOT_EXPORTED. Для API 29–32 используется старая перегрузка. Фильтры отслеживают события Android. | `Broadcasts` 22 |
| `ConfigurationScreenWidthHeight` | 2 | 6 | 0 | 0 | Размер экрана мог отличаться от окна. Меню и жесты используют размер контейнера с защитой при нулевой высоте. | `AppDrawer` 92×2, 160 · `Gestures` 156, 181, 221 |
| `InlinedApi` | 2 | 6 | 0 | 3 | Тип службы Linux теперь задаётся с API 34, коды аудиоустройств BLE с API 31. Остались константы разрешений локальной сети и Bluetooth с проверками версии и числовой код ошибки распознавателя. | `LinuxService` 38 · `LocalNetwork` 17 · `PermissionsScreen` 208 · `Speech` 446 · `Volume` 248, 249 |
| `MissingQuantity` | 2 | 0 | 4 | 0 | Для `eta_steps_done` добавлена форма `many`. | `strings_eta_answers_refine (es)` 4 · `strings_eta_answers_refine (fr)` 4 · `strings_eta_answers_refine (it)` 4 · `strings_eta_answers_refine (pt)` 4 |
| `MutableCollectionMutableState` | 2 | 0 | 1 | 0 | Настройки Eta теперь используют Set с заменой значения при изменении предпочтений. | `EtaSurfaceSettings` 51 |
| `PluralsCandidate` | 2 | 0 | 4 | 2 | Удалена неиспользуемая строка о кадрах. Сводка рабочего стола перешла на подписи счётчиков. В двух остальных местах выводятся фиксированные пределы 1 000 или 32 000 символов и 64 запуска. | `strings_eta_chat` 204, 232 · `strings_eta_diagnostics` 5 · `strings_eta_workspace` 34 |
| `ReturnFromAwaitPointerEventScope` | 2 | 1 | 0 | 1 | Lint предупреждает о возможной потере событий. Цикл ожидает ввод до отмены и остаётся в одной области между событиями. | `WindowInput` 42 |
| `StaticFieldLeak` | 2 | 1 | 2 | 0 | Активный `Speech` хранится по слабой ссылке до отмены или завершения. Статический обработчик результата удалён. У Eta уже был контекст приложения. Убрано его отдельное поле, в мастерской осталась слабая ссылка на `Runtime`. | `EtaChatModel` 81 · `EtaWorkshopSession` 253 · `Speech` 589 |
| `UseOfNonLambdaOffsetOverload` | 2 | 0 | 1 | 0 | Смещение переключателя Eta перенесено в фазу размещения. | `EtaSurfaceSettings` 79 |
| Hint · `AutoboxingStateCreation` | 3 | 0 | 5 | 0 | Счётчики и числовые значения Eta переведены на примитивные типы состояния Compose. | `EtaChatModel` 176 · `EtaPersonalSheet` 140, 305 · `EtaTasks` 35, 42 |
| `ButtonCase` | 3 | 4 | 0 | 4 | Строчная подпись отмены соответствует остальным кнопкам OML. | `strings_files` 62 · `strings_linux` 152 · `strings_store` 217 · `strings_voice` 121 |
| `ChromeOsAbiSupport` | 3 | 1 | 0 | 1 | Ограничение ARM64 задано в оригинале. Для x86_64 нужны другие нативные сборки. | `build.gradle.kts` 31 |
| `ComposableNaming` | 3 | 1 | 0 | 0 | Исправлено имя BindScope. При выходе из композиции ссылка на область корутин освобождается. | `LauncherState` 109 |
| `DiscouragedApi` | 3 | 1 | 0 | 1 | Поиск системного ресурса распознавателя по имени. Есть обработка отсутствия идентификатора. | `Speech` 559 |
| `ModifierFactoryExtensionFunction` | 3 | 7 | 0 | 7 | Соглашение об оформлении функций-фабрик Modifier. | `PageCurl` 799, 822 · `Pull` 49 · `Render` 886, 992, 1147, 1186 |
| Hint · `ModifierNodeInspectableProperties` | 3 | 5 | 0 | 5 | Подсказки касаются только Layout Inspector. | `BrowserView` 380 · `Frost` 176 · `HomeGrid` 992 · `KeyFocus` 410 · `Ripple` 31 |
| `ModifierParameter` | 3 | 7 | 3 | 8 | Имена, порядок и значения по умолчанию параметров Modifier. | `EtaImageViewer` 266 · `EtaMobileSheet` 97 · `EtaV4Navigation` 1002 · `Home` 650 · `Inputs` 71, 181 · `Render` 1274, 1319, 1336 · `StoreScreen` 745 |
| `NotShrinkingResources` | 3 | 1 | 0 | 1 | R8 оптимизирует код. Автоудаление ресурсов требует отдельной проверки тем и динамических ссылок. | `build.gradle.kts` 84 |
| `SwitchIntDef` | 3 | 1 | 0 | 1 | Локальный код 11 соответствует ERROR_SERVER_DISCONNECTED. | `Speech` 426 |
| `Typos` | 3 | 1 | 0 | 1 | Турецкое «kelime kelime» означает «слово за словом». | `strings_style (tr)` 108 |
| `UnusedResources` | 3 | 1 | 37 | 0 / 17 | Удалены 37 ключей Eta в 21 наборе ресурсов. `screen_lock_description` отмечен только в Play. Он используется в [службе блокировки FOSS](../app/src/foss/res/xml/screen_lock.xml). | `strings_eta_chat` 6, 28, 40, 42, 47, 52, 98, 100, 101, 103, 109, 119, 121, 122, 156, 159–161, 171, 174, 179, 181, 194, 200, 201, 203, 204, 207, 209, 236, 237, 241, 242, 325 · `strings_eta_surfaces` 18 · `strings_eta_workspace` 6, 24 · `strings_settings` 69 |
| `UsableSpace` | 3 | 2 | 0 | 2 | Консервативная проверка свободного места без расчёта на вытеснение системного кеша. | `Bootstrap` 382 · `ModelFiles` 142 |
| `UseKtx` | 3 | 5 | 20 | 4 | URI, настройки, Bitmap и Canvas в Eta и `WidgetImage` переведены на AndroidX. В `PageCurl` остались ручные операции с Canvas. | `EtaArchiveReader` 98, 194, 200 · `EtaChatActivity` 75 · `EtaChatModel` 432, 1021, 1525, 1674, 1872 · `EtaCodexAuth` 41 · `EtaHomeCapture` 130 · `EtaImageEditing` 39, 191 · `EtaStart` 89 · `EtaSurfaceSettings` 44 · `EtaV4Navigation` 647, 648 · `EtaWorkshopMedia` 72 · `EtaWorkshopPreviewEdit` 51, 91 · `PageCurl` 661, 671, 688, 716 · `WidgetImage` 181 |
| `ViewConstructor` | 3 | 4 | 0 | 4 | Представления создаются программно, конструктор для XML не требуется. | `HallOfFameScreen` 240 · `Keyboard` 258 · `LinuxWindowActivity` 369 · `TerminalView` 178 |

## Kotlin, Gradle и нативный код

В [подписанной сборке WR.66](https://github.com/mishaqp/omalauncherWR/actions/runs/50123174559/job/154550466303) было 465 строк `w: file:`. После объединения повторов по пути, строке, столбцу и сообщению осталось **175 уникальных позиций**, в том числе 154 OML и 21 WR. Сюда входят тесты и Kotlin DSL. Локальные журналы модульных тестов и сборки покрыли 166 из них. Ещё девять позиций модуля OWL видны только в CI.

В WR.66.1 изменён код, вызвавший **17 из 175** сообщений. В основном коде приложения это 8 лишних преобразований в `Canvas`, 2 обращения к значениям, допускающим `null` и 2 проигнорированных результата `runCatching`. Ещё 2 лишних `!!` удалены в тестах Eta, 3 сообщения относились к одному делегату Gradle. По коду остаются **158 позиций из WR.66** (141 OML и 17 WR). Столбец «Осталось» показывает эту оценку. Окончательный список WR.66.1 предстоит сверить по журналу чистой сборки в CI.

При промежуточной компиляции `app/src/main` осталось 135 из 145 позиций. Затем исправлены `LinuxDns` и `StyleScreen`. В механизме обновления FOSS компилятор указал на всегда истинную проверку `activity != null` внутри ветки `if (install)`. Этот повтор убран. В локальном запуске с обоими отчётами lint сообщения `w: file:` не повторились. Из-за инкрементальной компиляции часть кода и тестов не пересобиралась.

| Проверка | Приоритет | OML | WR | Осталось | Разбор | Позиции WR.66 |
|---|---:|---:|---:|---:|---|---|
| Android API | 2 | 5 | 0 | 5 | Устаревшие вызовы для подписи задачи, ввода и запуска через PendingIntent. Нужна проверка на старых API. | `EditorActivity` 26 · `Keyboard` 395, 396, 423 · `Media` 333 |
| Поля Compose | 2 | 8 | 5 | 13 | BasicTextField и преобразования текста. Миграция затрагивает ввод и выделение. | `AppDrawer` 205 · `Components` 191 · `EtaChatComposer` 267 · `EtaSurfaceChat` 264 · `EtaV4Navigation` 1048, 1054×2 · `FileDialogs` 100 · `Folders` 209 · `Inputs` 226, 285×2 · `PromptBar` 304 |
| Gradle DSL | 2 | 3 | 0 | 0 | Делегат `creating` заменён на `sourceSets.create("cli")`. Старый синтаксис удалят в Gradle 10. | `owl/build.gradle.kts` 8×3 |
| KT-70507 | 2 | 1 | 0 | 1 | Скобки слева от присваивания. Риск при обновлении компилятора. | `owl/Program` 125 |
| Nullability | 2 | 15 | 1 | 14 | 14 обращений в тестах. В Linux запись `etc/resolv.conf` теперь требует наличия родительского каталога. Eta отклоняет ответ Codex без политики подтверждения. | `AgentsTest` 55, 92, 103, 104, 106, 109, 112, 114 · `EtaLocalCodexProtocol` 628 · `HostNative` 23 · `LinuxDns` 47 · `OmarchyReleaseTest` 78, 94 · `OwlCheckScriptTest` 23, 42 · `ThemeDirsTest` 22 |
| Coroutines | 2 | 1 | 0 | 1 | flatMapLatest для обновления меню OWL требует явного согласия на экспериментальный API. | `WidgetServices` 275 |
| runCatching | 2 | 76 | 12 | 86 | Результат не читается. Подробнее ниже. | `AirPods` 179, 204, 231, 278 · `AskPermission` 102, 110 · `Bootstrap` 372, 489, 558 · `Clipboard` 156 · `ComputerLink` 209, 706 · `DeviceSync` 212, 260, 271, 297 · `EtaArchTools` 285, 286 · `EtaAttachmentLoader` 155, 156 · `EtaCodexAuth` 192, 195 · `EtaConversationArchive` 504, 505, 508, 509 · `EtaHomeCapture` 95 · `EtaWorkspaceOwl` 144 · `FontFilesCache` 28 · `Gestures` 300 · `GuestThemeConfig` 62, 137 · `LauncherData` 51 · `LinuxScreen` 268 · `MainActivity` 144 · `Market` 377 · `Media` 307 · `Notifications` 97, 103, 110 · `Parakeet` 97 · `PermissionsScreen` 78, 161, 223, 225 · `PhoneBridge` 98, 134 · `PhoneCalendar` 73 · `PhoneCalls` 100, 282, 283, 300 · `PhoneFolders` 131 · `PhoneLocation` 97, 102 · `PhoneSms` 103, 130, 148 · `Previews` 168 · `ProcShim` 80 · `ProcessTree` 24, 26, 44 · `Proot` 253 · `SherpaVoice` 75, 109, 261, 262 · `StyleScreen` 320 · `SystemUpdates` 130 · `TerminalLook` 105 · `ThemeStore` 336 · `VoiceScreen` 248 · `VoiceSession` 257, 533, 628, 639, 643, 956 · `VoipCalls` 210 · `Volume` 213 · `WidgetEngine` 493, 497, 625, 1069, 1092, 1120 · `owl/ShaderCost` 35 |
| java.lang.Object | 3 | 4 | 0 | 4 | Мониторы JVM с wait/notify в Linux. | `AudioBridge` 36, 65 · `ProcShim` 42 · `SessionBus` 23 |
| LazyGrid | 3 | 2 | 0 | 2 | API предзагрузки сетки магазина устарел. | `StoreScreen` 325×2 |
| Locale | 3 | 7 | 0 | 7 | Конструкторы языка и региона помечены устаревшими. | `AnnouncementsTest` 48 · `AppLanguage` 142 · `HallOfFameTest` 43 · `Speaker` 200, 206 · `Speech` 351 · `StoreLanguageTest` 14 |
| Избыточные выражения | 3 | 25 | 2 | 17 | Проверки null, приведения типов, преобразования чисел и Unit как тело цикла. | `AgentLink` 457 · `AnnouncementsTest` 40 · `Canvas` 698×4, 704×4 · `Compositor` 214 · `EtaArchivePagesTest` 105 · `EtaDiagnosticsTest` 343 · `GuestFs` 114 · `HomeGrid` 589 · `StepCounter` 123, 124 · `Versioned` 35, 36 · `VoiceSession` 600, 603 · `Volume` 115 · `WebSocket` 163 · `WidgetInstance` 399 · `owl/LangTest` 552, 1749, 1752 |
| Другие результаты | 3 | 7 | 1 | 8 | Вычисления с побочными эффектами. В Eta вызов getOrThrow проверяет успешность сохранения. | `EtaChatModel` 1518 · `GuestFs` 177 · `Images` 43 · `MeshNativeOutOfMemoryTest` 55 · `PhoneCalls` 112 · `StoreScreen` 1041, 1129 · `owl/Compiler` 1373 |

Среди 88 вызовов `runCatching` в WR.66 выделяются следующие группы.

- Завершение процессов, снятие подписок, закрытие потоков и освобождение аудиоустройств. Ошибка вторичной очистки не должна перекрывать основное исключение.
- Сохранение и восстановление файлов. При откате публикации OWL Eta проверяет содержимое и прикрепляет ошибки удаления к исходному исключению. В `StyleScreen` восстановление штатного файла выполняется атомарно, ошибка выводится в интерфейсе. В архиве после фиксации индекса возможны оставшиеся файлы при сбое удаления. Стоит проверять их при нехватке места.
- Запуск системных экранов и дополнительные действия OWL. Некоторые ошибки остаются без обратной связи, например при недоступности конкретного системного экрана. Автоматически повторять эти операции нельзя.
- Кеши, обнаружение устройств, проверка и обновление виджетов. При сбое записи последующих данных может не быть до следующего успешного обновления.

### Сообщения инструментов сборки

Отдельно проверены сообщения без префикса `w: file:`.

- AGP трижды отметил дублирование `android:extractNativeLibs` в манифесте. В WR.66.1 упаковкой JNI управляет `useLegacyPackaging` в Gradle. В итоговых манифестах обеих отладочных сборок сохранилось `android:extractNativeLibs="true"`.
- В WR.66 два запуска Gradle сообщили об устаревших возможностях перед Gradle 10 и экспериментальном `android.r8.threadPoolSize=1`. Сам параметр ограничивает параллелизм сборки. В WR.66 предупреждений R8 о пропавших классах не было. В локальном прогоне WR.66.1 после изменения `owl/build.gradle.kts` предупреждение Gradle 10 не повторилось. Сообщение об экспериментальном параметре осталось. Локальная сборка Debug не запускает оптимизацию R8. Проверка R8 и подписания APK требует журнала [релизной сборки](../.github/workflows/oml-arm64.yml) WR.66.1.
- В WR.66 JDK предупредил о вызовах `System.load` в HostNative дважды и `System.loadLibrary` в Conscrypt из apksigner один раз. В WR.66.1 предупреждение о доступе к нативному коду повторилось у `HostNative` на JVM тестов. В локальном журнале нативных тестов нет предупреждений компилятора C.

## Что проверить дальше

1. При изменениях сети и разрешений в первую очередь проверить отказ при неверном отпечатке TLS и обработку системных событий на API 29–32, где нет флага `RECEIVER_NOT_EXPORTED`.
2. Из оставшихся `runCatching` начать с записи файлов и восстановления после ошибок. Отдельно проверить ввод и выделение при миграции полей Compose и совместимость старых Android API.
3. Для релиза сверить Kotlin, R8 и подпись по CI. При обновлении компилятора проверить `KT-70507` в OWL. Косметические правки Compose можно делать при следующем изменении соответствующих экранов.

## Воспроизведение

В отдельных чистых копиях WR.66 и WR.66.1 подготовить зависимости по [AGENTS.md](../AGENTS.md). Команды ниже рассчитаны на Bash. Кеш и инкрементальная компиляция могут скрыть часть повторных сообщений.

```bash
set -o pipefail
log=$(mktemp)
./gradlew --console=plain --warning-mode all --no-build-cache --rerun-tasks \
  :owl:test :app:testFossDebugUnitTest :owl:owlJar :app:assembleFossDebug \
  :app:lintFossDebug :app:lintPlayDebug 2>&1 | tee "$log"
grep '^w: file:' "$log" | sort -u | wc -l
grep -E ':[0-9]+: (Warning|Hint|Error):' app/build/reports/lint-results-{foss,play}Debug.txt
git diff --unified=0 c4b3b4aa 5100e789 -- app owl
```

Для [WR.66](https://github.com/mishaqp/omalauncherWR/commit/5100e789cf6179ebce488c4593643bf7c2c6bc8c) строки из добавленной части блоков diff отнесены к WR. Остальные отнесены к [OML](https://github.com/SimonSchubert/omalauncher/commit/c4b3b4aa2d4d356571f8fbbc52682cb375152abf). Сообщения lint между версиями сопоставлены по файлу, правилу, уровню и тексту с учётом повторов и сдвига строк. В WR.66.1 новые строки обновления отнесены к WR.
