---
title: For everyone
---
# For everyone

The controls are the platform's own, so VoiceOver, TalkBack and Orca know what each one is, and text follows the size
the user chose. What is left to you is to say what things are *for*:

```scala
import thicket.core.Element
import thicket.core.dsl.*
import thicket.renderer.{ImageSource, TextRole}
import thicket.signals.Var

def recipe(photo: ImageSource, flourish: ImageSource, hide: Var[Boolean]): Element =
  Column(spacing = 8)(
    Label("Leek soup", style = TextRole.Title), // a heading already
    Label("Ingredients", style = TextRole.Caption).heading,
    Toggle(hide)(hide.set).accessibleLabel("Hide what is done"),
    Image(photo).accessibleLabel("The finished soup"),
    Image(flourish).accessibleLabel("") // decoration: passed over
  )
```

- **Headings** are what people jump between.
- **`assert(screen.unnamed.isEmpty)`** in a test finds what you forgot.
- **Large text:** try your app with the largest size. A `Row` of four buttons no longer fits. With `wrap = true`
  it goes on to another line.
- **Right-to-left** languages mirror by themselves. On Android the app must say `android:supportsRtl="true"` in its
  manifest, as the template does.
- **Listen to it.** Turn the screen reader on and use your app with your eyes closed for five minutes.
