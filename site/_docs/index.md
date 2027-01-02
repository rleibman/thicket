# Thicket

Apps for Android, iPhone, Linux and Mac, written once in Scala 3, with each platform's own buttons, lists and title
bars.

```scala
import thicket.core.AppRoot
import thicket.core.dsl.*
import thicket.signals.Var

def counter(): AppRoot = {
  val count = Var(0)
  AppRoot(
    "Counter",
    Column(spacing = 12, padding = 16)(
      Label(count.map(n => s"Clicked $n times")),
      Button("Click me")(count.update(_ + 1))
    ).safeArea()
  )
}
```

That is a whole app. `count` holds a value, `count.map` follows it, and only the label changes when you click.

**Start here**

- [Your first app](guide/getting-started.md): one template for each platform.
- [How it works](guide/how-it-works.md): signals, elements and effects, in ten minutes.
- [The cookbook](cookbook/index.md): signing in, lists that load, screens, settings, a database and more, each with a
  test.

**When you have an app**

- [Testing a screen](guide/testing.md) without a phone or a window.
- [Google Play](publish/android.md), [the App Store](publish/iphone.md), [Linux and Mac](publish/desktop.md).
- [Moving from 0.6 to 1.0](guide/moving-to-1.0.md).

The samples are compiled when this site is built, all but the few that only one platform has. The cookbook's are also run,
by the tests beside them.
