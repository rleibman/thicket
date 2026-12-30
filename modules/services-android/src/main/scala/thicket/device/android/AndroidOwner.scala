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

package thicket.device.android

import _root_.android.app.{Activity, KeyguardManager}
import _root_.android.content.{Context, Intent}
import _root_.android.content.pm.PackageManager
import _root_.android.hardware.biometrics.{BiometricManager, BiometricPrompt}
import _root_.android.net.{ConnectivityManager, Network as AndroidNet, NetworkCapabilities}
import _root_.android.os.{Build, CancellationSignal, Handler, Looper, SystemClock}
import scala.concurrent.duration.*
import thicket.device.*
import thicket.renderer.android.ThicketActivity
import thicket.signals.{Signal, Var}

/** Asks for the phone's owner: the system's prompt for a fingerprint, a face or the PIN, pattern or password on Android
  * 11 and later, and the system's own lock screen before that. Needs a [[ThicketActivity]] on screen, and in the app's
  * manifest a permission nobody is asked for:
  * {{{
  * <uses-permission android:name="android.permission.USE_BIOMETRIC" />
  * }}}
  * Without it `ask` throws `IllegalStateException` saying so.
  */
final class AndroidOwnerCheck(context: Context) extends OwnerCheck {

  import AndroidOwnerCheck.*

  private val app: Context = Option(context.getApplicationContext).getOrElse(context)

  private def keyguard: KeyguardManager = app.getSystemService(classOf[KeyguardManager])

  def availability: Availability =
    if keyguard.isDeviceSecure then Availability.Available
    else Availability.Unavailable("no screen lock is set on this phone")

  def clock: FiniteDuration = SystemClock.elapsedRealtime().millis

  def ask(reason: String)(onResult: Boolean => Unit): Unit = {
    Declared.require(
      app,
      "android.permission.USE_BIOMETRIC",
      "asking for the phone's owner"
    )
    if pending.isDefined then { val _ = main.post(() => onResult(false)) }
    else {
      pending = Some(onResult)
      // In the main thread's next turn: asked from onStart, the Activity is not yet the one in use, and Android refuses.
      val _ = main.post { () =>
        ThicketActivity.current match {
          case Some(activity) if keyguard.isDeviceSecure =>
            if Build.VERSION.SDK_INT >= Build.VERSION_CODES.R then prompt(activity, reason)
            else lockScreen(activity, reason)
          case _ => answer(false)
        }
      }
    }
  }

  private def prompt(
    activity: Activity,
    reason:   String
  ): Unit =
    BiometricPrompt
      .Builder(activity)
      .setTitle(reason)
      .setAllowedAuthenticators(
        BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL
      )
      .build()
      .authenticate(
        CancellationSignal(),
        activity.getMainExecutor,
        new BiometricPrompt.AuthenticationCallback {

          override def onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult): Unit = answer(true)

          // Every end but success. One finger not recognised is onAuthenticationFailed, and the prompt stays.
          override def onAuthenticationError(
            code:    Int,
            message: CharSequence
          ): Unit = answer(false)

        }
      )

  // Deprecated for the prompt above, which before Android 11 cannot offer both a fingerprint and the PIN.
  @scala.annotation.nowarn("cat=deprecation")
  private def lockScreen(
    activity: Activity,
    reason:   String
  ): Unit =
    Option(keyguard.createConfirmDeviceCredentialIntent(reason, null)) match {
      case Some(intent) => activity.startActivityForResult(intent, RequestCode)
      case None         => answer(false)
    }

}

object AndroidOwnerCheck {

  /** The request code of the lock screen before Android 11. */
  val RequestCode: Int = 0x746b

  private val main = Handler(Looper.getMainLooper)

  private var pending: Option[Boolean => Unit] = None

  private def answer(passed: Boolean): Unit = {
    val p = pending
    pending = None
    p.foreach(_(passed))
  }

  locally {
    val _ = ThicketActivity.listen(new ThicketActivity.Listener {

      override def activityResult(
        activity:    ThicketActivity,
        requestCode: Int,
        resultCode:  Int,
        data:        Option[Intent]
      ): Boolean =
        requestCode == RequestCode && {
          answer(resultCode == Activity.RESULT_OK)
          true
        }

    })
  }

}

/** The connection the app's requests would use, from `ConnectivityManager`. In the app's manifest, a permission nobody
  * is asked for:
  * {{{
  * <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
  * }}}
  * Without it the first use of `state` throws `IllegalStateException` saying so. Followed once for the process.
  */
final class AndroidNetwork(context: Context) extends Network {

  private val app: Context = Option(context.getApplicationContext).getOrElse(context)

  def state: Signal[Connection] = AndroidNetwork.follow(app)

}

object AndroidNetwork {

  private var current: Option[Var[Connection]] = None

  private def follow(app: Context): Signal[Connection] =
    current.getOrElse {
      Declared.require(app, "android.permission.ACCESS_NETWORK_STATE", "following the connection")
      val manager = app.getSystemService(classOf[ConnectivityManager])
      val v = Var(connection(Option(manager.getActiveNetwork).flatMap(n => Option(manager.getNetworkCapabilities(n)))))
      manager.registerDefaultNetworkCallback(
        new ConnectivityManager.NetworkCallback {

          // Also called right after a network becomes the default one.
          override def onCapabilitiesChanged(
            network:      AndroidNet,
            capabilities: NetworkCapabilities
          ): Unit = v.set(connection(Some(capabilities)))

          // Only when no other network took over.
          override def onLost(network: AndroidNet): Unit = v.set(Connection.Offline)

        },
        Handler(Looper.getMainLooper)
      )
      current = Some(v)
      v
    }

  private def connection(c: Option[NetworkCapabilities]): Connection =
    c.filter(_.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) match {
      case None        => Connection.Offline
      case Some(found) =>
        val free = found.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
          (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            found.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED))
        Connection.Online(metered = !free)
    }

}

/** A permission Android grants to any app that names it: left out, the platform only says "SecurityException".
  *
  * Asked of the manifest, not of what is granted: an Android older than the permission grants nothing by that name.
  */
private[android] object Declared {

  def require(
    app:        Context,
    permission: String,
    what:       String
  ): Unit =
    if !names(app)(permission) then
      throw IllegalStateException(
        s"$what needs a line in AndroidManifest.xml: <uses-permission android:name=\"$permission\" />"
      )

  /** Every permission the app's manifest names. */
  def names(app: Context): Set[String] =
    Option(
      app.getPackageManager.getPackageInfo(app.getPackageName, PackageManager.GET_PERMISSIONS).requestedPermissions
    ).fold(Set.empty[String])(_.toSet)

}
