---
title: Testing a screen
---
# Testing a screen

`TestScreen` holds a screen in memory, and a test reads and uses it as a person would. It is in `thicket-core`, needs no
phone or window, and works with any test library.

```scala
import thicket.core.dsl.*
import thicket.signals.Var
import thicket.testing.TestScreen

def profileTest(): Unit = {
  val saved = Var("")
  val name = Var("")
  val screen = TestScreen(
    Column()(
      TextField(name, placeholder = "Name")(name.set),
      Button("Save", enabled = name.map(_.nonEmpty))(saved.set(name.now)),
      Label(saved.map(n => s"Saved $n"))
    )
  )
  assert(!screen.isEnabled("Save"))
  screen.typeText("Name", "Ann")
  screen.tap("Save")
  assert(screen.shows("Saved Ann"))
  assert(screen.unnamed.isEmpty) // everything has a name for a screen reader
  screen.close()
}
```

- **Names:** a control is found by the text on it, a field by its placeholder, and a switch or slider by its
  `accessibleLabel`.
- **What a person couldn't do fails,** such as pressing a button that is turned off or behind an alert. The message
  lists what is on the screen.
- **A whole app:** `TestScreen.app(navHost)` has its title, its title bar's actions, `back()` and links, with
  `follow("myapp://recipe/7")`.
- **What loads:** `screen.waitUntil(screen.shows("Loaded"))`.
- **One at a time:** signals belong to one thread, so don't run these tests in parallel with each other.

The services have stand-ins too, in each one's `testing` package: `MemoryPreferences`, `FakePhotos`, `FakePermissions`,
`FakeNotifications` and so on. [The cookbook](../cookbook/index.md) uses them.

Only a phone or a window shows layout, colours and the keyboard, so look at the app there before you ship it.
