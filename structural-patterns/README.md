# Advanced Design-Pattern Exercises (Java), Set 2: Structural Patterns

Three hands-on exercises: **Composite, Proxy, Decorator.** Each is a self-checking mini project: compilable starter
code with `TODO`s, a written spec, and a test harness (`Main`). There are no solutions and no hints in this bundle;
the specs say *what* to build, never *how*.

| # | Pattern | Scenario | Topics |
|---|---|---|---|
| 1 | Composite | Project cost tree | Parent links, cached aggregates, structural integrity, very deep trees |
| 2 | Proxy | Four proxies for a blob store | Caching, concurrency, virtual and protection proxies, `java.lang.reflect.Proxy` |
| 3 | Decorator | Byte-stream pipeline | Contract-preserving wrappers, fragmented input, resource lifecycle, stacking order |

## Requirements
JDK 17 or newer. Developed and verified on JDK 21. No build tool, no dependencies.

## Run
```
cd ex1-composite
javac -d out src/*.java && java -cp out Main
```
Or run everything: `./run-all.sh`. A harness exits with status 0 only when all of its checks pass, and otherwise
prints what was expected and what it saw. All starters compile as shipped.

## Ground rules
* Edit only the files that an exercise's `EXERCISE.md` lists. You may add new classes. Files marked `DO NOT MODIFY`
  are the test rig.
* Do the write-ups. The code proves it works; the answers show whether you understand why.
* Suggested order: 1, 2, 3. Total time: 6-8 hours.
