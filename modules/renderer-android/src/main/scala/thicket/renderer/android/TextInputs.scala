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

package thicket.renderer.android

import android.content.Context
import android.text.InputType
import android.view.{Gravity, KeyEvent, MotionEvent, View, ViewTreeObserver}
import android.view.inputmethod.{EditorInfo, InputMethodManager}
import android.widget.{EditText, TextView}
import thicket.renderer.*
import thicket.renderer.spi.*

/** What a text field is for, its Return key and its focus, in Android's terms. */
private[android] object TextInputs {

  def apply(
    e:     EditText,
    input: TextInput,
    kind:  WidgetKind
  ): Unit = {
    // Without TYPE_TEXT_FLAG_MULTI_LINE an EditText is a single line, which is what a TextField is; an EditText made in
    // code, with no input type set, is not.
    val wanted = inputType(input, kind)
    if e.getInputType != wanted then e.setInputType(wanted)
    e.setImeOptions(input.submit match {
      case SubmitLabel.Automatic => EditorInfo.IME_ACTION_UNSPECIFIED
      case SubmitLabel.Done      => EditorInfo.IME_ACTION_DONE
      case SubmitLabel.Go        => EditorInfo.IME_ACTION_GO
      case SubmitLabel.Next      => EditorInfo.IME_ACTION_NEXT
      case SubmitLabel.Search    => EditorInfo.IME_ACTION_SEARCH
      case SubmitLabel.Send      => EditorInfo.IME_ACTION_SEND
    })
    e.setAutofillHints(input.content.map(autofillHint).toSeq*)
  }

  private[android] def inputType(
    input: TextInput,
    kind:  WidgetKind
  ): Int = {
    import InputType.*
    val secure = kind == WidgetKind.SecureField
    def text(variation: Int): Int = {
      val capitals = input.capitalizes match {
        case Capitalization.Automatic | Capitalization.Off => 0
        case Capitalization.Words                          => TYPE_TEXT_FLAG_CAP_WORDS
        case Capitalization.Sentences                      => TYPE_TEXT_FLAG_CAP_SENTENCES
        case Capitalization.Characters                     => TYPE_TEXT_FLAG_CAP_CHARACTERS
      }
      TYPE_CLASS_TEXT | variation | capitals | (if input.correctsText then 0 else TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }
    input.keyboard match {
      // Only the text class has several lines.
      case _ if kind == WidgetKind.TextArea => text(TYPE_TEXT_VARIATION_NORMAL) | TYPE_TEXT_FLAG_MULTI_LINE
      case Keyboard.Number  => TYPE_CLASS_NUMBER | (if secure then TYPE_NUMBER_VARIATION_PASSWORD else 0)
      case _ if secure      => TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_PASSWORD
      case Keyboard.Decimal => TYPE_CLASS_NUMBER | TYPE_NUMBER_FLAG_DECIMAL
      case Keyboard.Phone   => TYPE_CLASS_PHONE
      case Keyboard.Email   => text(TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
      case Keyboard.Url     => text(TYPE_TEXT_VARIATION_URI)
      case Keyboard.Text    => text(TYPE_TEXT_VARIATION_NORMAL)
    }
  }

  /** A TextArea: an EditText whose text starts at the top. A drag inside it scrolls its text while there is text to
    * scroll to that way, and the screen after that; without this the screen's own ScrollView takes every drag.
    */
  def area(context: Context): EditText = {
    val e = new EditText(context) {
      private var downY = 0f
      override def onTouchEvent(event: MotionEvent): Boolean = {
        event.getActionMasked match {
          case MotionEvent.ACTION_DOWN =>
            downY = event.getY
            hold(canScrollVertically(1) || canScrollVertically(-1))
          case MotionEvent.ACTION_MOVE if event.getY != downY =>
            hold(canScrollVertically(if event.getY < downY then 1 else -1))
          case _ => ()
        }
        super.onTouchEvent(event)
      }
      private def hold(mine: Boolean): Unit =
        if getParent != null then getParent.requestDisallowInterceptTouchEvent(mine)
    }
    e.setInputType(inputType(TextInput.default, WidgetKind.TextArea))
    e.setGravity(Gravity.TOP | Gravity.START)
    e
  }

  /** The hints autofill services know. The platform's constants cover the first ones; the rest are the strings
    * AndroidX's `HintConstants` gives, which services read the same way.
    */
  private def autofillHint(hint: ContentHint): String =
    hint match {
      case ContentHint.Username      => View.AUTOFILL_HINT_USERNAME
      case ContentHint.Password      => View.AUTOFILL_HINT_PASSWORD
      case ContentHint.EmailAddress  => View.AUTOFILL_HINT_EMAIL_ADDRESS
      case ContentHint.PhoneNumber   => View.AUTOFILL_HINT_PHONE
      case ContentHint.PersonName    => View.AUTOFILL_HINT_NAME
      case ContentHint.StreetAddress => View.AUTOFILL_HINT_POSTAL_ADDRESS
      case ContentHint.PostalCode    => View.AUTOFILL_HINT_POSTAL_CODE
      case ContentHint.NewPassword   => "newPassword"
      case ContentHint.OneTimeCode   => "smsOTPCode"
    }

  /** `submitted` runs on the keyboard's action key, and on a hardware Return. Then the keyboard goes away, unless
    * `submitted` moved the focus. Android's own answer to the key is not used: for "Next" it would move the focus
    * again, from wherever `submitted` had put it.
    */
  def onSubmit(e: EditText)(submitted: => Unit): Unit =
    e.setOnEditorActionListener {
      (
        _:     TextView,
        _:     Int,
        event: KeyEvent
      ) =>
        // A hardware Return arrives with its event, going down and coming up; the action key without one.
        if event == null || event.getAction == KeyEvent.ACTION_DOWN then {
          submitted
          if e.hasFocus then unfocus(e)
        }
        true
    }

  /** Fields to focus once they are in a window. Weak, so that one never shown is not kept. */
  private val waiting: java.util.Set[EditText] =
    java.util.Collections.newSetFromMap(java.util.WeakHashMap[EditText, java.lang.Boolean]())

  private def keyboard(v: View): InputMethodManager =
    v.getContext.getSystemService(Context.INPUT_METHOD_SERVICE).asInstanceOf[InputMethodManager]

  /** Focus `e` and bring the keyboard up, as a tap does. A view takes neither until it is in a window, and the keyboard
    * comes only for a window that has the focus itself.
    */
  def focus(e: EditText): Unit =
    if !e.isAttachedToWindow then {
      val _ = waiting.add(e)
      e.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener {

        def onViewAttachedToWindow(v: View): Unit = {
          v.removeOnAttachStateChangeListener(this)
          // Its siblings are still being attached: the turn after, it can be focused.
          val _ = v.post(() => if waiting.remove(e) && v.isAttachedToWindow then focus(e))
        }

        def onViewDetachedFromWindow(v: View): Unit = ()

      })
    } else if e.requestFocus() then {
      if e.hasWindowFocus then { val _ = keyboard(e).showSoftInput(e, 0) }
      else
        e.getViewTreeObserver.addOnWindowFocusChangeListener(new ViewTreeObserver.OnWindowFocusChangeListener {
          def onWindowFocusChanged(has: Boolean): Unit =
            if has then {
              e.getViewTreeObserver.removeOnWindowFocusChangeListener(this)
              val _ = e.post(() => if e.hasFocus then { val _ = keyboard(e).showSoftInput(e, 0) })
            }
        })
    }

  def unfocus(e: EditText): Unit = {
    val _ = waiting.remove(e)
    if e.hasFocus then {
      val _ = keyboard(e).hideSoftInputFromWindow(e.getWindowToken, 0)
      e.clearFocus()
    }
  }

}
