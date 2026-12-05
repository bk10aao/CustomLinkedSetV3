# Custom Linked Set V3

Standalone implementation of a hash-table and doubly-linked-list-based `Set` with predictable insertion-order iteration,
`null` element support, and Red-Black tree bin fallback for high hash contention.

Rather than wrapping a separate map instance, `CustomLinkedSet` manages its own power-of-two bucket array alongside a
doubly-linked list (`head` to `tail`) preserving insertion order, deferring bucket allocation until first insertion,
bounding upfront pre-allocation in bulk operations, and upgrading colliding buckets to Red-Black trees (`TreeNode`)
when capacity and collision thresholds are met.

## Build and Test

1. To build and test the project run command `./gradlew clean build`
2. To test the project run command `./gradlew clean test`

## Performance Advantages & Architectural Optimizations

`CustomLinkedSet` (V3) is a standalone, insertion-ordered set backed by a separate-chaining hash table, an internal
doubly-linked list (`head` to `tail`), and Red-Black tree bins for heavy hash collisions.

### 1. Direct `Node<E>` Storage Without `Map.Entry` or a `PRESENT` Sentinel/Boolean
Unlike map-backed sets that wrap keys in `Map.Entry` objects alongside a dummy `PRESENT` value or boolean flag,
`CustomLinkedSet` stores elements directly in its own `Node<E>` (`hash`, `element`, `next`, `before`, and `after`),
upgrading to `TreeNode<E>` only for treeified buckets. Dropping that extra boolean field saves per-entry memory
(including field and object/padding overhead across large sets), avoiding per-entry dummy-field overhead and keeping
node storage focused on set membership, bucket structure, and insertion order.

### 2. Red-Black Tree Bucket Fallback & Untreeification
When a non-tree bucket reaches `TREEIFY_THRESHOLD` (`8`) nodes on insertion:
- If the backing table is `null` or smaller than `MIN_TREEIFY_CAPACITY` (`64`), the set resizes instead of treeifying.
- Once table capacity is at least `64`, the bucket converts into a Red-Black tree (`TreeNode`), giving $O(\log k)$
  search, insertion, and removal within heavily colliding bins.
- Keys implementing `Comparable` (such as `String` or self-typed `Comparable<T>`) are ordered by `compareTo` when
  hashes match, with deterministic tie-breaking (`tieBreakOrder` using class name and `System.identityHashCode`) for
  non-comparable or equal-comparison colliding elements.
- When deletions (`removeTreeNode`) or table splits (`split`) reduce a bin to `UNTREEIFY_THRESHOLD` (`6`) or fewer nodes
  (or leave the tree without sufficient depth), it converts back (`untreeify`) to plain singly-linked `Node<E>` entries.

### 3. Lazy Backing Table Allocation
Constructors record `INITIAL_TABLE_CAPACITY`, `loadFactor`, and `threshold` without allocating the `Node<E>[]` array
upfront. The bucket array is allocated on first insertion via `add(E)` (or when `ensureCapacity` expands capacity during
a non-empty `addAll`), avoiding wasted allocation for empty or lazily populated sets.

### 4. Bounded Pre-Sizing on Bulk Insertion
`CustomLinkedSet(Collection)` and `addAll(Collection)` estimate and pre-size capacity using `capacityFor` and
`ensureCapacity` (`tableSizeFor` scaled by `loadFactor` and clamped to `MAXIMUM_CAPACITY`), reducing intermediate
resizes during bulk loads. Upfront pre-allocation in `addAll` and `ensureCapacity` is capped at
`MAXIMUM_PREALLOCATE_CAPACITY` (`1 << 20`) to guard against excessive allocation from inflated collection sizes.

### 5. Threshold-Aware `removeAll` and `retainAll`
For non-`Set` arguments larger than `SET_CONVERSION_THRESHOLD` (`16`), `removeAll` and `retainAll` wrap the argument in
a temporary `HashSet` (`lookup`), avoiding repeated linear scans on large collections while skipping `HashSet` allocation
for small collections (`<= 16` elements). When given a `Set` argument with `c.size() < size()`, `removeAll` iterates
directly over `c` and calls `remove(o)`.

### 6. Predictable Insertion Order Alongside Treeified Bins
`CustomLinkedSet` maintains global insertion order via `head`/`tail` and `before`/`after` pointers on `Node<E>`
(including `TreeNode<E>`), independently of bucket chain (`next`/`previous`) and Red-Black tree (`parent`/`left`/`right`)
links. Appending via `linkTail` and unlinking via `unlink` preserve encounter order, re-inserting an existing element
leaves its iteration position unchanged, and `treeifyBin` re-wires `before`/`after` links onto the new `TreeNode<E>`
instances.

### 7. Proven Hash Table & Iterator Techniques (Parity, Not Advantage)
The following design choices mirror standard JDK collection patterns for parity and predictability:

