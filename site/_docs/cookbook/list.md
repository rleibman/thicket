---
title: A list that loads
---
# A list that loads

Rows under headings. It loads when it opens, can be pulled down to reload, and a row can be swiped away.

{{show Meals.scala}}

- **The list stays in one `Var`,** which reloading and deleting both change. The rows that are still there stay where
  they are, and so does the scrolling.
- **Three states to remember:** nothing yet, nothing at all, and something went wrong. Each says so in words.
- **On a computer** the swipe is in the row's right-click menu, and pulling down is Ctrl+R or ⌘R.
- **Call `reload()`** where you make the model, so that the list loads by itself the first time.
