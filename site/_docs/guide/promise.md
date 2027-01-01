---
title: What 1.0 promises
---
# What 1.0 promises

- **Your app keeps compiling and linking** through every 1.x release. A check compares each release with the one before.
- **Three places may change in a minor release:** `thicket.renderer.spi`, which is for writing a renderer, and the two
  kinds of `testing` package that read a platform's own controls (`thicket.renderer.gtk.testing`, `….apple.testing`,
  `….android.testing`).
- **How a control looks is the platform's,** and changes when the platform does.

The whole of it is in [docs/14](https://github.com/rleibman/thicket/blob/main/docs/14-releasing.md), and what changed in
each release in the [changelog](https://github.com/rleibman/thicket/blob/main/CHANGELOG.md).
