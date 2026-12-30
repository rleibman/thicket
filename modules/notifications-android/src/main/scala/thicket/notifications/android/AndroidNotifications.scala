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

package thicket.notifications.android

import _root_.android.app.{
  Activity,
  AlarmManager,
  Notification,
  NotificationChannel,
  NotificationManager,
  PendingIntent
}
import _root_.android.content.{BroadcastReceiver, Context, Intent, SharedPreferences}
import _root_.android.content.pm.PackageManager
import _root_.android.net.Uri
import _root_.android.os.{Build, Bundle, Handler, Looper}
import org.json.JSONObject
import scala.jdk.CollectionConverters.*
import thicket.device.{Availability, Permission, PermissionStatus}
import thicket.device.android.AndroidPermissions
import thicket.notifications.*
import thicket.signals.Disposable

/** The app's notifications on Android, all in one channel, and those to come as alarms.
  *
  * In the app's manifest:
  * {{{
  * <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
  * <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
  * ...
  * <meta-data android:name="thicket.notifications.icon" android:resource="@drawable/..." />
  * <activity android:name="thicket.notifications.android.ThicketNoticeActivity" android:exported="false"
  *           android:theme="@android:style/Theme.NoDisplay" android:taskAffinity="" android:excludeFromRecents="true" />
  * <receiver android:name="thicket.notifications.android.ThicketNoticeReceiver" android:exported="false">
  *   <intent-filter>
  *     <action android:name="android.intent.action.BOOT_COMPLETED" />
  *     <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
  *   </intent-filter>
  * </receiver>
  * }}}
  * The icon is drawn in one colour from its shape alone; without that line it is the app's own, which is often a plain
  * square. A missing activity or receiver throws `IllegalStateException`, saying so.
  *
  * '''When:''' within ten minutes after the time asked for, later still if the phone lies unused. At the time, if the
  * app also declares `USE_EXACT_ALARM` or holds `SCHEDULE_EXACT_ALARM`, and before Android 12 always.
  *
  * What is still to come is kept in the app's own preferences, its words included.
  *
  * @param channelName
  *   what the system's settings call the app's notifications, in the user's language: "Reminders"
  */
final class AndroidNotifications(
  context:     Context,
  channelName: String
) extends Notifications {

  import AndroidNotifications.*

  private val app: Context = Option(context.getApplicationContext).getOrElse(context)
  private val permissions = AndroidPermissions(app)

  checkManifest(app)
  // Made again with another name, it only takes the name: the user's own settings for it stay.
  manager(app).createNotificationChannel(
    NotificationChannel(Channel, channelName, NotificationManager.IMPORTANCE_DEFAULT)
  )

  // A "Force stop" in the settings takes the alarms away too, and says so to nobody.
  rearm(app)

  def availability: Availability = {
    val notifications = manager(app)
    if permissions.status(Permission.Notifications) != PermissionStatus.Granted then
      Availability.NeedsPermission(Permission.Notifications)
    else if !notifications.areNotificationsEnabled() ||
      Option(notifications.getNotificationChannel(Channel))
        .exists(_.getImportance == NotificationManager.IMPORTANCE_NONE)
    then Availability.Unavailable("notifications are turned off in the phone's settings")
    else Availability.Available
  }

  def show(notice: Notice): Unit = {
    forget(app, notice.id)
    post(app, notice)
  }

  def schedule(
    notice:   Notice,
    atMillis: Long
  ): Unit = {
    kept(app).edit().putString(notice.id, write(notice, atMillis)).apply()
    arm(app, notice, atMillis)
  }

  def cancel(id: String): Unit = {
    forget(app, id)
    manager(app).cancel(id, NoticeId)
  }

  def cancelAll(): Unit = {
    kept(app).getAll.keySet.asScala.toList.foreach(forget(app, _))
    // Only ours: the app may have others of its own.
    manager(app).getActiveNotifications.toList
      .filter(n => n.getId == NoticeId && n.getTag != null)
      .foreach(n => manager(app).cancel(n.getTag, NoticeId))
  }

  def onOpen(f: String => Unit): Disposable = inbox.listen(f)

}

object AndroidNotifications {

  /** The channel's id. */
  val Channel: String = "thicket"

  /** The number every notification of ours has, beside its own id as the tag. */
  val NoticeId: Int = 0x7470

  private val Fire = "thicket.notifications.FIRE"
  private val IdKey = "thicket.notifications.id"
  private val IconKey = "thicket.notifications.icon"
  private val Window = 10L * 60 * 1000

  private val main = Handler(Looper.getMainLooper)
  private[android] val inbox: Opened = Opened(f => { val _ = main.post(() => f()) })

  private def manager(c: Context): NotificationManager = c.getSystemService(classOf[NotificationManager])

  private def kept(c: Context): SharedPreferences =
    c.getSharedPreferences("thicket.notifications", Context.MODE_PRIVATE)

  private def write(
    n:  Notice,
    at: Long
  ): String = {
    val o = JSONObject().put("at", at).put("title", n.title).put("body", n.body)
    n.lockScreen.foreach(o.put("lockScreen", _))
    o.toString
  }

