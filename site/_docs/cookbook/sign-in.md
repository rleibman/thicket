---
title: Signing in
---
# Signing in

An email and a password, a button that waits for both, and what went wrong said on the same screen.

{{show SignIn.scala}}

- **`TextInput`** tells the platform what a field is for. The phone shows the right keyboard, offers the saved password,
  and corrects nothing.
- **Return goes on:** from the email to the password, and from there it signs in.
- **The button is off** while there is nothing to send and while it is being sent, so nobody sends it twice.

## Its test

{{show SignInSpec.scala}}
