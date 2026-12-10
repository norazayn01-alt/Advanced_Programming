# Advanced Programming

Course repository organized by topic.

## Topics
- [`design-patterns/`](./design-patterns) — Singleton, Factory Method, Facade, and Adapter exercises in Java.
- [`structural-patterns/`](./structural-patterns) — Composite, Proxy, and Decorator exercises in Java.

## Running Exercises
```bash
./design-patterns/run-all.sh
./structural-patterns/run-all.sh
```
Or run any exercise individually:
```bash
cd structural-patterns/ex1-composite
javac -d out src/*.java && java -cp out Main
```
