---
title: A reminder
---
# A reminder

A notification in five minutes, also when the app is closed by then.

{{show Reminder.scala}}

- **Ask when it is needed,** not when the app starts. A person who sees what it is for says yes more often, and iOS only
  lets you ask once.
- **Which one was opened:** `notices.onOpen(id => …)`, listened to as the app starts.
- **What to declare:** several lines on Android and nothing on iPhone, in the
  [library's README](https://github.com/rleibman/thicket/tree/main/modules/notifications).
- **On Linux** a notification to come is shown only while the app runs.