- Power-of-two table capacity (`tableSizeFor`) and bitwise bucket masking `(table.length - 1) & h`
- Secondary hash mixing `h ^ (h >>> 16)` (`HASH_BITS_TO_SHIFT = 16`) with `0` hash for `null` elements
- Fail-fast `modCount` / `expectedModCount` checking in `iterator().next()` and `iterator().remove()`
- `Spliterator` reporting `Spliterator.DISTINCT | Spliterator.ORDERED`

### 8. Independent Implementation
`CustomLinkedSet` does not wrap `java.util.HashMap` or `java.util.LinkedHashMap`, keeping its `Node<E>` and
`TreeNode<E>` structures, lazy/capped allocation rules, treeification/untreeification logic, and doubly-linked list
invariants self-contained.

## Trade-Offs & Architectural Limitations

### 1. Temporary `HashSet` Allocation in Bulk Operations
When `removeAll` or `retainAll` receives a non-`Set` collection with more than `SET_CONVERSION_THRESHOLD` (`16`)
elements, creating `new HashSet<>(c)` incurs short-lived heap allocation and hashing overhead on each call, which can
increase young-generation GC pressure on repeated bulk operations.

### 2. Tree Node & Collision Tie-Breaker Overhead
`TreeNode<E>` adds Red-Black tree and bucket-chain fields (`previous`, `parent`, `left`, `right`, `isRed`) on top of
`Node<E>`, and treeification/balancing/untreeification introduces extra pointer updates during heavy collisions.
Additionally, colliding non-`Comparable` elements (or distinct `Comparable` elements that compare equal) fall back to
`tieBreakOrder` (`Class.getName()` and `System.identityHashCode`), which has no total ordering guarantee across arbitrary
hash collisions beyond tree structure invariants.

### 3. Extra Doubly-Linked List Pointers per Node
Every `Node<E>` carries `before` and `after` pointers in addition to `hash`, `element`, and `next` (plus object header
overhead), increasing per-element memory footprint compared to an unordered set in exchange for $O(1)$ unlinking from
the insertion-order sequence.

### 4. Manual `clone()` Reconstruction
`clone()` performs a shallow copy via `super.clone()` and rebuilds the table, `head`/`tail` pointers, and `size` by
iterating `this.head` and calling `add(node.element)`. Re-inserting in encounter order also re-evaluates resize and
treeification thresholds on the clone, so any changes to `Node<E>`/`TreeNode<E>` fields or set invariants must stay
aligned with `clone()`.

### 5. Best-Effort Fail-Fast Semantics Only
`modCount` detects structural modifications (`add`, `clear`, `remove`) made outside the iterator after creation, except
for `Iterator.remove()`, which updates `expectedModCount = modCount`. Fail-fast behavior is best-effort and not a
substitute for external synchronization under concurrent access.

### 6. Fixed Load Factor and `MAXIMUM_CAPACITY` Ceiling
`loadFactor` is `final` after construction, and table capacity is capped at `MAXIMUM_CAPACITY` (`1 << 30`). Once a set
reaches `MAXIMUM_CAPACITY`, further growth cannot expand the bucket array beyond that ceiling.

## Time Complexity

| Operation                                                |                                V3                                 |                                JDK                                | Winner  |
|:---------------------------------------------------------|:-----------------------------------------------------------------:|:-----------------------------------------------------------------:|:-------:|
| **`constructor()`**                                      |                              $O(1)$                               |                              $O(1)$                               | **Tie** |
| **`constructor(int initialCapacity)`**                   |                              $O(1)$                               |                              $O(1)$                               | **Tie** |
| **`constructor(int initialCapacity, float loadFactor)`** |                              $O(1)$                               |                              $O(1)$                               | **Tie** |
| **`constructor(Collection<? extends E> c)`**             |                      $O(N)$ / $O(N \log N)$                       |                      $O(N)$ / $O(N \log N)$                       | **Tie** |
| **`add(E e)`**                                           |           **$O(1)$** (Amortized)<br>$O(\log N)$ (Worst)           |           **$O(1)$** (Amortized)<br>$O(\log N)$ (Worst)           | **Tie** |
| **`addAll(Collection<? extends E> c)`**                  |                      $O(M)$ / $O(M \log N)$                       |                      $O(M)$ / $O(M \log N)$                       | **Tie** |
| **`clear()`**                                            |                              $O(C)$                               |                              $O(C)$                               | **Tie** |
| **`clone()`**                                            |                            $O(N + C)$                             |                            $O(N + C)$                             | **Tie** |
| **`contains(Object o)`**                                 |              **$O(1)$** (Avg)<br>$O(\log N)$ (Worst)              |              **$O(1)$** (Avg)<br>$O(\log N)$ (Worst)              | **Tie** |
| **`containsAll(Collection<?> c)`**                       |                      $O(M)$ / $O(M \log N)$                       |                      $O(M)$ / $O(M \log N)$                       | **Tie** |
| **`equals(Object o)`**                                   |                      $O(N)$ / $O(N \log N)$                       |                      $O(N)$ / $O(N \log N)$                       | **Tie** |
| **`hashCode()`**                                         |                            $O(N + C)$                             |                            $O(N + C)$                             | **Tie** |
| **`isEmpty()`**                                          |                              $O(1)$                               |                              $O(1)$                               | **Tie** |
| **`iterator()`**                                         | $O(1)$ (Avg Init) / $O(C)$ (Worst Init)<br>$O(N + C)$ (Traversal) | $O(1)$ (Avg Init) / $O(C)$ (Worst Init)<br>$O(N + C)$ (Traversal) | **Tie** |
| **`remove(Object o)`**                                   |              **$O(1)$** (Avg)<br>$O(\log N)$ (Worst)              |              **$O(1)$** (Avg)<br>$O(\log N)$ (Worst)              | **Tie** |
| **`removeAll(Collection<?> c)`**                         |                            $O(N + M)$                             |                            $O(N + M)$                             | **Tie** |
| **`retainAll(Collection<?> c)`**                         |                            $O(N + M)$                             |                            $O(N + M)$                             | **Tie** |
| **`size()`**                                             |                              $O(1)$                               |                              $O(1)$                               | **Tie** |
| **`spliterator()`**                                      |              $O(1)$ (Init)<br>$O(N + C)$ (Traversal)              |              $O(1)$ (Init)<br>$O(N + C)$ (Traversal)              | **Tie** |
| **`toArray()`**                                          |                            $O(N + C)$                             |                            $O(N + C)$                             | **Tie** |
| **`toArray(T[] a)`**                                     |                            $O(N + C)$                             |                            $O(N + C)$                             | **Tie** |
| **`toString()`**                                         |                            $O(N + C)$                             |                            $O(N + C)$                             | **Tie** |

