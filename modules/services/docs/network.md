# The connection

`thicket.device.Network`, part of [`thicket-services`](../README.md).

```scala
Show(network.state.map(!_.isOnline))(Label("No connection. We'll try again when there is one."))
```

`state` is a `Signal[Connection]`: `Offline`, or `Online(metered)`. Metered means the user may be paying
for the data or has asked apps to use less of it: put off what is large and can wait.

| Platform | Use | From | Metered |
|---|---|---|---|
| Android | `AndroidNetwork(context)` | the default network's callback | what Android says: mobile data, or Wi-Fi marked so |
| iOS, macOS | `AppleNetwork` | `NWPathMonitor` | cellular, a personal hotspot, Low Data Mode |
| GTK | `GtkNetwork` | `GNetworkMonitor` | what NetworkManager says; without it, never |

- **Online means there is a network to try, not that a server answers.** A hotel's sign-in page and a
  router without the internet are online. Try the request and handle its failure.
- **Android needs a line in the manifest;** nobody is asked for it. Without it the first use throws, and
  says what to add:

  ```xml
  <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
  ```

`FakeNetwork` (`thicket.device.testing`) is set by the test.

## How it is checked

- **Android gallery:** aeroplane mode, on and off.
- **Apple galleries:** the real connection at the start; the changes are fed in where `NWPathMonitor`
  would report them, because a simulator has the Mac's own connection.
- **GTK gallery:** the real connection at the start. By hand (2026-12-29, GLib 2.88), against a stand-in
  for NetworkManager on a private bus: started with no network, then connected and metered, and the
  section followed.
