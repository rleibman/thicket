---
title: Talking to a server
---
# Talking to a server

With [sttp](https://sttp.softwaremill.com/), which has a backend for each platform in Thicket.

{{show Server.scala}}

| Platform | Library | Backend |
|---|---|---|
| Android | `thicket-http-android` | `AndroidHttpBackend()`, and the `INTERNET` permission in the manifest |
| iPhone, Mac | `thicket-http-apple` | `URLSessionBackend()` |
| Linux | `thicket-http-gtk` | `LibcurlBackend()` |

- **Say it in the user's words.** `No connection.` helps; an exception's name does not.
- **In a test:** sttp's own `SyncBackendStub` answers in place of the server.
