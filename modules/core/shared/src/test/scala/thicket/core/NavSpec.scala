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

package thicket.core

import thicket.testing.TestRenderer
import thicket.renderer.spi.Reconciler
import zio.test.*
import thicket.signals.Checks

import thicket.core.dsl.*
import thicket.signals.Owner

/** Navigation as a value: the back stack is a `List` of a route ADT, so these are ordinary data assertions — no
  * emulator, no screenshots, no "is the right fragment attached".
  */

object NavSpec extends ZIOSpecDefault {

  enum Route {

    case Home
    case Detail(id: Int)
    case Settings

  }

  import Route.*

  private def texts(
    r:    TestRenderer,
    root: Int
  ): Seq[String] =

    r.childrenOf(root).flatMap(c => r.childrenOf(c)).map(r.text)

  /** The app's screens. Being a plain function over an ADT, the compiler checks that every route has one — the property
    * §11.2 claims and the reason there is no route registry.
    */
  private def screenFor(nav: Nav[Route]): Route => Screen = {
    case Home      => Screen("Home", Column()(Label("home"), Button("open")(nav.push(Detail(1)))))
    case Detail(i) => Screen(s"Detail $i", Column()(Label(s"detail $i")))
    case Settings  => Screen("Settings", Column()(Label("settings")))
  }

  private val links = Links[Route](
    write = { case Home => "/"; case Detail(i) => s"/detail/$i"; case Settings => "/settings" },
    read = path =>
      path.takeWhile(_ != '?') match {
        case "/"           => Some(Home)
        case s"/detail/$i" => Some(Detail(i.toInt))
        case "/settings"   => Some(Settings)
        case _             => None
      }
  )

