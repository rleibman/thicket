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

package thicket.signals

import scala.collection.mutable
import scala.util.control.NonFatal

/** Evidence that the surrounding code runs inside a reactive computation, and that reads performed here are therefore
  * *tracked*. Only the library can create it, so `signal()` is impossible outside `computed`/`effect`/`untracked`-free
  * positions.
  */
final class Tracking private[signals] ()

private[signals] object State {

  inline val Clean = 0
  inline val Check = 1 // a (transitive) dependency may have changed
  inline val Dirty = 2 // a direct dependency definitely changed

}

/** A node others can depend on. */
private[signals] trait Source {

  /** Bumped only when the node's value actually changes (`!=`). */
  private[signals] def version: Long

  /** Bring this node up to date, recomputing if necessary. */
  private[signals] def validate(): Unit

  /** Waiting to be recomputed, so `version` may be about to change. */
  private[signals] def stale: Boolean

  /** Insertion-ordered, so propagation order is still creation order, and a set, so adding and removing one observer is
    * O(1). It was a buffer scanned on every add and remove, which made N rows reading one shared signal O(N²) to mount
    * and to unmount (review 2026-10-20, P2-10).
    */
  private[signals] def observers: mutable.LinkedHashSet[Computation]

  final private[signals] def addObserver(c: Computation): Unit = observers += c

  final private[signals] def removeObserver(c: Computation): Unit = observers -= c

  /** Push phase: mark direct observers Dirty, transitive observers Check. */
  final private[signals] def markObserversDirty(): Unit = observers.foreach(_.markDirty())

}

/** What one run has read, in order, with the version each source had when it was read. */
final private[signals] class Reads(capacity: Int) {

  private var read: Array[Source] = new Array(math.max(capacity, 4))
  private var at:   Array[Long] = new Array(read.length)
  private var size: Int = 0

  /** Where `s` was put, for [[seen]]. */
  def add(s: Source): Int = {
    if size == read.length then {
      read = java.util.Arrays.copyOf(read.asInstanceOf[Array[AnyRef]], size * 2).asInstanceOf[Array[Source]]
      at = java.util.Arrays.copyOf(at, size * 2)
    }
    read(size) = s
    at(size) = s.version
    size += 1
    size - 1
  }

  /** The version is the one it has now: a computed is brought up to date after it is added. */
  def seen(index: Int): Unit = at(index) = read(index).version

  def sources: Array[Source] = read.slice(0, size)

  def versions: Array[Long] = java.util.Arrays.copyOf(at, size)

  def sameAs(deps: Array[Source]): Boolean =
    size == deps.length && {
      var i = 0
      while i < size && (read(i) eq deps(i)) do i += 1
      i == size
    }

  /** Each source once, with the version it had when it was first read: what the run did with that one is out of date if
    * it has changed since.
    */
  def distinct: Reads = {
    val out = new Reads(size)
    val had = mutable.HashSet.empty[Source]
    var i = 0
    while i < size do {
      if had.add(read(i)) then out.at(out.add(read(i))) = at(i)
      i += 1
    }
    out
  }

}

