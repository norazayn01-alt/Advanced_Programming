# Exercise 2: Proxy - "Four Proxies for One Blob Store"

**Difficulty:** advanced | **Time:** 150-180 min | **Files you edit:** `CachingBlobStore`, `LazyBlobStore`,
`AccessControlBlobStore`, `Proxies`, plus a new `ANSWERS.md`. You may add new classes. Do not edit anything else.

## Scenario
`BlobStore` is the subject interface. `RemoteBlobStore` is a slow, fault-injectable implementation that counts its
calls. You will put four different kinds of proxy in front of it.

```
cd ex2-proxy
javac -d out src/*.java && java -cp out Main
```
All store methods throw the checked `StoreException` family. `AccessDeniedException` is unchecked.
Every proxy must be safe to call from many threads at once, and must let the subject's exceptions through unchanged
unless stated otherwise.

## Part A - `CachingBlobStore(subject, maxEntries, maxBytes)`  (caching proxy)
`maxEntries >= 1` and `maxBytes >= 1`, otherwise `IllegalArgumentException`; a null subject is a
`NullPointerException`.

* **read(key):** served from the cache when present; otherwise read from the subject and cached.
  A blob is never cached if it is larger than `maxBytes`, and caching it must not evict anything else.
  A missing blob (`BlobNotFoundException`) is reported every time and never cached.
* **write(key, data):** written through to the subject; on success the cache holds the new data for that key (subject
  to the size rule above; a too-large value means the key is dropped from the cache). On failure the key is evicted
  from the cache and the exception propagates.
* **delete(key):** deleted on the subject; the key is evicted from the cache whether or not the subject call succeeds.
* **exists(key):** `true` without calling the subject if the key is cached; otherwise delegated. Never cached.
* **Capacity:** when the number of entries exceeds `maxEntries` or the total cached bytes exceed `maxBytes`, the
  least recently used entries are evicted until both limits hold. A hit and a write both count as a use.
* **Isolation:** the cache never shares arrays with callers or with the subject, in either direction.
* **Concurrency:**
  * Simultaneous reads of the same uncached key result in exactly one subject read. Every waiting caller receives
    the same data, or the same exception. A failure is not cached; a later read tries again.
  * Reads of different keys never wait for each other.
  * A read that began before a write or delete of the same key completed must never leave a stale entry in the
    cache afterwards. A read that begins after a write or delete has completed never returns data older than that
    write, even if an older read of the same key is still in flight.
* Observers: `cachedEntries()`, `cachedBytes()`, `isCached(key)`.

## Part B - `LazyBlobStore(factory)`  (virtual proxy)
The subject is created from `factory` on the first call to any store method, and never before.
* The factory runs at most once successfully, even if many threads make the first call simultaneously.
* If the factory throws, the exception propagates unchanged and nothing is remembered: the next call tries again.
* A factory that returns `null` causes `IllegalStateException` (and nothing is remembered).
* `isInitialized()` reports whether a subject currently exists.
* A null factory is a `NullPointerException`.

## Part C - `AccessControlBlobStore(subject, currentRole, audit)`  (protection proxy)
| Operation | Minimum role |
|---|---|
| `read`, `exists` | `READER` |
| `write` | `WRITER` |
| `delete` | `ADMIN` |

(`Role` is ordered `READER < WRITER < ADMIN`.)
* `currentRole` is consulted exactly once per call, at call time. A `null` role is never allowed.
* Before the subject is touched, every attempt is reported to `audit` as one string:
  `ALLOWED <role> <operation> <key>` or `DENIED <role> <operation> <key>`, with `<operation>` one of
  `read`, `write`, `delete`, `exists` and a missing role printed as `null`.
* A denied call throws `AccessDeniedException` and never reaches the subject.
* A null constructor argument is a `NullPointerException`.

## Part D - `Proxies.withRetry(type, target, maxAttempts, retryable)`  (dynamic proxy)
Returns an object implementing the interface `type`, built with `java.lang.reflect.Proxy`, that forwards every call
to `target`:
* If a call throws a `Throwable` that `retryable` accepts, the call is repeated, up to `maxAttempts` attempts in total.
  `Error`s are never retried.
* When the call finally fails, the caller sees exactly the exception the target threw: same instance, never wrapped
  (no `InvocationTargetException`, no `UndeclaredThrowableException`).
* `default` methods of the interface are forwarded to the target like any other method.
* `equals`, `hashCode` and `toString` are answered by the proxy itself and never forwarded or retried:
  `equals` is identity of the proxy, `hashCode` is `System.identityHashCode(proxy)`, and `toString` returns
  `"Retrying[" + target + "]"`.
* It must work for any interface, not only `BlobStore`.
* `type` null, `target` null or `retryable` null: `NullPointerException`. `type` not an interface, or
  `maxAttempts < 1`: `IllegalArgumentException`.

## Write-up (`ANSWERS.md`, 3-6 sentences each)
1. Proxy and Decorator both wrap an object behind the same interface. State the difference in intent, and say which
   of your four classes you would call a proxy and which you would be willing to call a decorator.
2. What does a virtual proxy promise its callers, and where can the illusion leak?
3. Compare a hand-written proxy with a `java.lang.reflect.Proxy`: type safety, performance, debuggability, and the
   treatment of checked exceptions.
4. Would you put `withRetry` in front of `write`? What properties must an operation have to be safe to retry?
5. State the consistency guarantees `CachingBlobStore` gives, and a realistic situation in which they do not hold.

## Stretch
Add expiry: entries older than a time-to-live (from an injected clock) are treated as absent. Decide what the
concurrency rules of Part A mean for an entry that expires while a read of it is in flight.
