---
title: A database
---
# A database

SQLite, through Java's own `java.sql`, with a list of changes that brings an old user's database up to date.

{{show Database.scala}}

- **Opening it:** `Shopping.open(Sqlite.open(storage.dirs, "shopping.db"))`, with
  `import thicket.sqlite.NativeSqlite.given` on Linux, Mac and iPhone, or the one from `AndroidSqlite` on Android.
- **Showing it:** `all` is a ZIO effect, so it goes where a server's answer would, as in [A list that loads](list.md).
- **Always `prepareStatement`** for anything the user typed, never text put together by hand.
- **In a test:** `SqliteDriver.fromJdbc(new org.sqlite.JDBC())`, with `org.xerial:sqlite-jdbc`.
