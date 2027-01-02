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

package cookbook

import java.lang.reflect.Proxy
import java.nio.file.Files
import java.sql.{Connection, SQLException, Statement}
import java.util.concurrent.CountDownLatch
import sttp.client4.testing.{ResponseStub, SyncBackendStub}
import sttp.model.StatusCode
import thicket.device.PermissionStatus
import thicket.device.testing.FakePermissions
import thicket.effect.zio.UiRuntime
import thicket.notifications.testing.FakeNotifications
import thicket.pickers.testing.FakePhotos
import thicket.sqlite.{Sqlite, SqliteDriver}
import thicket.storage.AppDirs
import thicket.storage.testing.{MemoryPreferences, MemoryStorage}
import thicket.testing.TestScreen
import zio.{Task, ZIO}
import zio.test.*

/** Every recipe of the cookbook (`site/_docs/cookbook`), used as a person would. The pages show these same files. */
object RecipesSpec extends ZIOSpecDefault {

  private given UiRuntime[Any] = UiRuntime.default

  private val meals = Seq(Meal(1, "Soup", "Monday"), Meal(2, "Pie", "Monday"), Meal(3, "Stew", "Tuesday"))

  private val lists = suite("a list that loads")(
    test("loads, reloads by hand, and says why it could not") {
      var works = false
      val screen = TestScreen {
        val model =
          Meals(ZIO.suspendSucceed(if works then ZIO.succeed(meals) else ZIO.fail("No connection.")), _ => ZIO.unit)
        model.reload()
        mealsScreen(model)(_ => ())
      }
      screen.waitUntil(screen.shows("No connection."))
      works = true
      screen.tap("Try again")
      screen.waitUntil(screen.shows("Soup"))
      val problemGone = !screen.shows("No connection.")
      works = false
      screen.refresh()
      screen.waitUntil(screen.shows("No connection."))
      val (kept, headings) = (screen.shows("Stew"), screen.headings)
      screen.close()
      assertTrue(problemGone, kept, headings == Seq("Monday", "Tuesday"))
    },
    test("a row goes at once, and comes back when the server refuses") {
      var opened = Seq.empty[String]
      val screen = TestScreen {
        val model = Meals(
          ZIO.succeed(meals),
          m => ZIO.fail("Pie is for guests.").when(m.name == "Pie").unit
        )
        model.reload()
        mealsScreen(model)(m => opened :+= m.name)
      }
      screen.waitUntil(screen.shows("Soup"))
      screen.chooseFromMenu("Soup", "Delete")
      screen.chooseFromMenu("Pie", "Delete")
      screen.waitUntil(screen.shows("Pie is for guests."))
      screen.tap("Stew")
      val (soup, pie) = (screen.shows("Soup"), screen.shows("Pie"))
      screen.close()
      assertTrue(!soup, pie, opened == Seq("Stew"))
    },
    test("a row that comes back does not bring back another that went meanwhile") {
      val answer = CountDownLatch(1)
      val screen = TestScreen {
        val model = Meals(
          ZIO.succeed(meals),
          m => (ZIO.attemptBlocking(answer.await()).orDie *> ZIO.fail("Pie is for guests.")).when(m.name == "Pie").unit
        )
        model.reload()
        mealsScreen(model)(_ => ())
      }
      screen.waitUntil(screen.shows("Soup"))
      screen.chooseFromMenu("Pie", "Delete")
      screen.chooseFromMenu("Soup", "Delete")
      answer.countDown()
      screen.waitUntil(screen.shows("Pie is for guests."))
      val rows = screen.texts.filter(t => meals.exists(_.name == t))
      screen.close()
      assertTrue(rows == Seq("Pie", "Stew"))
    },
    test("with nothing in it says so") {
      val screen = TestScreen {
        val model = Meals(ZIO.succeed(Nil), _ => ZIO.unit)
        model.reload()
        mealsScreen(model)(_ => ())
      }
      screen.waitUntil(screen.shows("No meals planned yet."))
      screen.close()
      assertCompletes
    }
  )

  private val screens = suite("screens")(
    test("edit and save, then delete after being asked") {
      val screen = TestScreen.app(notesApp(Notes()))
      screen.tap("Buy leeks")
      screen.tap("Edit")
      screen.typeText("Note", "Buy onions")
      screen.tap("Save")
      val saved = screen.shows("Buy onions")
      screen.tap("Edit")
      screen.tap("Delete")
      screen.dismiss()
      screen.tap("Delete")
      screen.tap("Delete")
      val (title, texts) = (screen.title, screen.texts)
      screen.close()
      assertTrue(saved, title == "Notes", texts == Seq("Call Ann"))
    },
    test("a link opens a note over the list") {
      val screen = TestScreen.app(notesApp(Notes()))
      val opened = screen.follow("mynotes://note/2")
      val shown = screen.shows("Call Ann") && screen.title == "Note"
      val back = screen.back() && screen.title == "Notes"
      val unknown = screen.follow("mynotes://note/soup")
      screen.close()
      assertTrue(opened, shown, back, !unknown)
    }
  )

