/*
 * Copyright 2026 Roberto Leibman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package thicket.sbt

import sbt.*
import sbt.Keys.{dependencyClasspath, fileConverter, libraryDependencies, target}
import scala.scalanative.sbtplugin.ScalaNativePlugin
import scala.scalanative.sbtplugin.ScalaNativePlugin.autoImport.nativeConfig
import thicket.sbt.ThicketGtkPlugin.autoImport.thicketVersion
import thicket.sbt.buildinfo.BuildInfo

/** The Swift shim, unpacked from the published `thicket-renderer-apple` jar.
  *
  * An Apple app needs `libthicketapple.a` as well as Scala artefacts: the renderer's `sui_*` symbols are Swift, built
  * by a shell script in Thicket's repository, and they stay undefined until that archive is linked in. Thicket's build
  * puts both slices and the headers inside the renderer's jar at package time (#41), under `thicket-apple/`; this finds
  * that jar on the resolved classpath and unpacks them into `thicket-apple/` under the project's sbt `target` (which in
  * sbt 2 is below `target/out/`, so ask `print thicketAppleShim` rather than assume), and nothing outside the
  * dependency graph has to be cloned or built.
  */
object ThicketAppleShim {

  /** `thicket-apple/` under `into`, holding `macos/`, `ios-sim/`, `ios/` (an iPhone) and `include/`. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): File = {
    val jar = classpath
      .find(_.getName.startsWith("thicket-renderer-apple"))
      .getOrElse(
        sys.error(
          "thicket-renderer-apple is not on the classpath, so there is no Swift shim to link. " +
            "Enable ThicketMacPlugin or ThicketIosPlugin, which add it."
        )
      )
    IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-apple/")))
    val dir = into / "thicket-apple"
    if !(dir / "include" / "thicket_apple.h").exists then
      sys.error(s"$jar has no Swift shim in it. It was published without one — by a Thicket older than #41?")
    dir
  }

  val unpackTask: Def.Initialize[Task[File]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

  def dependencies(version: String): Seq[ModuleID] =
    Seq(
      BuildInfo.organization % "thicket-core_native0.5_3"           % version,
      BuildInfo.organization % "thicket-renderer-apple_native0.5_3" % version
    )

}

/** `thicket-http-apple`'s Swift library, unpacked from its jar when an app depends on it (#90).
  *
  * Optional, unlike the renderer's shim: an app that does not use HTTP does not depend on `thicket-http-apple`, and
  * then nothing is unpacked and nothing is linked. The jar carries `thicket-http-apple/` with `macos/`, `ios-sim/`,
  * `ios/` and `include/`, put there at package time like the renderer's.
  */
object ThicketHttpApple {

  /** `thicket-http-apple/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-http-apple")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-http-apple/")))
      val dir = into / "thicket-http-apple"
      if !(dir / "include" / "thicket_http.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** `thicket-device-apple`'s Swift library, unpacked from its jar when an app depends on it (#114). Optional, like
  * [[ThicketHttpApple]]: the jar carries `thicket-device-apple/` with `macos/`, `ios-sim/`, `ios/` and `include/`.
  */
object ThicketDeviceApple {

  /** `thicket-device-apple/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-device-apple")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-device-apple/")))
      val dir = into / "thicket-device-apple"
      if !(dir / "include" / "thicket_device.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** `thicket-motion-ios`'s Swift library, unpacked from its jar when an iOS app depends on it (#120). Optional, like
  * [[ThicketDeviceApple]]; iOS only, since macOS has no `CMMotionManager`: the jar carries `thicket-motion-ios/` with
  * `ios-sim/`, `ios/` and `include/`.
  */
object ThicketMotionIos {

  /** `thicket-motion-ios/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-motion-ios")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-motion-ios/")))
      val dir = into / "thicket-motion-ios"
      if !(dir / "include" / "thicket_motion.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** `thicket-camera-apple`'s Swift library, unpacked from its jar when an iOS app depends on it (#129). Optional, like
  * [[ThicketMotionIos]]; iOS only, since macOS has no camera screen: the jar carries `thicket-camera-apple/` with
  * `ios-sim/`, `ios/` and `include/`.
  */
object ThicketCameraApple {

  /** `thicket-camera-apple/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-camera-apple")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-camera-apple/")))
      val dir = into / "thicket-camera-apple"
      if !(dir / "include" / "thicket_camera.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** `thicket-pickers-apple`'s Swift library, unpacked from its jar when an app depends on it (#125). Optional, like
  * [[ThicketDeviceApple]]: the jar carries `thicket-pickers-apple/` with `macos/`, `ios-sim/`, `ios/` and `include/`.
  */
object ThicketPickersApple {

