# Exercise 1: Composite - "The Project Cost Tree"

**Difficulty:** advanced | **Time:** 90-120 min | **Files you edit:** `Task`, `Phase`, plus a new `ANSWERS.md`.
You may add new classes. Do not edit `PlanNode`, `PlanVisitor` or `Main`.

## Scenario
A project plan is a tree. A `Task` (leaf) has a cost in cents. A `Phase` (composite) groups tasks and other phases.
Clients treat both uniformly through `PlanNode`.

```
cd ex1-composite
javac -d out src/*.java && java -cp out Main
```

## `PlanNode` contract (given)
`name()`, `totalCents()`, `leafCount()`, `parent()`, `path()`, `preOrder()`, `deepCopy()`, `accept(visitor)`.
Read the Javadoc in `PlanNode.java`.

## Rules common to both classes
* A name that is null, blank, or contains `/` is rejected with `IllegalArgumentException`. A negative cost is
  rejected with `IllegalArgumentException` (constructor and `setCostCents`).
* `parent()` is empty for a node that is not attached to a phase.
* `path()` is computed from the node's *current* position: names from the root of its tree down to the node, joined
  by `/`. A detached node's path is its own name.
* `accept` calls `visitTask` for a `Task` and `visitPhase` for a `Phase`.
* `deepCopy()` returns a new, detached, independent node of the same shape. Nothing is shared with the original.
  The phases of a copy start with `recomputeCount() == 0`.

## `Task`
`costCents()`, `setCostCents(long)`. `totalCents()` is its own cost, `leafCount()` is 1, `preOrder()` is the node itself.

## `Phase`
* `add(child)` returns the phase itself. Checks, in this order:
  `null` child -> `NullPointerException`; the child is this phase or one of its ancestors ->
  `IllegalArgumentException`; the child already has a parent -> `IllegalStateException`; a child with the same name
  already exists in this phase -> `IllegalArgumentException`. A rejected `add` changes nothing.
* `remove(child)` removes a *direct* child (by identity), detaches it, and returns `true`; otherwise returns `false`
  and changes nothing.
* `children()` returns the current children in insertion order as a read-only list.
* `find(relativePath)` resolves a `/`-separated path of names *relative to this phase*. `""` is the phase itself.
  Returns empty if any segment is missing or empty, or would descend through a `Task`.
* `totalCents()` is the sum of the children's totals (0 for an empty phase).
* `leafCount()` is the number of `Task`s in the subtree.
* `preOrder()`: this phase first, then every descendant depth-first, children in insertion order.

### Cached totals
`totalCents()` of a phase is computed lazily and cached. `recomputeCount()` returns how many times *this phase* has
actually recomputed its total since it was created.
* Repeated calls with no change in between recompute nothing.
* `Task.setCostCents`, `Phase.add` and `Phase.remove` invalidate the totals of exactly the phases above the change.
  Phases elsewhere keep their caches.
* A phase that already holds a valid cached total keeps it when it is attached to another phase.

### Scale
`add`, `totalCents`, `leafCount`, `preOrder`, `path` and `setCostCents` must work on a chain of 20,000 nested phases.
The harness runs that check on a thread with a 256 KB stack.

Not thread-safe by design: no synchronization is required.

## Write-up (`ANSWERS.md`, 3-6 sentences each)
1. Transparency vs. safety: `add` and `remove` exist only on `Phase`, not on `PlanNode`. What does that cost and buy
   you? Describe the alternative and when you would choose it.
2. Your tree has parent pointers. List the invariants they introduce and which operations must maintain them.
3. Describe how your design keeps the cached totals correct, and argue that it can never return a stale value.
4. When is a visitor preferable to adding a new method to `PlanNode`? When is it worse?
5. What would change if two threads could edit the same tree?

## Stretch
Add `Phase.moveTo(Phase target)` on nodes so that a move is atomic: if the target rejects the node, the node
must remain exactly where it was.
