# Exercise 3: Facade — Answers

## 1. Facade vs. Mediator vs. Saga / Process Manager
A **Facade** provides a simplified, unified entry point to a set of independent subsystems for an external caller, without subsystems knowing about the facade or each other. A **Mediator** centralizes *peer-to-peer* collaboration among colleague objects that hold references to the mediator to coordinate with one another. A **Saga / Process Manager** orchestrates multi-step workflows across independent services with explicit forward steps and compensating actions when later steps fail. What we built is structurally a **Facade** on the outside (one call `placeOrder` hiding four subsystems) whose internal execution logic implements an orchestrated **Saga** with reverse compensation.

## 2. Idempotency design and concurrency trade-offs
`OrderFacade` separates long-lived `CONFIRMED` results (`confirmedResults` `ConcurrentHashMap`) from active executions (`inFlight` `ConcurrentHashMap<String, CompletableFuture<OrderResult>>`). Using `inFlight.putIfAbsent(requestId, mine)` gives single-flight deduplication per `requestId`: concurrent duplicates await the leader's `CompletableFuture` so `charge()` executes once, while distinct `requestId`s never contend on a global lock. An alternative—a `synchronized` method or single coarse lock—would serialize unrelated orders, while a `ReentrantLock` map requires careful reference counting to avoid race conditions when removing finished locks. Because failures are never placed into `confirmedResults` and the future is removed in `finally`, subsequent retries after any failure execute cleanly.

## 3. Two strategies for handling a failed refund after a charge
When `charge()` succeeds, `createShipment()` fails, and `refund()` also fails, the system is left in an inconsistent state that cannot be undone synchronously. Two real-world strategies are: (1) **Persistent compensation outbox / retry queue**, which durably records a `PendingRefund(orderId, chargeId, amount)` job before returning `SHIPPING_FAILED` so a background worker retries idempotent refunds with exponential backoff; and (2) **Reconciliation + alerting / manual ops queue**, where an automated ledger job compares payment provider charges against confirmed orders and flags mismatches for operator resolution. I would add the **persistent compensation outbox** first because most refund failures are transient network/gateway errors that resolve automatically within seconds to minutes without human intervention.

## 4. When `charge()` throws a `RuntimeException` (e.g., timeout)
If `charge()` throws a timeout `RuntimeException`, the outcome at the payment gateway is **ambiguous**: the request may never have reached the processor, or the processor may have captured the funds and the HTTP response was lost. Because we do not even have a confirmed `chargeId` returned from `charge()`, blind compensation is risky—skipping refund could leave a charged customer unrefunded, whereas issuing an unkeyed refund could fail or create discrepancies. Therefore, the payment call itself must pass a deterministic **idempotency key** (`orderId` / `requestId`) to the payment gateway, and compensation (or an async reconciliation job) must query the gateway by that idempotency key or issue an idempotent `refundByOrderId` / `voidByIdempotencyKey` before assuming no charge occurred.

## 5. Returning `OrderResult` vs. throwing exceptions
Returning an `OrderResult` value object is ideal when failures like `OUT_OF_STOCK` or `PAYMENT_FAILED` are normal, expected domain outcomes that callers handle uniformly in UI/API responses without `try/catch` boilerplate or stack-trace overhead. You should rather **throw exceptions** when the failure violates a precondition or invariant the caller must not ignore (such as `IllegalArgumentException` on invalid input), when the caller is inside a declarative transaction boundary that rolls back on thrown exceptions, or when propagating failures across layers that separate success return types from error handling (`CompletableFuture` failures, RPC error codes).

## Stretch: Crash recovery with `OrderJournal`
```java
public enum Step { STARTED, RESERVED_ITEM, CHARGED, SHIPPED, COMPENSATING, DONE }
public interface OrderJournal {
    void append(String orderId, Step step, String payload); // e.g., itemId:qty or chargeId
    List<JournalEntry> incompleteOrders();
    void markDone(String orderId);
}
```
Before each side-effecting call (`reserve`, `charge`, `createShipment`), `OrderFacade` appends an intent/completion record to `OrderJournal`. On startup, a recovery loop scans `incompleteOrders()`: if `SHIPPED` is recorded, it only needs to trigger best-effort notification and `markDone`; otherwise it enters `COMPENSATING`, refunds any recorded `chargeId` (using `orderId` as an idempotency key if `CHARGED` was only in-intent), releases all recorded `RESERVED_ITEM` entries in reverse order, and calls `markDone(orderId)`.