/** A node that derives from other nodes: `Computed` or `Effect`. */
private[signals] trait Computation extends Disposable {

  private[signals] var state:       Int = State.Dirty
  private[signals] var deps:        Array[Source] = Array.empty
  private[signals] var depVersions: Array[Long] = Array.empty
  private[signals] var disposed:    Boolean = false

  /** Waiting in the runtime's queue. An effect marked Check and then Dirty in one propagation was queued twice. */
  private[signals] var queued: Boolean = false

  /** How often this has run in the flush numbered `countedIn`; see [[Runtime.flush]]. */
  private[signals] var runs:      Int = 0
  private[signals] var countedIn: Long = -1

  /** The owner that will dispose this, told when it is disposed first so it stops holding it. */
  private[signals] var ownedBy: Owner | Null = null

  /** Effects are scheduled when marked; computeds are pulled lazily. */
  private[signals] def isEffect: Boolean

  private[signals] def recompute(): Unit

  private[signals] def observersOfSelf: mutable.LinkedHashSet[Computation]

  final private[signals] def markDirty(): Unit =
    if !disposed && state != State.Dirty then {
      val wasClean = state == State.Clean
      state = State.Dirty
      if isEffect then Runtime.schedule(this)
      if wasClean then markDownstreamCheck()
    }

  final private[signals] def markCheck(): Unit =
    if !disposed && state == State.Clean then {
      state = State.Check
      if isEffect then Runtime.schedule(this)
      markDownstreamCheck()
    }

  final private[signals] def markDownstreamCheck(): Unit = observersOfSelf.foreach(_.markCheck())

  /** Pull phase: validate dependencies depth-first, then recompute if needed. */
  final private[signals] def updateIfNecessary(): Unit =
    if !disposed then {
      if state == State.Check then {
        var i = 0
        var dirty = false
        while i < deps.length && !dirty do {
          // A dependency that fails to recompute has changed as far as this node is concerned:
          // recomputing reads it again, which rethrows inside this node's own run, where the
          // failure is recorded against it rather than leaving it stuck in Check.
          try deps(i).validate()
          catch { case NonFatal(_) => dirty = true }
          // Still stale: it wrote to something it had read, and is out of date again already.
          if !dirty && (deps(i).version != depVersions(i) || deps(i).stale) then dirty = true
          i += 1
        }
        state = if dirty then State.Dirty else State.Clean
      }
      if state == State.Dirty then recompute()
    }

  /** Run `body` with this node as the tracking observer, then relink dependencies. */
  final private[signals] def trackDependencies[A](body: Tracking ?=> A): A = {
    val prevObserver = Runtime.observer
    val prevCollected = Runtime.collected
    Runtime.observer = this
    val reads = new Reads(deps.length)
    Runtime.collected = reads
    try {
      val result = body(using Runtime.tracking)
      relink(reads)
      result
    } catch {
      case e: Throwable =>
        // Keep the graph consistent: still relink to whatever was read before the
        // failure, so a later retry sees the same edges.
        relink(reads)
        throw e
    } finally {
      Runtime.observer = prevObserver
      Runtime.collected = prevCollected
    }
  }

  /** Subscribes to what this run read, and to nothing else. A source that has changed since it was read makes this node
    * out of date again: on a first run there was no edge yet for that change to travel along, so it was lost (review
    * 2027-01-01, P1-14).
    */
  private def relink(collected: Reads): Unit =
    // Disposed during its own run: subscribing now would hold it for its sources' whole lives.
    if !disposed then {
      // Unchanged dependencies are the common case, and skipping the resubscribe is what keeps a wide fan-out linear.
      val fresh = if collected.sameAs(deps) then collected else collected.distinct
      if !fresh.sameAs(deps) then {
        val sources = fresh.sources
        // A set, as comparing every old dependency with every new one dropped frames from about 2 000 of them.
        val kept = mutable.HashSet.from(sources)
        deps.foreach(d => if !kept(d) then d.removeObserver(this))
        sources.foreach(_.addObserver(this))
        deps = sources
      }
      depVersions = fresh.versions
      markIfMovedOn()
    }

  private def markIfMovedOn(): Unit = {
    var moved = false
    var stale = false
    var i = 0
    while i < deps.length && !moved do {
      if deps(i).version != depVersions(i) then moved = true
      else if deps(i).stale then stale = true
      i += 1
    }
    if moved then markDirty() else if stale then markCheck()
  }

  final private[signals] def unlinkAll(): Unit = {
    var i = 0
    while i < deps.length do {
      deps(i).removeObserver(this)
      i += 1
    }
    deps = Array.empty
    depVersions = Array.empty
  }

  /** Also lets go of its owner's reference: a computation disposed on its own — an effect a component tore down early —
    * used to stay in its owner's child list for the owner's whole life (review 2026-10-20, P2-11).
    */
  def dispose(): Unit =
    if !disposed then {
      disposed = true
      unlinkAll()
      state = State.Clean
      val o = ownedBy
      if o != null then {
        ownedBy = null
        o.forget(this)
      }
    }

}