## Space Complexity

| Operation / Structure                                    |                                             V3                                              |                             JDK                              | Winner  |
|:---------------------------------------------------------|:-------------------------------------------------------------------------------------------:|:------------------------------------------------------------:|:-------:|
| **`constructor()`**                                      |                                           $O(1)$                                            |                            $O(1)$                            | **Tie** |
| **`constructor(int initialCapacity)`**                   |                                           $O(1)$                                            |                            $O(1)$                            | **Tie** |
| **`constructor(int initialCapacity, float loadFactor)`** |                                           $O(1)$                                            |                            $O(1)$                            | **Tie** |
| **`constructor(Collection<? extends E> c)`**             |                                         $O(N + C)$                                          |                          $O(N + C)$                          | **Tie** |
| **`add(E e)`**                                           |                $O(1)$ *(Amortized / no resize)*<br>$O(C)$ *(When resizing)*                 | $O(1)$ *(Amortized / no resize)*<br>$O(C)$ *(When resizing)* | **Tie** |
| **`addAll(Collection<? extends E> c)`**                  |                                           $O(C)$                                            |                            $O(C)$                            | **Tie** |
| **`clear()`**                                            |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`clone()`**                                            |                                         $O(N + C)$                                          |                          $O(N + C)$                          | **Tie** |
| **`contains(Object o)`**                                 |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`containsAll(Collection<?> c)`**                       |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`equals(Object o)`**                                   |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`hashCode()`**                                         |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`isEmpty()`**                                          |                                           $O(1)$                                            |                            $O(1)$                            | **Tie** |
| **`iterator()`**                                         |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`remove(Object o)`**                                   |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`removeAll(Collection<?> c)`**                         | $O(\min(M, N))$ *(Auxiliary when wrapping large non-`Set` `c` in a `HashSet`)*<br> / $O(1)$ | $O(\min(M, N))$ / $O(1)$ *(Depending on `Set`/lookup path)*  | **Tie** |
| **`retainAll(Collection<?> c)`**                         | $O(\min(M, N))$ *(Auxiliary when wrapping large non-`Set` `c` in a `HashSet`)*<br> / $O(1)$ | $O(\min(M, N))$ / $O(1)$ *(Depending on `Set`/lookup path)*  | **Tie** |
| **`size()`**                                             |                                           $O(1)$                                            |                            $O(1)$                            | **Tie** |
| **`spliterator()`**                                      |                                    $O(1)$ *(Auxiliary)*                                     |                     $O(1)$ *(Auxiliary)*                     | **Tie** |
| **`toArray()`**                                          |                                           $O(N)$                                            |                            $O(N)$                            | **Tie** |
| **`toArray(T[] a)`**                                     |                                           $O(N)$                                            |                            $O(N)$                            | **Tie** |
| **`toString()`**                                         |                                           $O(N)$                                            |                            $O(N)$                            | **Tie** |

### Asymptotic Variables & Parameters

- **$N$**: The number of elements currently stored in the set (i.e., `size()`).
- **$M$**: The number of elements contained in the target collection passed as an argument to bulk operations (e.g., `addAll`, `containsAll`, `removeAll`, `retainAll`).
- **$C$**: The current capacity (size) of the internal hash table backing array (the number of buckets).