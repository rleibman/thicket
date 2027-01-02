---
title: Settings
---
# Settings

Kept in the platform's own place, and there the next time.

{{show Settings.scala}}

Each platform has its own `Preferences`, from `AndroidStorage(context)`, `GtkStorage(appId)` or `AppleStorage(bundleId)`. A test
uses `MemoryPreferences()`. Passwords and tokens go in [[thicket.secrets.Secrets]] instead.
