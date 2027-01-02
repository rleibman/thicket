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

// show
import java.sql.Connection
import scala.util.Using
import zio.{Semaphore, Task, ZIO}

/** Shopping items in SQLite. Every call runs off the UI thread, one at a time, as one connection needs. */
final class Shopping private (
  connection: Connection,
  one:        Semaphore
) {

  def all: Task[Seq[String]] =
    run { c =>
      Using.resource(c.prepareStatement("select name from item order by id")) { query =>
        val rows = query.executeQuery()
        Iterator.continually(rows).takeWhile(_.next()).map(_.getString(1)).toVector
      }
    }

  def add(name: String): Task[Unit] =
    run { c =>
      Using.resource(c.prepareStatement("insert into item(name) values (?)")) { insert =>
        insert.setString(1, name)
        val _ = insert.executeUpdate()
      }
    }

  private def run[A](work: Connection => A): Task[A] = one.withPermit(ZIO.attemptBlocking(work(connection)))

}

object Shopping {

  /** What each version of the app added. Never change a line that was released: add one. */
  private val changes = Vector(
    "create table item(id integer primary key, name text not null)",
    "create index item_name on item(name)"
  )

  def open(connect: => Connection): Task[Shopping] =
    for {
      one    <- Semaphore.make(1)
      opened <- ZIO.attemptBlocking {
        val c = connect
        try {
          bringUpToDate(c)
          c
        } catch {
          case e: Throwable =>
            c.close()
            throw e
        }
      }
    } yield Shopping(opened, one)

  private def bringUpToDate(c: Connection): Unit =
    Using.resource(c.createStatement()) { s =>
      val done = Using.resource(s.executeQuery("pragma user_version")) { r =>
        if r.next() then r.getInt(1) else 0
      }
      // A change and its number are kept together or not at all, whenever the app is stopped.
      c.setAutoCommit(false)
      changes.zipWithIndex.drop(done).foreach { case (change, i) =>
        s.executeUpdate(change)
        s.executeUpdate(s"pragma user_version = ${i + 1}")
        c.commit()
      }
      c.setAutoCommit(true)
    }

}
// end
