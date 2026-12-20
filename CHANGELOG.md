# Changelog

## Unreleased

- On Android, ignore withdrawn keyboard openings during a rapid close and reopen.
- Deliver corrected keyboard motion before layout so a main-thread spacer can follow the native panel in the same frame.

## 0.2.0

- Add `KeyboardStickyView` for native keyboard-following layout on Android API 30+ and iOS 15+.
- Expose per-view keyboard height and opening progress through `bindkeyboardmotion`.
- On Android, preserve the current panel position when the keyboard animation reverses. Smooth late inset changes and use early confirmed docked-keyboard geometry when available on API 35+.
- On iOS, follow interactive dismissal using the attached display's refresh cadence.

## 0.1.0

- Report safe-area insets and keyboard overlap per Lynx view on Android and iOS.
- Expose reactive ReactLynx hooks, CSS variables and `SafeAreaView` for layouts that account for system bars and the keyboard.
- Support system-bar visibility and icon style on Android.
- Measure Android insets against the decor view when the Lynx view shares its root, including after the keyboard closes.

See the [compatibility matrix](./docs/compatibility.md) for the Sparkling host requirements and verification scope.
