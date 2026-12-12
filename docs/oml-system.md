# OML system integration

The FOSS APK contains both the launcher and a modern libxposed module. Open
**Settings → System integration** in OML. All additional actions are opt-in.
The Play variant does not include Shizuku, libxposed, the new settings panel
or the accessibility service.

## Choosing access

| Feature | What to enable | What to expect |
| --- | --- | --- |
| Recent apps, notifications and quick settings | Assign a swipe or double tap on home and enable OML in Android Accessibility | Android handles the requested action. The service requests no events or screen contents. |
| Windowed launch | Enable opening in a window, then hold a pinned Android app | OML offers launch bounds on devices advertising freeform window management. The firmware may choose full screen. |
| Status bar clock | Enable OML in a modern LSPosed implementation supporting API 101+ and remote preferences. Select System UI. | Allow a System UI scope request if offered. Choose bold time and/or a short date. On some devices a reboot is required to load the module. |
| Wi-Fi and Bluetooth | Use the buttons under System controls | By default Android settings open. With an active provider and direct control enabled, OML requests the change and checks the resulting state. |
| Force stop | Connect a provider and enable force stop | Hold a pinned user app in the current profile, then confirm. Unsaved data can be lost. |

LSPosed is a separate framework. OML cannot activate itself. Only
`com.android.systemui` is listed in the module scope. API 102 can report
that the module loaded. A load report cannot establish that the ROM uses
the supported clock implementation. OML leaves incompatible clocks alone.
Home gestures use Android's accessibility actions. The system launcher
continues to own the recents animation and system-wide navigation.

## Permissions and recovery

For direct controls and force stop, start Shizuku 13+ or choose Root on a
rooted phone. The access screen checks availability without running su.
Choose one provider and confirm the request in its manager. Selection lasts
for the current launcher process. Changing providers requires disconnecting.
OML never retries a refused command with a more privileged provider.

**The manager grants access to the app identity.** This includes code
running under the same Android UID in the Linux environment. Only grant
access if you trust that code. Prefer a temporary grant. The launcher UI
exposes a fixed set of actions and does not add a command interface to OWL
or Eta. This limit cannot isolate other processes sharing the UID.

1. To suspend the new features, switch on **Safe mode**. This restores the
   underlying home gesture bindings, disconnects the local provider and
   requests that the clock effects be disabled. Turning it off restores
   preferences. Reconnect a provider manually to run privileged actions.
2. To revoke access, use the relevant manager. If clock synchronization
   fails or System UI misbehaves, disable OML in LSPosed and reboot. Turn
   off the accessibility service in Android settings if no longer needed.
3. Refresh diagnostics after a service or firmware change. The activity
   log holds the latest 20 action results in memory. It omits command
   output and package names. System integration preferences are excluded
   from Android cloud backup and device transfer.

## Physical device checks

- Use an APK signed with the existing [OML certificate](oml-release-signing.md).
  Update in place and verify pages, pinned apps, gestures, widgets and chat
  history before granting anything.
- Test each home gesture on an empty area. Check horizontal paging and
  short swipes. Test with the service off and again with safe mode on.
- Check window availability and actual launch on the installed HyperOS.
- Test the clock options individually and together. Check a minute change,
  notification overlap and return to normal after disabling the options.
- Try refusing access, disconnecting during a request and revoking a grant.
  Check each radio against Android settings and restore its previous state.
  Avoid disconnecting Wi-Fi while relying on wireless debugging.
- Cancel force stop once. Test confirmation with a disposable user app
  without unsaved changes. Verify that system apps and OML lack the action.