  def spec =
    suite("Nav")(
      // -- the stack ------------------------------------------------------------

      test("push and pop") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        chk.eq(nav.routes.now, List(Home))
        chk.yes(!nav.canGoBack.now)

        nav.push(Detail(1))
        chk.eq(nav.routes.now, List(Detail(1), Home))
        chk.yes(nav.canGoBack.now)
        chk.eq(nav.current.now, Detail(1))

        chk.yes(nav.pop())
        chk.eq(nav.routes.now, List(Home))
        chk.result
      },
      test("the root cannot be popped, and pop reports that") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        chk.yes(!nav.pop(), "pop at the root returns false so the host can defer to the system")
        chk.eq(nav.routes.now, List(Home))
        chk.result
      },
      test("replace swaps the top without growing the stack") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(1))
        nav.replace(Detail(2))
        chk.eq(nav.routes.now, List(Detail(2), Home))
        chk.eq(nav.depth.now, 2)
        chk.result
      },
      test("reset clears down to one screen") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(1))
        nav.push(Settings)
        nav.reset(Home)
        chk.eq(nav.routes.now, List(Home))
        chk.yes(!nav.canGoBack.now)
        chk.result
      },
      test("popTo unwinds to a route on the stack, and reports when it is absent") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(1))
        nav.push(Settings)
        chk.yes(nav.popTo(Home))
        chk.eq(nav.routes.now, List(Home))
        chk.yes(!nav.popTo(Settings), "not on the stack")
        chk.eq(nav.routes.now, List(Home))
        chk.result
      },
      test("the same route pushed twice makes two distinct entries") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(1))
        nav.push(Detail(1))
        chk.eq(nav.depth.now, 3)
        chk.eq(nav.stack.now.map(_.id).distinct.size, 3, "ids are unique per entry")
        chk.result
      },
      test("a stack is restorable from its routes") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(7))
        nav.push(Settings)
        val saved = nav.routes.now // this is all a host needs to persist

        val fresh = Nav[Route](Home)
        fresh.restore(saved)
        chk.eq(fresh.routes.now, saved)
        chk.yes(fresh.canGoBack.now)
        chk.result
      },

      test("a link opens its screen on top, once, and Back returns") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        val app = NavHost(nav, links)(screenFor(nav))
        nav.push(Settings)
        chk.yes(app.open("myapp://detail/7"))
        chk.eq(nav.routes.now, List(Detail(7), Settings, Home))
        chk.yes(app.open("https://example.com/detail/7?from=mail#top"), "the query and fragment do not hide it")
        chk.eq(nav.depth.now, 3, "it is shown already")
        chk.yes(app.back())
        chk.eq(nav.current.now, Settings)
        chk.result
      },
      test("a link the app does not know opens nothing, also when reading it throws") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        val app = NavHost(nav, links)(screenFor(nav))
        chk.yes(!app.open("myapp://nowhere"))
        chk.yes(!app.open("myapp://detail/99999999999"))
        chk.yes(!NavHost(nav)(screenFor(nav)).open("myapp://detail/7"), "no links, no screens")
        chk.eq(nav.routes.now, List(Home))
        chk.result
      },
      test("the path of a link") {
        val chk = Checks()
        Seq(
          "https://example.com/detail/7"    -> "/detail/7",
          "https://example.com"             -> "/",
          "https://example.com?q=1"         -> "/?q=1",
          "myapp://detail/7"                -> "/detail/7",
          "myapp:///detail/7"               -> "/detail/7",
          "myapp:/detail/7"                 -> "/detail/7",
          "myapp:detail/7"                  -> "/detail/7",
          "/detail/7"                       -> "/detail/7",
          "myapp://caf%C3%A9/a%20b?q=a%20b" -> "/café/a b?q=a%20b",
          "myapp://100%/%zz"                -> "/100%/%zz"
        ).foreach(
          (
            link,
            path
          ) => chk.eq(Links.pathOf(link), path, link)
        )
        chk.result
      },
      test("the screens come back as they were, without one the app has lost") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        nav.push(Detail(7))
        nav.push(Settings)
        val saved = NavHost(nav, links)(screenFor(nav)).savedScreens
        chk.eq(saved, Seq("/", "/detail/7", "/settings"))
        def restored(from: Seq[String]) = {
          val fresh = Nav[Route](Home)
          NavHost(fresh, links)(screenFor(fresh)).restoreScreens(from)
          fresh.routes.now
        }
        chk.eq(restored(saved), nav.routes.now)
        chk.eq(restored(Seq("/", "/gone", "/settings")), List(Settings, Home))
        chk.eq(restored(Seq("/gone", "/settings")), List(Settings, Home), "home is always there")
        chk.eq(restored(Nil), List(Home))
        chk.eq(NavHost(nav)(screenFor(nav)).savedScreens, Nil)
        chk.result
      },

      // -- NavHost --------------------------------------------------------------

      test("NavHost renders only the top screen, and follows the stack") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val nav = Nav[Route](Home)
        val host = NavHost(nav)(screenFor(nav))
        val m = Reconciler.mount(r, host.element)

        chk.eq(texts(r, m.handle), Seq("home", "open"))

        nav.push(Detail(1))
        chk.eq(texts(r, m.handle), Seq("detail 1"), "only the top screen is mounted")

        chk.yes(nav.pop())
        chk.eq(texts(r, m.handle), Seq("home", "open"))
        o.dispose()
        chk.result
      },
      test("navigating from inside a screen works") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val nav = Nav[Route](Home)
        val host = NavHost(nav)(screenFor(nav))
        val m = Reconciler.mount(r, host.element)

        val openButton = r.childrenOf(r.childrenOf(m.handle).head)(1)
        r.tap(openButton)

        chk.eq(nav.routes.now, List(Detail(1), Home))
        chk.eq(texts(r, m.handle), Seq("detail 1"))
        o.dispose()
        chk.result
      },
      test("title tracks the top screen") {
        val chk = Checks()
        val nav = Nav[Route](Home)
        val host = NavHost(nav)(screenFor(nav))
        chk.eq(host.title.now, "Home")
        nav.push(Detail(42))
        chk.eq(host.title.now, "Detail 42")
        nav.push(Settings)
        chk.eq(host.title.now, "Settings")
        chk.yes(nav.pop())
        chk.eq(host.title.now, "Detail 42")
        chk.result
      },
      test("leaving a screen disposes the effects it created") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val nav = Nav[Route](Home)
        val ticks = thicket.signals.Var(0)

        val host = NavHost(nav) {
          case Home      => Screen("Home", Column()(Label(ticks.map(n => s"home $n"))))
          case Detail(i) => Screen("Detail", Column()(Label(s"detail $i")))
          case Settings  => Screen("Settings", Column()(Label("settings")))
        }

        val _ = Reconciler.mount(r, host.element)
        ticks.set(1)
        val opsOnHome = r.opCount
        ticks.set(2)
        chk.eq(r.opCount - opsOnHome, 1, "home's label is live")

        nav.push(Detail(1))
        val opsOnDetail = r.opCount
        ticks.set(3)
        chk.eq(r.opCount, opsOnDetail, "home's effect is gone once it is off screen")
        o.dispose()
        chk.result
      },
      test("pushing the same route twice gives a fresh screen, not the old widgets") {
        val chk = Checks()
        val o = Owner(); given Owner = o
        val r = TestRenderer()
        val nav = Nav[Route](Home)
        val host = NavHost(nav)(screenFor(nav))
        val m = Reconciler.mount(r, host.element)

        nav.push(Detail(1))
        val first = r.childrenOf(m.handle).head
        chk.yes(nav.pop())
        nav.push(Detail(1))
        val second = r.childrenOf(m.handle).head

        chk.ne(first, second, "a re-pushed route must not reuse the popped screen")
        o.dispose()
        chk.result
      }
    ) @@ TestAspect.sequential

}
