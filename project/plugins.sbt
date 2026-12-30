////////////////////////////////////////////////////////////////////////////////////
// Common stuff
addSbtPlugin("com.github.sbt" % "sbt-git"       % "3.0.0")
addSbtPlugin("com.github.sbt" % "sbt-header"    % "5.11.0")
addSbtPlugin("com.eed3si9n"   % "sbt-buildinfo" % "0.14.0")
addSbtPlugin("org.scalameta"  % "sbt-scalafmt"  % "2.6.2")

addSbtPlugin("org.portable-scala" % "sbt-scalajs-crossproject"      % "1.4.0")
addSbtPlugin("org.portable-scala" % "sbt-scala-native-crossproject" % "1.4.0")
addSbtPlugin("org.scala-js"       % "sbt-scalajs"                   % "1.22.0")
addSbtPlugin("org.scala-native"   % "sbt-scala-native"              % "0.5.13")
addSbtPlugin("org.scoverage"      % "sbt-scoverage"                 % "2.4.5")
addSbtPlugin("com.github.sbt"     % "sbt-pgp"                       % "2.4.0")
addSbtPlugin("com.typesafe"       % "sbt-mima-plugin"               % "1.2.1")
