---
title: Several screens
---
# Several screens

A list, a note and an editor, with the platform's own title bar and Back.

{{show Screens.scala}}

- **Each screen is a case of `Route`,** and the compiler tells you if you forget one.
- **`links`** gives each screen an address. A link such as `mynotes://note/2` then opens it, and a phone that closed the
  app in the background opens it again where the user was. What to declare on each platform is in the
  [README](https://github.com/rleibman/thicket#links-to-your-app-and-keeping-its-place).
- **An alert is on the screen while its `Show` is true.** It can be dismissed without choosing, so the last part turns
  it off too.
- **The editor works on a draft,** so going Back throws the change away and Save keeps it.