/** Global, single-threaded reactive runtime state. */
private[signals] object Runtime {

  val tracking: Tracking = new Tracking()

  // `null` is used deliberately in these two hot fields: an Option allocation per
  // tracked read is measurable at the 1 µs/node budget (N-05 analogue). Deviation
  // from the "no null" house style is confined to this object.
  var observer:  Computation | Null = null
  var collected: Reads | Null = null

  private val pending:    mutable.ArrayDeque[Computation] = mutable.ArrayDeque.empty
  private var batchDepth: Int = 0
  private var flushing:   Boolean = false

  /** Effects are leaves, so they share this one, which stays empty. */
  val noObservers: mutable.LinkedHashSet[Computation] = mutable.LinkedHashSet.empty

  /** An effect that has run this often in one flush is taken to be changing what it reads, for ever. */
  private val maxRuns = 1000
  private var flushes: Long = 0

  def track(s: Source): Unit = {
    val c = collected
    if c != null then { val _ = c.add(s) }
  }

  def schedule(c: Computation): Unit =
    if !c.queued then {
      c.queued = true
      pending += c
    }

  def batched[A](body: => A): A = {
    ThreadGuard.check("Signal.batch")
    thenFlush {
      batchDepth += 1
      try body
      finally batchDepth -= 1
    }
  }

  /** Runs `body` and then the effects it scheduled, also when it fails. Its own error is then the one thrown, with the
    * flush's added to it: the other way round hid the cause.
    */
  def thenFlush[A](body: => A): A = {
    val result =
      try body
      catch {
        case e: Throwable =>
          try maybeFlush()
          catch { case NonFatal(more) => if more ne e then e.addSuppressed(more) }
          throw e
      }
    maybeFlush()
    result
  }

  def maybeFlush(): Unit = if batchDepth == 0 then flush()

  /** Runs every scheduled effect. Errors are collected so that one failing effect cannot leave the rest of the graph
    * stale; the first is rethrown afterwards, to the write that caused them.
    *
    * A failed effect is **not** re-queued. It is left Clean, linked to whatever it read before it threw, so the next
    * change to one of those reruns it — and nothing else does. It used to be re-queued, which made every later write
    * anywhere in the app re-run it and throw the same error at a writer that had nothing to do with it (review
    * 2026-10-20, P0-3b).
    *
    * An effect that goes on changing what it reads is stopped after `maxRuns` runs, with an error that says so. It used
    * to hang the app without a word.
    */
  def flush(): Unit =
    if !flushing then {
      flushing = true
      flushes += 1
      var errors: List[Throwable] = Nil
      try
        while pending.nonEmpty do {
          val c = pending.removeHead()
          c.queued = false
          try {
            stopIfEndless(c)
            c.updateIfNecessary()
          } catch {
            case NonFatal(e) => errors = e :: errors
          }
        }
      finally flushing = false
      errors.reverse match {
        case Nil       => ()
        case e :: Nil  => throw e
        case e :: more =>
          more.foreach(e.addSuppressed)
          throw e
      }
    }

  private def stopIfEndless(c: Computation): Unit = {
    if c.countedIn != flushes then {
      c.countedIn = flushes
      c.runs = 0
    }
    c.runs += 1
    if c.runs > maxRuns then {
      // Up to date as far as the graph knows, so that the next change still reaches it.
      c.deps.foreach(d =>
        try d.validate()
        catch { case NonFatal(_) => () }
      )
      c.state = State.Clean
      throw new IllegalStateException(
        s"An effect ran $maxRuns times for one change and was stopped: it changes a signal that it reads, so each run " +
          "causes the next. Read that signal with `.now`, or stop writing once the value is right."
      )
    }
  }

}
