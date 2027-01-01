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
import scala.concurrent.duration.*
import sttp.client4.*
import thicket.core.{Element, RemoteData}
import thicket.core.dsl.*
import thicket.effect.zio.*
import thicket.signals.Owner
import zio.{IO, ZIO}

final class Weather(backend: SyncBackend) {

  /** The forecast, or what to tell the user. */
  def today(city: String): IO[String, String] =
    ZIO
      .attemptBlockingInterrupt( // off the UI thread, and given up when the user leaves the screen
        basicRequest.get(uri"https://weather.example.com/today/$city").readTimeout(10.seconds).send(backend)
      )
      .mapError(_ => "No connection.")
      .flatMap(answer => ZIO.fromEither(answer.body).mapError(_ => s"The server answered ${answer.code}."))

}

def weatherScreen(
  weather: Weather,
  city:    String
)(using
  UiRuntime[Any],
  Owner
): Element =
  Column(padding = 16)(
    Switch(weather.today(city).asSignal) {
      case RemoteData.Loading     => Spinner()
      case RemoteData.Failed(why) => Label(why)
      case RemoteData.Done(text)  => Label(s"$city: $text")
    }
  )
// end