  /** `thicket-pickers-apple/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-pickers-apple")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-pickers-apple/")))
      val dir = into / "thicket-pickers-apple"
      if !(dir / "include" / "thicket_pickers.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** `thicket-camera-preview-apple`'s Swift library, unpacked from its jar when an app depends on it (#148). Optional,
  * like [[ThicketPickersApple]]: the jar carries `thicket-camera-preview-apple/` with `macos/`, `ios-sim/`, `ios/` and
  * `include/`.
  */
object ThicketCameraPreviewApple {

  /** `thicket-camera-preview-apple/` under `into`, or `None` when the module is not on the classpath. */
  def unpack(
    classpath: Seq[File],
    into:      File
  ): Option[File] =
    classpath.find(_.getName.startsWith("thicket-camera-preview-apple")).map { jar =>
      IO.unzip(jar, into, new SimpleFilter(_.startsWith("thicket-camera-preview-apple/")))
      val dir = into / "thicket-camera-preview-apple"
      if !(dir / "include" / "thicket_preview.h").exists then
        sys.error(s"$jar has no Swift library in it. Was it published from a machine without Xcode?")
      dir
    }

  val unpackTask: Def.Initialize[Task[Option[File]]] = Def.task {
    val conv = fileConverter.value
    val jars = (Compile / dependencyClasspath).value.map(a => conv.toPath(a.data).toFile)
    unpack(jars, target.value)
  }

}

/** A macOS (AppKit) app: `enablePlugins(ThicketMacPlugin)`. A plain binary, like a GTK one — AppKit apps own `main`.
  *
  * Adds `thicket-core` and `thicket-renderer-apple` at this plugin's version, unpacks the Swift shim from the
  * renderer's jar, and links it with `ThicketNativeFlags.apple`, the definition Thicket's own build uses.
  */
object ThicketMacPlugin extends AutoPlugin {

  override def requires: Plugins = ScalaNativePlugin

  override def trigger: PluginTrigger = noTrigger

  object autoImport {

    /** Unpacks the Swift shim from the resolved renderer jar and returns the directory it went to.
      *
      * `@transient`: unpacking writes into `target/`, which is a side effect to repeat rather than a result to cache —
      * and sbt 2 will not cache a `File` in any case.
      */
    @transient
    lazy val thicketAppleShim = taskKey[File]("the Swift shim, unpacked from thicket-renderer-apple")

    /** `thicket-http-apple`'s Swift library, unpacked from its jar, or `None` when the app does not depend on it. On
      * iOS the host's link takes `ios-sim/` or `ios/` `libthickethttp.a` from here.
      */
    @transient
    lazy val thicketHttpApple = taskKey[Option[File]]("thicket-http-apple's Swift library, if the app depends on it")

    /** `thicket-device-apple`'s Swift library, unpacked from its jar, or `None` when the app does not depend on it
      * (#114). On iOS the host's link takes `ios-sim/` or `ios/` `libthicketdevice.a` from here.
      */
    @transient
    lazy val thicketDeviceApple =
      taskKey[Option[File]]("thicket-device-apple's Swift library, if the app depends on it")

    /** `thicket-pickers-apple`'s Swift library, unpacked from its jar, or `None` when the app does not depend on it
      * (#125). On iOS the host's link takes `ios-sim/` or `ios/` `libthicketpickers.a` from here.
      */
    @transient
    lazy val thicketPickersApple =
      taskKey[Option[File]]("thicket-pickers-apple's Swift library, if the app depends on it")

    /** `thicket-camera-preview-apple`'s Swift library, unpacked from its jar, or `None` when the app does not depend on
      * it (#148). On iOS the host's link takes `ios-sim/` or `ios/` `libthicketpreview.a` from here.
      */
    @transient
    lazy val thicketCameraPreviewApple =
      taskKey[Option[File]]("thicket-camera-preview-apple's Swift library, if the app depends on it")

