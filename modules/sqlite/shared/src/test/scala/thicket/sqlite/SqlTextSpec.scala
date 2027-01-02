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

import zio.test.*

object SqlTextSpec extends ZIOSpecDefault {

  private val trigger = "create temp trigger t after insert on a begin update b set n = case when 1 then 2 end; end"

  private val one = List(
    "",
    "select 1",
    "select 1;",
    "select 1 ; \n ;; ",
    "select 1; -- and no more; really",
    "select 1; /* nor; here */",
    "insert into t values ('a;b', \"c;d\", `e;f`, [g;h])",
    "insert into t values ('it''s; fine')",
    "select 1 -- first; comment\n + 2",
    ";select 1",
    trigger,
    trigger + ";"
  )

  private val more = List(
    "insert into t values (1); insert into t values (2)",
    "select 1;select 2;",
    "select 'a;'; drop table t",
    "select 1; -- a comment\n select 2",
    trigger + "; select 1",
    "create table trigger_log(x); select 1"
  )

  def spec =
    suite("SqlText.hasSecondStatement")(
      test("one statement, whatever semicolons it has")(assertTrue(one.filter(SqlText.hasSecondStatement) == Nil)),
      test("more than one")(assertTrue(more.filterNot(SqlText.hasSecondStatement) == Nil))
    )

}