  private def read(
    c:  Context,
    id: String
  ): Option[(Notice, Long)] =
    Option(kept(c).getString(id, null)).flatMap(s => scala.util.Try(JSONObject(s)).toOption).map { o =>
      Notice(
        id,
        o.getString("title"),
        o.getString("body"),
        Option.when(o.has("lockScreen"))(o.getString("lockScreen"))
      ) ->
        o.getLong("at")
    }

  /** An intent of our own for the notification `id`: the id is in its address, or Android would take two for the same.
    */
  private def intent(
    c:      Context,
    target: Class[?],
    id:     String
  ): Intent =
    Intent(c, target).setAction(Fire).setData(Uri.fromParts("thicket-notice", id, null)).putExtra(IdKey, id)

  private def alarm(
    c:  Context,
    id: String
  ): PendingIntent =
    PendingIntent.getBroadcast(
      c,
      0,
      intent(c, classOf[ThicketNoticeReceiver], id),
      PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
    )

  private def arm(
    c:  Context,
    n:  Notice,
    at: Long
  ): Unit = {
    val alarms = c.getSystemService(classOf[AlarmManager])
    if Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms then
      alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(c, n.id))
    else alarms.setWindow(AlarmManager.RTC_WAKEUP, at, Window, alarm(c, n.id))
  }

  private def forget(
    c:  Context,
    id: String
  ): Unit = {
    c.getSystemService(classOf[AlarmManager]).cancel(alarm(c, id))
    kept(c).edit().remove(id).apply()
  }

  private[android] def idOf(i: Intent): Option[String] = Option(i).flatMap(x => Option(x.getStringExtra(IdKey)))

  /** Its alarm went off. */
  private[android] def fire(
    c:  Context,
    id: String
  ): Unit =
    read(c, id).foreach {
      (
        n,
        _
      ) =>
        forget(c, id)
        post(c, n)
    }

  /** Android drops every alarm at a restart and at an update of the app. One whose time passed meanwhile goes off now.
    */
  private[android] def rearm(c: Context): Unit =
    kept(c).getAll.keySet.asScala.toList.flatMap(read(c, _)).foreach(arm(c, _, _))

  private def icon(c: Context): Int = {
    val info = c.getPackageManager.getApplicationInfo(c.getPackageName, PackageManager.GET_META_DATA)
    Option(info.metaData)
      .map(_.getInt(IconKey, 0)).filter(_ != 0)
      .orElse(Option(info.icon).filter(_ != 0))
      .getOrElse(_root_.android.R.drawable.ic_popup_reminder)
  }

  private def post(
    c: Context,
    n: Notice
  ): Unit = {
    def words(
      title: String,
      body:  String
    ) = {
      val b = Notification.Builder(c, Channel).setSmallIcon(icon(c)).setContentTitle(title)
      if body.nonEmpty then b.setContentText(body).setStyle(Notification.BigTextStyle().bigText(body))
      b
    }
    val open = PendingIntent.getActivity(
      c,
      0,
      intent(c, classOf[ThicketNoticeActivity], n.id),
      PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
    )
    val b = words(n.title, n.body)
      .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
    n.lockScreen.foreach(t => b.setPublicVersion(words(t, "").build()))
    // Without the permission Android drops it.
    manager(c).notify(n.id, NoticeId, b.build())
  }

  private def checkManifest(c: Context): Unit = {
    val p = c.getPackageManager.getPackageInfo(
      c.getPackageName,
      PackageManager.GET_ACTIVITIES | PackageManager.GET_RECEIVERS
    )
    def has(
      found:  Array[? <: _root_.android.content.pm.ActivityInfo],
      wanted: Class[?]
    ) = Option(found).exists(_.exists(_.name == wanted.getName))
    val missing = List(
      Option.when(!has(p.activities, classOf[ThicketNoticeActivity]))(classOf[ThicketNoticeActivity].getName),
      Option.when(!has(p.receivers, classOf[ThicketNoticeReceiver]))(classOf[ThicketNoticeReceiver].getName)
    ).flatten
    if missing.nonEmpty then
      throw IllegalStateException(
        s"notifications need ${missing.mkString(" and ")} in AndroidManifest.xml: see modules/notifications/README.md"
      )
  }

}

/** Where an alarm arrives, and where Android says it dropped them all. */
final class ThicketNoticeReceiver extends BroadcastReceiver {

  override def onReceive(
    context: Context,
    intent:  Intent
  ): Unit =
    intent.getAction match {
      case Intent.ACTION_BOOT_COMPLETED | Intent.ACTION_MY_PACKAGE_REPLACED => AndroidNotifications.rearm(context)
      case _                                                                =>
        AndroidNotifications.idOf(intent).foreach(AndroidNotifications.fire(context, _))
    }

}

/** Where the user's tap arrives. It shows nothing: it says which notification it was and brings the app to the front,
  * started or as it was left, by the same intent its icon does. An activity, because Android lets nothing else open one
  * from a notification.
  */
final class ThicketNoticeActivity extends Activity {

  override def onCreate(saved: Bundle): Unit = {
    super.onCreate(saved)
    AndroidNotifications.idOf(getIntent).foreach(AndroidNotifications.inbox.opened)
    // Single top: an app first opened by anything but its icon would otherwise get a second screen over its own.
    Option(getPackageManager.getLaunchIntentForPackage(getPackageName))
      .foreach(i => startActivity(i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)))
    finish()
  }

}