    lazy val thicketMacSettings: Seq[Setting[?]] = Seq(
      thicketVersion := BuildInfo.version,
      libraryDependencies ++= ThicketAppleShim.dependencies(thicketVersion.value),
      thicketAppleShim          := ThicketAppleShim.unpackTask.value,
      thicketHttpApple          := ThicketHttpApple.unpackTask.value,
      thicketDeviceApple        := ThicketDeviceApple.unpackTask.value,
      thicketPickersApple       := ThicketPickersApple.unpackTask.value,
      thicketCameraPreviewApple := ThicketCameraPreviewApple.unpackTask.value,
      // Uncached: it depends on files unpacked into `target/`, and a NativeConfig has no JSON form for sbt 2's cache.
      nativeConfig := Def.uncached {
        val shim = thicketAppleShim.value
        val app =
          ThicketNativeFlags.apple(shimLibDir = shim / "macos", shimIncludeDir = shim / "include")(nativeConfig.value)
        val withHttp = thicketHttpApple.value.fold(app)(http => ThicketNativeFlags.appleHttp(http / "macos")(app))
        val withDevice =
          thicketDeviceApple.value.fold(withHttp)(device => ThicketNativeFlags.appleDevice(device / "macos")(withHttp))
        val withPickers =
          thicketPickersApple.value.fold(withDevice)(p => ThicketNativeFlags.applePickers(p / "macos")(withDevice))
        thicketCameraPreviewApple.value.fold(withPickers)(p =>
          ThicketNativeFlags.appleCameraPreview(p / "macos")(withPickers)
        )
      }
    )

  }

  import autoImport.*

  override def projectSettings: Seq[Setting[?]] = thicketMacSettings

}

/** An iOS app's Scala half: `enablePlugins(ThicketIosPlugin)`.
  *
  * iOS is not a binary: the Swift host owns `main` (a scene delegate cannot live in a static archive, S3), so this
  * links a static library with `ThicketNativeFlags.ios`, and the host's build script links that, the shim and the host
  * together. `thicketAppleShim` unpacks the shim for it and returns the directory — `ios-sim/libthicketapple.a`,
  * `ios/libthicketapple.a` and `include/` under it; `print thicketAppleShim` says where.
  *
  * `thicketIosTarget := ThicketIosTarget.Device` builds the static library for an iPhone instead of the simulator; the
  * host then links the `ios/` slice of each Swift library, and signs the app.
  */
object ThicketIosPlugin extends AutoPlugin {

  override def requires: Plugins = ScalaNativePlugin

  override def trigger: PluginTrigger = noTrigger

  object autoImport {

    /** The simulator (the default) or an iPhone: the plugin's one setting. */
    type ThicketIosTarget = thicket.sbt.ThicketIosTarget
    val ThicketIosTarget = thicket.sbt.ThicketIosTarget

    lazy val thicketIosTarget = settingKey[ThicketIosTarget](
      "where the iOS app runs: ThicketIosTarget.Simulator (default) or ThicketIosTarget.Device"
    )

    /** `thicket-motion-ios`'s Swift library, unpacked from its jar, or `None` when the app does not depend on it
      * (#120). The host's link takes `ios-sim/` or `ios/` `libthicketmotion.a` from here.
      */
    @transient
    lazy val thicketMotionIos = taskKey[Option[File]]("thicket-motion-ios's Swift library, if the app depends on it")

    /** `thicket-camera-apple`'s Swift library, unpacked from its jar, or `None` when the app does not depend on it
      * (#129). The host's link takes `ios-sim/` or `ios/` `libthicketcamera.a` from here.
      */
    @transient
    lazy val thicketCameraApple =
      taskKey[Option[File]]("thicket-camera-apple's Swift library, if the app depends on it")

    lazy val thicketIosSettings: Seq[Setting[?]] = Seq(
      thicketVersion := BuildInfo.version,
      libraryDependencies ++= ThicketAppleShim.dependencies(thicketVersion.value),
      ThicketMacPlugin.autoImport.thicketAppleShim          := ThicketAppleShim.unpackTask.value,
      ThicketMacPlugin.autoImport.thicketHttpApple          := ThicketHttpApple.unpackTask.value,
      ThicketMacPlugin.autoImport.thicketDeviceApple        := ThicketDeviceApple.unpackTask.value,
      thicketMotionIos                                      := ThicketMotionIos.unpackTask.value,
      thicketCameraApple                                    := ThicketCameraApple.unpackTask.value,
      ThicketMacPlugin.autoImport.thicketPickersApple       := ThicketPickersApple.unpackTask.value,
      ThicketMacPlugin.autoImport.thicketCameraPreviewApple := ThicketCameraPreviewApple.unpackTask.value,
      thicketIosTarget                                      := ThicketIosTarget.Simulator,
      // Uncached, as on macOS: a NativeConfig has no JSON form for sbt 2's cache.
      nativeConfig := Def.uncached {
        val target = thicketIosTarget.value
        ThicketNativeFlags.ios(target.triple, target.sdk)(nativeConfig.value)
      }
    )

  }

  import autoImport.*

  override def projectSettings: Seq[Setting[?]] = thicketIosSettings

}
