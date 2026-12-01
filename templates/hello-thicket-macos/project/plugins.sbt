// One plugin. It brings sbt-scala-native with it; the Thicket dependencies, the AppKit link
// settings and the Swift shim come with `enablePlugins(ThicketMacPlugin)` in build.sbt.
//
// `THICKET_VERSION` is what `bin/verify-getting-started-apple.sh` sets, so this template is
// checked against the working tree rather than going stale next to it.
addSbtPlugin("net.leibman" % "sbt-thicket" % sys.env.getOrElse("THICKET_VERSION", "0.3.0"))

// Needed when testing a locally-published sbt-thicket (e.g. when THICKET_VERSION points at a publishLocal build).
resolvers += Resolver.defaultLocal
