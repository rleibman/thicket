# The app lock, and the device's owner

`thicket.device`, part of [`thicket-services`](../README.md): asking whoever holds the device to show
that it is theirs, and a lock for the app made from that.

## `OwnerCheck`

```scala
check.ask("Send the money")(ok => if ok then send())
```

The platform's own prompt: a fingerprint, a face, or the PIN, pattern, passcode or password. The app
hears only whether they passed.

| Platform | Use | What is shown | The app declares |
|---|---|---|---|
| Android 11 and later | `AndroidOwnerCheck(context)` | `BiometricPrompt` | `USE_BIOMETRIC` in the manifest; nobody is asked for it |
| Android 8 to 10 | `AndroidOwnerCheck(context)` | the system's lock screen | the same |
| iOS | `AppleOwnerCheck` | Face ID or Touch ID, else the passcode | `NSFaceIDUsageDescription` in `Info.plist` |
| macOS | `AppleOwnerCheck` | Touch ID, a paired watch or the account's password | nothing |
| GTK | `OwnerCheck.unavailable(reason)` | nothing | |

- What the app must declare and has not throws `IllegalStateException`, naming it.
- `availability` is `Unavailable` on a phone with no screen lock. The user can change that at any
  time, so look each time.
- It says who is there and protects nothing by itself. What must be unreadable without the owner
  belongs in a key that the platform guards; Thicket's [`Secrets`](secrets.md) does not ask for them.

## `AppLock`

```scala
object Lock {
  lazy val app = AppLock(check, lifecycle, on = preferences.getBoolean("lock").getOrElse(false))
}

Lock.app.askByItself("Open your records")

Show(Lock.app.locked)(Button("Unlock")(Lock.app.unlock("Open your records")(_ => ())))
Show(Lock.app.locked.map(!_))(records)

// In the settings: asks first, either way.
Lock.app.turn(on, "Change the lock")(ok => if ok then preferences.putBoolean("lock", on))
```

- It opens locked, and locks again after five minutes out of sight (`after`).
- **One for the process.** A new one is locked, so one made in `createApp` asks at every rotation.
- `askByItself` asks whenever the app comes into sight locked. A prompt the user cancelled does not
  come back until they have been elsewhere, so keep the button.
- **If the phone loses its screen lock** nothing can open the app: `check.availability` says so. Offer
  to erase what the app keeps, and then call `forget()`.
- It covers the screen and not the data, and [`ScreenPrivacy`](leaving.md) is what keeps the content
  out of the app switcher.

`FakeOwnerCheck` (`thicket.device.testing`) has a prompt the test answers and a clock it sets.

## How it is checked

- `AppLockSpec`: when it locks, when it asks, prompts that cover the app, answers that come late.
- **Android gallery:** with no screen lock, then with a PIN set for the run and typed into the system's
  prompt: cancelled, passed, left and back, and turned off. Android 8 to 10's lock screen was not run.
- **iOS gallery:** the same with the simulator's Face ID. The passcode was not tried.
- **macOS gallery:** only whether it could ask: the prompt would be for whoever owns the Mac.
