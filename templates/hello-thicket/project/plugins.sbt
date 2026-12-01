// One plugin. It brings sbt-scala-native with it, and the Thicket dependencies and GTK link
// settings come with `enablePlugins(ThicketGtkPlugin)` in build.sbt.
//
// `THICKET_VERSION` is what `bin/verify-getting-started.sh` sets, so this template is checked
// against the working tree rather than going stale next to it. A plugin version cannot be read
// from build.sbt, so it is named here as well as there.
addSbtPlugin("net.leibman" % "sbt-thicket" % sys.env.getOrElse("THICKET_VERSION", "0.3.0"))

// Needed when testing a locally-published sbt-thicket (e.g. when THICKET_VERSION points at a publishLocal build).
resolvers += Resolver.defaultLocal
