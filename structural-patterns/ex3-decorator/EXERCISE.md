# Exercise 3: Decorator - "A Pipeline of Byte-Stream Decorators"

**Difficulty:** advanced | **Time:** 120-150 min | **Files you edit:** `CountingSource`, `LimitedSource`,
`HexDecodingSource`, `ChecksumSource`, plus a new `ANSWERS.md`. You may add new classes.
Do not edit `ByteSource`, `ChunkedSource`, the exception classes or `Main`.

## Scenario
Uploads arrive as a stream. `ByteSource` is a pull-based byte stream with the same contract as `java.io.InputStream`
(read its Javadoc: it is part of the specification). `ChunkedSource` is the concrete component: it serves an array in
small, arbitrary-sized pieces. You will build four decorators that can be stacked in any order.

```
cd ex3-decorator
javac -d out src/*.java && java -cp out Main
```

## Rules shared by every decorator
1. **The `ByteSource` contract holds for every decorator**, including the argument checks, never returning 0 for a
   positive `len`, and `IOException` for a read after `close()`.
2. A read with `len == 0` returns 0 and never touches the delegate.
3. **close():** closes the delegate exactly once, however many times `close()` is called. If the delegate's `close()`
   throws, that exception propagates from the first call; the decorator is closed regardless, and later calls do
   nothing.
4. A null delegate is a `NullPointerException`.
5. Once a decorator has returned -1, every further read returns -1 (unless a failure is specified below).

## `CountingSource(delegate)`
`bytesRead()` returns the total number of bytes this decorator has delivered to its callers.

## `LimitedSource(delegate, maxBytes)`
`maxBytes < 0` is an `IllegalArgumentException`. Never delivers more than `maxBytes` bytes. Once `maxBytes` bytes
have been delivered, the next `read` looks for excess by reading **exactly one byte** from the delegate: if the
delegate is at its end, the result is -1; otherwise `PayloadTooLargeException`.

## `HexDecodingSource(delegate)`
The delegate supplies ASCII text; this decorator supplies the bytes it encodes.
* Digits are `0-9`, `a-f`, `A-F`, in any mix of case, two digits per byte.
* ASCII whitespace (space, `\n`, `\r`, `\t`) is ignored wherever it appears.
* Any other character: `MalformedHexException`.
* An odd number of digits in total: `MalformedHexException`, reported only after every complete byte before the
  dangling digit has been delivered.
* Correct results regardless of how the delegate fragments the text and how many bytes the caller requests.

## `ChecksumSource(delegate)`
The delegate supplies a payload followed by a 4-byte big-endian CRC-32 (`java.util.zip.CRC32`) of that payload.
This decorator supplies the payload only: the four trailer bytes are never exposed.
* Every payload byte is delivered as it arrives. Verification happens when the delegate ends: the read call that
  would otherwise return -1 throws `ChecksumMismatchException` if the CRC does not match, or if the delegate
  supplied fewer than 4 bytes in total. After such a failure every further read throws `ChecksumMismatchException`.
* A valid stream ends with -1.
* Correct results regardless of how the delegate fragments the data and how many bytes the caller requests.

## Write-up (`ANSWERS.md`, 3-6 sentences each)
1. Why decorators instead of one subclass per combination? How many subclasses would those four features need?
2. Give an example from this exercise where the order of decorators changes the observable behaviour, and one where it
   does not.
3. A decorator must preserve the *contract* of the interface, not just its signature. Which parts of the contract forced
   state into your decorators?
4. `java.io` uses `FilterInputStream` as a common base. Did you introduce a base class? What does it buy you, and what
   does it risk?
5. Classify `ChecksumSource`: Decorator, Proxy or Adapter? Justify.
6. Who owns the delegate's lifetime? Discuss what happens if a decorator's constructor throws after receiving a
   delegate.

## Stretch
Write `static <T> Optional<T> find(ByteSource top, Class<T> type)` that returns the first decorator of the given type
found by walking down a stack. Decide what the decorators must expose for this to work, and how you avoid breaking
encapsulation.
