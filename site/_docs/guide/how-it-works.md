---
title: How it works
---
# How it works

There are three ideas: signals hold what can change, elements say what is on the screen, and effects do the slow work.

## Signals

A `Var` holds a value. A `Signal` follows one or more of them. What is on the screen follows signals, so changing a
`Var` is all it takes to change the screen.

```scala
import thicket.signals.{Owner, Signal, Var}

final case class Item(name: String, done: Boolean)

def totals(items: Var[Seq[Item]])(using Owner): Signal[String] = {
  val done = items.map(_.count(_.done))
  Signal.computed(s"${done()} of ${items().size} done")
}
```

- **`map`** makes a signal from one other. It keeps nothing, so it needs no cleaning up.
- **`Signal.computed`** reads as many as you like, with `()`, and remembers the answer. It belongs to an `Owner`, and
  stops when that owner does. Each screen and each app has one, and passes it along by itself.
- **`now`** reads a value once, without following it: right in a button's code, wrong in a `computed`.
- **On one thread:** signals belong to the UI thread. To change one from elsewhere, use `UiThread.run(() => …)`.
  Only a `Var`'s `now` can be read anywhere.

## Elements

An element describes a part of the screen. It is built once; signals keep it current. So an `if` around an element is
decided once and for all. For parts that come and go, say so:

```scala
import thicket.core.Element
import thicket.core.dsl.*
import thicket.signals.Var

final case class Item(id: Int, name: String)

def shopping(items: Var[Seq[Item]], tab: Var[Int]): Element =
  Column(spacing = 8)(
    Show(items.map(_.isEmpty))(Label("Nothing to buy.")),            // there, or not
    Switch(tab)(t => if t == 0 then Label("All") else Label("Done")), // one of several
    LazyColumn(items, key = (i: Item) => i.id)(i => Label(i.map(_.name))) // one for each
  )
```

- **The `key`** tells the rows apart. When the list changes, a row whose key is still there keeps its place, its focus
  and its text; only what changed is touched.
- **`LazyColumn` or `ForEach`:** a `LazyColumn` scrolls and only has the rows you can see, so it takes ten thousand.
  `ForEach` is for a few, inside a `Column`.
- **A `LazyColumn` fills the space it is given,** so give it some: `.grow` in a `Column`.

## Laying things out

`Column`, `Row`, `Grid` and `ZStack` place what is in them. `spacing` is between the parts, `padding` is around them.
A `Row(wrap = true)` goes on to another line when its parts don't fit.
`.grow` takes what is left over, and `Spacer()` is an empty part that does. `Scroll` lets its content be longer than the
screen. `.safeArea()` on the outside keeps an app clear of a phone's notch and bars.

There are no widths and heights in pixels, as text can be large or small and a screen is any size.

## Colours and text

You say what something is for, and the platform chooses how that looks, in light and dark, and for people who need more
contrast.

```scala
import thicket.core.{ColorRole, Element, Rgb, Theme}
import thicket.core.dsl.*
import thicket.renderer.{Emphasis, TextRole}

def brand(): Unit = Theme.install(Theme.platform.withColor(ColorRole.Accent, Rgb(0x2e, 0x6f, 0x40)))

def about: Element =
  Column(spacing = 4)(
    Label("Leek soup", style = TextRole.Title),
    Label("40 minutes", emphasis = Emphasis.Secondary),
    Button("Throw it away", role = ColorRole.Danger)(())
  )
```

Install a theme before the app starts.

## Effects

Reading a file or asking a server must not hold up the screen. With `thicket-effect-zio`, a ZIO effect becomes a signal
that is loading, failed or done, and the compiler makes you say what each looks like:

```scala
import thicket.core.{Element, RemoteData}
import thicket.core.dsl.*
import thicket.effect.zio.*
import thicket.signals.Owner
import zio.IO

def profile(name: IO[String, String])(using UiRuntime[Any], Owner): Element =
  Switch(name.asSignal) {
    case RemoteData.Loading     => Spinner()
    case RemoteData.Failed(why) => Label(why)
    case RemoteData.Done(n)     => Label(s"Hello, $n")
  }
```

- **`asSignal`** is for a screen that loads once. For a list that is changed and reloaded, keep the list in a `Var`, as
  in [A list that loads](../cookbook/list.md), or the whole list is built again each time.
- **`launch`** runs an effect for what it does, and **`launchThen`** gives you its result on the UI thread, where you may
  change signals: `save.either.launchThen { … }`. If it can fail, it asks for an `ErrorPresenter`, so an error can't go
  unseen.
- **Leaving the screen stops them.** An effect belongs to the screen's `Owner`.

You don't need ZIO. Any library will do, as long as it goes through `UiThread.run` to change a signal.
