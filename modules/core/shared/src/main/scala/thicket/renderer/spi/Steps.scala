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

package thicket.renderer.spi

/** How a [[WidgetKind.Stepper]] shows its value: as many decimals as its step has, so a step of 1 shows `3` and a step
  * of 0.25 shows `2.75`. Shared so that every renderer that draws the number itself (Android's) agrees with the
  * platforms that draw it (`GtkSpinButton`'s digits).
  */
object Steps {

  /** Decimals in `by`, at most 6. */
  def digits(by: Double): Int =
    if !by.isFinite then 0
    else math.min(6, math.max(0, BigDecimal(by).bigDecimal.stripTrailingZeros.scale))

  def format(
    value: Double,
    by:    Double
  ): String =
    if !value.isFinite then value.toString
    else BigDecimal(value).setScale(digits(by), BigDecimal.RoundingMode.HALF_UP).toString

}