  private val device = suite("the device")(
    test("settings are there the next time") {
      val saved = MemoryPreferences()
      val screen = TestScreen(settingsScreen(Settings(saved)))
      screen.tap("Hide what is done")
      screen.choose("Cook for", "4 people")
      screen.close()
      val again = TestScreen(settingsScreen(Settings(saved)))
      val (hide, size) = (again.isChecked("Hide what is done"), again.chosenIn("Cook for"))
      again.close()
      assertTrue(hide, size.contains("4 people"))
    },
    test("the permission is asked for when it is needed, and only then") {
      val notices = FakeNotifications(allowed = false)
      val permissions = FakePermissions { _ => notices.allowed = true; PermissionStatus.Granted }
      val screen = TestScreen(reminderScreen(notices, permissions, () => 0L))
      val askedAtFirst = permissions.asked.size
      screen.tap("Remind me about the tea")
      val told = screen.shows("I'll tell you in five minutes.")
      screen.close()
      assertTrue(askedAtFirst == 0, permissions.asked.size == 1, told, notices.scheduled("tea")._2 == 300000L)
    },
    test("a refused permission is explained") {
      val notices = FakeNotifications(allowed = false)
      val screen = TestScreen(reminderScreen(notices, FakePermissions(_ => PermissionStatus.Denied), () => 0L))
      screen.tap("Remind me about the tea")
      val told = screen.texts.exists(_.contains("system settings"))
      screen.close()
      assertTrue(told, notices.scheduled.isEmpty)
    },
    test("a chosen photo is moved out of the cache") {
      val storage = MemoryStorage()
      val picked = Files.write(storage.dirs.cache.resolve("soup.jpg"), Array[Byte](1))
      val screen = TestScreen(photoScreen(FakePhotos(Seq(picked)), storage.dirs))
      screen.tap("Choose a photo")
      val none = screen.shows("No photo yet.")
      val unnamed = screen.unnamed
      screen.close()
      assertTrue(!none, unnamed.isEmpty, Files.exists(storage.dirs.data.resolve("soup.jpg")), !Files.exists(picked))
    }
  )

  private given SqliteDriver = SqliteDriver.fromJdbc(new org.sqlite.JDBC())

  /** The database as the first version of the app left it. */
  private def oldDatabase: Task[AppDirs] =
    ZIO.attempt {
      val dirs = MemoryStorage().dirs
      val c = Sqlite.open(dirs, "shopping.db")
      val s = c.createStatement()
      s.executeUpdate("create table item(id integer primary key, name text not null)")
      s.executeUpdate("insert into item(name) values ('leeks')")
      s.executeUpdate("pragma user_version = 1")
      c.close()
      dirs
    }

  /** `real`, which fails as soon as it is asked to run something with `words` in it. */
  private def failingAt[A](
    words: String,
    real:  A,
    kind:  Class[A]
  ): A =
    kind.cast(
      Proxy.newProxyInstance(
        kind.getClassLoader,
        Array(kind),
        (
          _,
          method,
          args
        ) => {
          val arguments = Option(args).fold(Array.empty[AnyRef])(identity)
          if arguments.exists(_.toString.contains(words)) then throw SQLException("stopped here")
          method.invoke(real, arguments*) match {
            case s: Statement => failingAt(words, s, classOf[Statement])
            case other => other
          }
        }
      )
    )

  private val database = suite("the database")(
    test("keeps its items, and an old one is brought up to date") {
      for {
        dirs   <- oldDatabase
        first  <- Shopping.open(Sqlite.open(dirs, "shopping.db"))
        _      <- first.add("onions")
        second <- Shopping.open(Sqlite.open(dirs, "shopping.db"))
        items  <- second.all
      } yield assertTrue(items == Seq("leeks", "onions"))
    },
    test("stopped in the middle of a change, it opens the next time") {
      for {
        dirs <- oldDatabase
        real = Sqlite.open(dirs, "shopping.db")
        stopped <- Shopping.open(failingAt("user_version = 2", real, classOf[Connection])).exit
        again   <- Shopping.open(Sqlite.open(dirs, "shopping.db"))
        items   <- again.all
      } yield assertTrue(stopped.isFailure, real.isClosed, items == Seq("leeks"))
    }
  )

  private val server = test("the server's answer is shown, and so is its refusal") {
    val backend = SyncBackendStub.whenRequestMatchesPartial {
      case r if r.uri.path.last == "Oslo" => ResponseStub.adjust("Snow")
      case _                              => ResponseStub.adjust("who?", StatusCode.NotFound)
    }
    def shown(city: String) = {
      val screen = TestScreen(weatherScreen(Weather(backend), city))
      screen.waitUntil(screen.texts.nonEmpty)
      val texts = screen.texts
      screen.close()
      texts
    }
    val (oslo, nowhere) = (shown("Oslo"), shown("Nowhere"))
    assertTrue(oslo == Seq("Oslo: Snow"), nowhere == Seq("The server answered 404."))
  }

  def spec =
    suite("the cookbook")(lists, screens, device, database, server) @@ TestAspect.sequential @@ TestAspect.withLiveClock

}
