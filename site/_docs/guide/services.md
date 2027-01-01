---
title: The device
---
# The device

What a phone or computer can do for your app. Each platform's library brings its own version, and the app takes the
part that is the same everywhere. So a screen can be tested with a stand-in, and on a platform that lacks something,
`availability` says so.

| You want | Library | Look at |
|---|---|---|
| Settings and files | `thicket-services` | [[thicket.storage.Preferences]], [[thicket.storage.AppDirs]] |
| To keep a password or token | `thicket-services` | [[thicket.secrets.Secrets]] |
| Photos and documents the user picks | `thicket-services` | [[thicket.pickers.Photos]], [[thicket.pickers.Documents]] |
| To copy, and to share | `thicket-services` | [[thicket.clipboard.Clipboard]], [[thicket.share.Share]] |
| A lock with a fingerprint, face or PIN | `thicket-services` | [[thicket.device.AppLock]] |
| To know if there is a connection | `thicket-services` | [[thicket.device.Network]] |
| To finish a save after the user leaves | `thicket-services` | [[thicket.device.BackgroundWork]] |
| Notifications | `thicket-notifications` | [[thicket.notifications.Notifications]] |
| A database | `thicket-sqlite` | [[thicket.sqlite.Sqlite]] |
| The camera | `thicket-camera` | [[thicket.camera.Camera]], [[thicket.camera.preview.CameraPreview]] |
| Where the device is | `thicket-location` | [[thicket.location.Location]] |
| How it moves | `thicket-motion` | [[thicket.motion.Motion]] |
| To talk to a server | `thicket-http-android`, `-apple`, `-gtk` | [Talking to a server](../cookbook/server.md) |

An app depends on the platform's own, such as `thicket-services-android`, which brings the shared part with it.

What each needs in the manifest or `Info.plist`, and how the platforms differ, is in
[each library's README](https://github.com/rleibman/thicket/tree/main/modules).
