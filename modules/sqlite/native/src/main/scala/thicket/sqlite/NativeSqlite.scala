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

package thicket.sqlite

import com.github.lolgab.jdbc.sqlite.SQLiteDriver

/** SQLite on Scala Native (GTK, macOS, iOS), through `com.github.lolgab::scala-native-jdbc-sqlite`.
  *
  * **Known gaps, upstream:** in 0.0.7 JDBC batches (`addBatch` / `executeBatch`) and `setFetchSize` are not implemented
  * and throw `NotImplementedError`, as does `getUpdateCount`. Of several statements in one call only the first runs,
  * with no error; `getResultSet` is null after `execute` of a `PRAGMA`; and a column's label has to be in its own case.
  * `JdbcConformance.knownNativeFailures` lists the affected checks, so they show up when upstream implements them.
  * (0.0.6 also swallowed errors from a plain `executeUpdate` and a failed bind; 0.0.7 throws them.)
  *
  * **Run a prepared query once** and prepare it again for the next time. Running it twice throws, and if its rows were
  * closed in between, it crashes the process. A prepared insert, update or delete can be run as often as you like.
  */
object NativeSqlite {

  /** The driver, registered with `DriverManager` as well: Scala Native has no `ServiceLoader` to find it. */
  given driver: SqliteDriver = {
    val jdbc = new SQLiteDriver()
    java.sql.DriverManager.registerDriver(jdbc)
    val open = SqliteDriver.fromJdbc(jdbc)
    url => {
      val c = open.connect(url)
      // SQLite's own default is not to wait at all: of two connections that write at once, one failed straight away.
      // xerial's driver waits as long as this.
      try {
        val s = c.createStatement()
        try { val _ = s.executeQuery("pragma busy_timeout = 3000").next() }
        finally s.close()
      } catch {
        case e: Throwable =>
          c.close()
          throw e
      }
      c
    }
  }

}
