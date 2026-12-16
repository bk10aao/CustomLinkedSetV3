# Custom Linked Set V3

Standalone implementation of a hash-table and doubly-linked-list-based `Set` with predictable insertion-order iteration,
`null` element support, and Red-Black tree bin fallback for high hash contention.

Rather than wrapping a separate map instance, `CustomLinkedSet` manages its own power-of-two bucket array alongside a
doubly-linked list (`head` to `tail`) preserving insertion order, deferring bucket allocation until first insertion,
bounding upfront pre-allocation in bulk operations, and upgrading colliding buckets to Red-Black trees (`TreeNode`)
when capacity and collision thresholds are met.

## Table of Contents

- [Build and Test](#build-and-test)
- [Performance Advantages & Architectural Optimizations](#performance-advantages--architectural-optimizations)
- [Design Highlights](#design-highlights)
- [Trade-Offs & Architectural Limitations](#trade-offs--architectural-limitations)
- [Related Versions](#related-versions)
- [Time Complexity](#time-complexity)
- [Space Complexity](#space-complexity)
- [Asymptotic Variables & Parameters](#asymptotic-variables--parameters)
- [Performance](#performance)
  - [Benchmark Environment](#benchmark-environment)
  - [Key Takeaways](#key-takeaways)
  - [Legend & Notes](#legend--notes)
  - [V3 vs JDK HashSet](#v3-vs-jdk-hashset)
  - [V3 vs V2](#v3-vs-v2)
  - [V3 vs V1](#v3-vs-v1)
- [Performance Charts](#performance-charts)
  - [Heat Maps](#heat-maps)
  - [Geometric](#geometric)
  - [Grouped Graphs](#grouped-graphs)
  - [V1 vs V2 vs V3 vs JDK](#v1-vs-v2-vs-v3-vs-jdk-performance)
  - [V3 vs JDK](#v3-vs-jdk)
  - [V3 vs V2](#v3-vs-v2)
  - [V3 vs V1](#v3-vs-v1)

## Build and Test

1. To build and test the project run command `./gradlew clean build`
2. To test the project run command `./gradlew clean test`

## Performance Advantages & Architectural Optimizations

`CustomLinkedSet` (V3) is a standalone, insertion-ordered set backed by a separate-chaining hash table, an internal
doubly-linked list (`head` to `tail`), and Red-Black tree bins for heavy hash collisions.

- **Lower per-element node overhead:** Stores elements directly in `Node<E>` / `TreeNode<E>` without a `Map.Entry`
  wrapper or dummy `PRESENT` value/boolean field.
- **Avoided upfront & runaway allocation:** Defers bucket array allocation until needed and caps bulk pre-allocation at
  `MAXIMUM_PREALLOCATE_CAPACITY` (`1 << 20`).
- **Bounded collision scaling & threshold-aware bulk ops:** Upgrades colliding buckets (`>= 8` nodes when capacity `>= 64`)
  to Red-Black trees, untreeifies (`<= 6` nodes), and adapts `removeAll` / `retainAll` around `SET_CONVERSION_THRESHOLD` (`16`).

See **Design Highlights** and **Trade-Offs & Architectural Limitations** below for full implementation details and complexity bounds.

## Design Highlights

#### 1. Direct `Node<E>` Storage Without `Map.Entry` or a `PRESENT` Sentinel/Boolean
Unlike map-backed sets that wrap keys in `Map.Entry` objects alongside a dummy `PRESENT` value or boolean flag,
`CustomLinkedSet` stores elements directly in its own `Node<E>` (`hash`, `element`, `next`, `before`, and `after`),
upgrading to `TreeNode<E>` only for treeified buckets. Dropping a `PRESENT` reference saves 4 bytes per node under
compressed OOPs (or 1 byte for a `boolean` flag)—and up to 8 bytes total per node if removing that field crosses an
8-byte alignment boundary (e.g., shrinking a 32-byte padded node to 24 bytes), saving $4N$ to $8N$ bytes across $N$
entries alongside avoiding extra wrapper/entry overhead.

#### 2. Red-Black Tree Bucket Fallback & Untreeification
When a new insertion into a non-tree bucket passes `binCount >= TREEIFY_THRESHOLD - 1` (`TREEIFY_THRESHOLD = 8`,
i.e., once the bin reaches 8 nodes):
- If the backing table is `null` or smaller than `MIN_TREEIFY_CAPACITY` (`64`), the set resizes instead of treeifying.
- Once table capacity is at least `64`, the bucket converts into a Red-Black tree (`TreeNode`), giving $O(\log k)$
  search, insertion, and removal within heavily colliding bins.
- Keys implementing `Comparable` (such as `String` or self-typed `Comparable<T>`) are ordered by `compareTo` when
  hashes match, with deterministic tie-breaking (`tieBreakOrder` using class name and `System.identityHashCode`) for
  non-comparable or equal-comparison colliding elements.
- When deletions (`removeTreeNode`) or table splits (`split`) reduce a bin to `UNTREEIFY_THRESHOLD` (`6`) or fewer nodes
  (or leave the tree without sufficient depth), it converts back (`untreeify`) to plain singly-linked `Node<E>` entries.

#### 3. Lazy Backing Table Allocation
Constructors record `INITIAL_TABLE_CAPACITY`, `loadFactor`, and `threshold` without allocating the `Node<E>[]` array
upfront. The bucket array is allocated on first insertion via `add(E)` (or when `ensureCapacity` expands capacity during
a non-empty `addAll`), avoiding wasted allocation for empty or lazily populated sets.

#### 4. Bounded Pre-Sizing on Bulk Insertion
`CustomLinkedSet(Collection)` and `addAll(Collection)` estimate and pre-size capacity using `capacityFor` and
`ensureCapacity` (`tableSizeFor` scaled by `loadFactor` and clamped to `MAXIMUM_CAPACITY`), reducing intermediate
resizes during bulk loads. Upfront pre-allocation in `addAll` and `ensureCapacity` is capped at
`MAXIMUM_PREALLOCATE_CAPACITY` (`1 << 20`) to guard against excessive allocation from inflated collection sizes.

#### 5. Threshold-Aware `removeAll` and `retainAll`
For non-`Set` arguments larger than `SET_CONVERSION_THRESHOLD` (`16`), `removeAll` and `retainAll` wrap the argument in
a temporary `HashSet` (`lookup`), avoiding repeated linear scans on large collections while skipping `HashSet` allocation
for small collections (`<= 16` elements). When given a `Set` argument with `c.size() < size()`, `removeAll` iterates
directly over `c` and calls `remove(o)`.

#### 6. Predictable Insertion Order Alongside Treeified Bins
`CustomLinkedSet` maintains global insertion order via `head`/`tail` and `before`/`after` pointers on `Node<E>`
(including `TreeNode<E>`), independently of bucket chain (`next`/`previous`) and Red-Black tree (`parent`/`left`/`right`)
links. Appending via `linkTail` and unlinking via `unlink` preserve encounter order, re-inserting an existing element
leaves its iteration position unchanged, and `treeifyBin` re-wires `before`/`after` links onto the new `TreeNode<E>`
instances.

#### 7. Proven Hash Table & Iterator Techniques (Parity, Not Advantage)
The following design choices mirror standard JDK collection patterns for parity and predictability:

- Power-of-two table capacity (`tableSizeFor`) and bitwise bucket masking `(table.length - 1) & h`
- Secondary hash mixing `h ^ (h >>> 16)` (`HASH_BITS_TO_SHIFT = 16`) with `0` hash for `null` elements
- Fail-fast `modCount` / `expectedModCount` checking in `iterator().next()` and `iterator().remove()`
- `Spliterator` reporting `Spliterator.DISTINCT | Spliterator.ORDERED`

#### 8. Independent Implementation
`CustomLinkedSet` does not wrap `java.util.HashMap` or `java.util.LinkedHashMap`, keeping its `Node<E>` and
`TreeNode<E>` structures, lazy/capped allocation rules, treeification/untreeification logic, and doubly-linked list
invariants self-contained.

## Trade-Offs & Architectural Limitations

#### 1. Temporary `HashSet` Allocation in Bulk Operations
When `removeAll` or `retainAll` receives a non-`Set` collection with more than `SET_CONVERSION_THRESHOLD` (`16`)
elements, creating `new HashSet<>(c)` incurs short-lived heap allocation and hashing overhead on each call, which can
increase young-generation GC pressure on repeated bulk operations.

#### 2. Tree Node & Collision Tie-Breaker Overhead
`TreeNode<E>` adds Red-Black tree and bucket-chain fields (`previous`, `parent`, `left`, `right`, `isRed`) on top of
`Node<E>`, and treeification/balancing/untreeification introduces extra pointer updates during heavy collisions.
Additionally, colliding non-`Comparable` elements (or distinct `Comparable` elements that compare equal) fall back to
`tieBreakOrder` (`Class.getName()` and `System.identityHashCode`), which has no total ordering guarantee across arbitrary
hash collisions beyond tree structure invariants.

#### 3. Extra Doubly-Linked List Pointers per Node
Every `Node<E>` carries `before` and `after` pointers in addition to `hash`, `element`, and `next` (plus object header
overhead), increasing per-element memory footprint compared to an unordered set in exchange for $O(1)$ unlinking from
the insertion-order sequence.

#### 4. Manual `clone()` Reconstruction
`clone()` performs a shallow copy via `super.clone()` and rebuilds the table, `head`/`tail` pointers, and `size` by
iterating `this.head` and calling `add(node.element)`. Re-inserting in encounter order also re-evaluates resize and
treeification thresholds on the clone, so any changes to `Node<E>`/`TreeNode<E>` fields or set invariants must stay
aligned with `clone()`.

#### 5. Best-Effort Fail-Fast Semantics Only
`modCount` detects structural modifications (`add`, `clear`, `remove`) made outside the iterator after creation, except
for `Iterator.remove()`, which updates `expectedModCount = modCount`. Fail-fast behavior is best-effort and not a
substitute for external synchronization under concurrent access.

#### 6. Fixed Load Factor and `MAXIMUM_CAPACITY` Ceiling
`loadFactor` is `final` after construction, and table capacity is capped at `MAXIMUM_CAPACITY` (`1 << 30`). Once a set
reaches `MAXIMUM_CAPACITY`, further growth cannot expand the bucket array beyond that ceiling.

## Related Versions

- **Version 1** (hash-table and doubly-linked-list implementation with node recycling) can be found [here](https://github.com/bk10aao/CustomLinkedSet).
- **Version 2** (backed by a Java `HashMap`) can be found [here](https://github.com/bk10aao/CustomLinkedSetV2).

All methods implemented are identical to those found in the Java [Set](https://docs.oracle.com/javase/8/docs/api/java/util/Set.html) interface.

## Time Complexity

| Operation                                                |                                  V3                                   |                                  JDK                                  | Winner  |
|:---------------------------------------------------------|:---------------------------------------------------------------------:|:---------------------------------------------------------------------:|:-------:|
| **`constructor()`**                                      |                                $O(1)$                                 |                                $O(1)$                                 | **Tie** |
| **`constructor(int initialCapacity)`**                   |                                $O(1)$                                 |                                $O(1)$                                 | **Tie** |
| **`constructor(int initialCapacity, float loadFactor)`** |                                $O(1)$                                 |                                $O(1)$                                 | **Tie** |
| **`constructor(Collection<? extends E> c)`**             |                        $O(N)$ / $O(N \log N)$                         |                        $O(N)$ / $O(N \log N)$                         | **Tie** |
| **`add(E e)`**                                           |           **$O(1)$** *(Amortized)*<br>$O(\log N)$ *(Worst)*           |           **$O(1)$** *(Amortized)*<br>$O(\log N)$ *(Worst)*           | **Tie** |
| **`addAll(Collection<? extends E> c)`**                  |                        $O(M)$ / $O(M \log N)$                         |                        $O(M)$ / $O(M \log N)$                         | **Tie** |
| **`clear()`**                                            |                                $O(C)$                                 |                                $O(C)$                                 | **Tie** |
| **`clone()`**                                            |                              $O(N + C)$                               |                              $O(N + C)$                               | **Tie** |
| **`contains(Object o)`**                                 |              **$O(1)$** *(Avg)*<br>$O(\log N)$ *(Worst)*              |              **$O(1)$** *(Avg)*<br>$O(\log N)$ *(Worst)*              | **Tie** |
| **`containsAll(Collection<?> c)`**                       |                        $O(M)$ / $O(M \log N)$                         |                        $O(M)$ / $O(M \log N)$                         | **Tie** |
| **`equals(Object o)`**                                   |                        $O(N)$ / $O(N \log N)$                         |                        $O(N)$ / $O(N \log N)$                         | **Tie** |
| **`hashCode()`**                                         |                                $O(N)$                                 |                                $O(N)$                                 | **Tie** |
| **`isEmpty()`**                                          |                                $O(1)$                                 |                                $O(1)$                                 | **Tie** |
| **`iterator()`**                                         |                $O(1)$ *(Init)*<br>$O(N)$ *(Traversal)*                |              $O(1)$ *(Init)*<br>$O(N + C)$ *(Traversal)*              | **Tie** |
| **`remove(Object o)`**                                   |              **$O(1)$** *(Avg)*<br>$O(\log N)$ *(Worst)*              |              **$O(1)$** *(Avg)*<br>$O(\log N)$ *(Worst)*              | **Tie** |
| **`removeAll(Collection<?> c)`**                         | $O(N + M)$ *(Avg / Hashed)*<br>$O(N \cdot M)$ *(Unindexed small `c`)* | $O(N + M)$ *(Avg / Hashed)*<br>$O(N \cdot M)$ *(Unindexed small `c`)* | **Tie** |
| **`retainAll(Collection<?> c)`**                         | $O(N + M)$ *(Avg / Hashed)*<br>$O(N \cdot M)$ *(Unindexed small `c`)* | $O(N + M)$ *(Avg / Hashed)*<br>$O(N \cdot M)$ *(Unindexed small `c`)* | **Tie** |
| **`size()`**                                             |                                $O(1)$                                 |                                $O(1)$                                 | **Tie** |
| **`spliterator()`**                                      |                $O(1)$ *(Init)*<br>$O(N)$ *(Traversal)*                |              $O(1)$ *(Init)*<br>$O(N + C)$ *(Traversal)*              | **Tie** |
| **`toArray()`**                                          |                                $O(N)$                                 |                                $O(N)$                                 | **Tie** |
| **`toArray(T[] a)`**                                     |                                $O(N)$                                 |                                $O(N)$                                 | **Tie** |
| **`toString()`**                                         |                                $O(N)$                                 |                                $O(N)$                                 | **Tie** |

## Space Complexity

| Operation                                                |                                    V3                                     |                                    JDK                                    | Winner  |
|:---------------------------------------------------------|:-------------------------------------------------------------------------:|:-------------------------------------------------------------------------:|:-------:|
| **`constructor()`**                                      |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |
| **`constructor(int initialCapacity)`**                   |                           $O(1)$ *(Lazy table)*                           |                          $O(C)$ *(Eager table)*                           | **V3**  |
| **`constructor(int initialCapacity, float loadFactor)`** |                           $O(1)$ *(Lazy table)*                           |                          $O(C)$ *(Eager table)*                           | **V3**  |
| **`constructor(Collection<? extends E> c)`**             |                                $O(N + C)$                                 |                                $O(N + C)$                                 | **Tie** |
| **`add(E e)`**                                           |             $O(1)$ *(No resize)*<br>$O(C')$ *(When resizing)*             |             $O(1)$ *(No resize)*<br>$O(C')$ *(When resizing)*             | **Tie** |
| **`addAll(Collection<? extends E> c)`**                  |                 $O(C' + M)$ *(New nodes & table growth)*                  |                $O(C' + M)$ *(New entries & table growth)*                 | **Tie** |
| **`clear()`**                                            |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`clone()`**                                            |                                $O(N + C)$                                 |                                $O(N + C)$                                 | **Tie** |
| **`contains(Object o)`**                                 |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`containsAll(Collection<?> c)`**                       |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`equals(Object o)`**                                   |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`hashCode()`**                                         |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`isEmpty()`**                                          |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |
| **`iterator()`**                                         |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`remove(Object o)`**                                   |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`removeAll(Collection<?> c)`**                         | $O(M)$ *(Temp `HashSet` if `c` non-`Set` & > 16)*<br>$O(1)$ *(Otherwise)* | $O(M)$ *(Temp `HashSet` if `c` non-`Set` & > 16)*<br>$O(1)$ *(Otherwise)* | **Tie** |
| **`retainAll(Collection<?> c)`**                         | $O(M)$ *(Temp `HashSet` if `c` non-`Set` & > 16)*<br>$O(1)$ *(Otherwise)* | $O(M)$ *(Temp `HashSet` if `c` non-`Set` & > 16)*<br>$O(1)$ *(Otherwise)* | **Tie** |
| **`size()`**                                             |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |
| **`spliterator()`**                                      |                           $O(1)$ *(Auxiliary)*                            |                           $O(1)$ *(Auxiliary)*                            | **Tie** |
| **`toArray()`**                                          |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |
| **`toArray(T[] a)`**                                     |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |
| **`toString()`**                                         |                                  $O(1)$                                   |                                  $O(1)$                                   | **Tie** |

### Asymptotic Variables & Parameters

- **$N$**: The number of elements currently stored in the set (i.e., `size()`).
- **$M$**: The number of elements contained in the target collection passed as an argument to bulk operations (e.g., `addAll`, `containsAll`, `removeAll`, `retainAll`).
- **$C$**: The current capacity (size) of the internal hash table backing array (the number of buckets).
- **$C'$**: The newly allocated capacity of the internal hash table backing array after resizing or reallocation (e.g., in V2 `addAll`).

## Performance

### Benchmark Environment

Performance benchmarks were executed locally on:
- **Machine:** MacBook Air (`Mac14,2`)
- **Chip:** Apple M2 (8-core CPU: 4 Performance, 4 Efficiency)
- **Memory:** 24 GB unified memory
- **OS:** macOS
- **Runtime:** JDK `21.0.1` (IntelliJ / run configuration; system CLI `java -version` reported OpenJDK `21.0.7`)

### Key Takeaways

`CustomLinkedSet` (V3) trades extra per-node insertion-order pointers (`before`/`after`), optional Red-Black tree bin
overhead, and occasional temporary `HashSet` allocations on large non-`Set` bulk operations in exchange for lower
baseline node overhead (no `Map.Entry` wrapper or `PRESENT` sentinel), deferred bucket allocation, capped bulk
pre-allocation, and major speedups on large `removeAll` / `retainAll` calls over unindexed collections. Across the
10K–100K benchmark suite on JDK 21, V3 consistently leads in construction, `addAll`, `clone`, `equals`, `removeIf`, and
large list-backed bulk operations, while JDK `HashSet` or V2 retain advantages in specific edge cases such as heavy
collision-bucket or tree-bin lookups, `treeifyBinOnAdd` / `untreeifyOnRemove`, and small unindexed `removeAll` inputs.

### Legend & Notes

- **Speedup ratio (`<N>x`):** Values greater than `1.00x` indicate V3 ran faster than the comparison baseline
  (`JDK HashSet` or `V2`); values below `1.00x` indicate the comparison baseline ran faster.
- **`≈`:** Marks values within the near-parity / measurement-noise band around `1.00x` (or where variance across runs
  makes the difference marginal).
- **`Tie`:** Indicates negligible overall difference across the tested sizes (typically a geometric mean right around
  `0.95x–1.03x` with mixed per-size leaders).

### V3 vs JDK HashSet

| Operation                                   |   10K   |   20K   |   30K   |   40K   |   50K   |   60K   |    70K    |    80K    |    90K    |   100K    | Geometric Mean | Winner |
|:--------------------------------------------|:-------:|:-------:|:-------:|:-------:|:-------:|:-------:|:---------:|:---------:|:---------:|:---------:|:--------------:|:------:|
| `new Set()`                                 |  2.30x  |  2.31x  |  2.29x  |  2.28x  |  2.30x  |  2.29x  |   2.29x   |   2.31x   |   2.29x   |   2.29x   |     2.30x      |   V3   |
| `new Set(capacity)`                         |  1.86x  |  1.86x  |  1.86x  |  1.87x  |  1.88x  |  1.89x  |   1.89x   |   1.89x   |   1.87x   |   1.86x   |     1.87x      |   V3   |
| `new Set(capacity, loadFactor)`             |  1.85x  |  1.85x  |  1.86x  |  1.86x  |  1.83x  |  1.81x  |   1.82x   |   1.83x   |   1.82x   |   1.80x   |     1.83x      |   V3   |
| `new Set(collection)`                       |  1.61x  |  1.54x  |  1.53x  |  1.52x  |  1.30x  |  1.32x  |   1.19x   |  1.08x≈   |   1.17x   |   1.20x   |     1.34x      |   V3   |
| `add(E)`                                    |  1.43x  |  1.44x  |  1.41x  |  1.45x  | 1.05x≈  | 1.04x≈  |   1.06x   |  1.08x≈   |   1.10x   |   1.09x   |     1.20x      |   V3   |
| `addAll(collection)`                        |  1.96x  |  1.95x  |  1.98x  |  1.83x  |  1.53x  |  1.54x  |   1.49x   |   1.49x   |   1.50x   |   1.65x   |     1.68x      |   V3   |
| `clear()`                                   | 1.00x≈  | 0.99x≈  | 1.00x≈  | 0.99x≈  | 1.02x≈  |  0.72x  |  0.81x≈   |  1.17x≈   |   1.56x   |  0.94x≈   |     1.00x      |  Tie   |
| `clone()`                                   |  1.78x  |  1.80x  |  1.77x  |  1.78x  |  1.30x  |  1.31x  |   1.31x   |   1.26x   |   1.23x   |   1.25x   |     1.46x      |   V3   |
| `contains(collision)`                       |  0.54x  |  0.52x  |  0.53x  |  0.53x  |  0.53x  |  0.52x  |   0.54x   |   0.52x   |   0.52x   |   0.53x   |     0.53x      |  JDK   |
| `contains(hit)`                             |  1.20x  |  1.11x  |  1.12x  |  1.12x  |  1.20x  |  1.11x  |   1.11x   |   1.09x   |   1.15x   |   1.14x   |     1.13x      |   V3   |
| `contains(miss)`                            |  1.13x  |  1.27x  |  1.32x  |  1.26x  |  1.30x  |  1.28x  |   1.29x   |   1.23x   |   1.22x   |   1.31x   |     1.26x      |   V3   |
| `contains(null)`                            |  1.58x  |  1.58x  |  1.56x  |  1.57x  |  1.58x  |  1.57x  |   1.58x   |   1.56x   |   1.58x   |   1.57x   |     1.57x      |   V3   |
| `contains(treeComparable)`                  |  0.51x  |  0.56x  |  1.47x  |  0.73x  | 1.01x≈  |  1.78x  |  1.00x≈   |  1.14x≈   |  0.98x≈   |   0.51x   |     0.89x      |  JDK   |
| `contains(treeNonComparable)`               |  0.64x  |  0.62x  |  0.61x  |  0.63x  |  0.60x  |  0.62x  |   0.62x   |   0.61x   |   0.59x   |   0.62x   |     0.62x      |  JDK   |
| `containsAll(collection)`                   |  1.14x  |  1.16x  | 0.99x≈  |  1.12x  |  1.06x  |  1.09x  |  0.99x≈   |  1.01x≈   |   1.09x   |   1.07x   |     1.07x      |   V3   |
| `edge: bulk & equals`                       |  1.76x  |  1.94x  |  1.75x  |  2.03x  |  1.76x  |  2.09x  |   2.08x   |   1.93x   |   2.09x   |   2.08x   |     1.95x      |   V3   |
| `edge: constructor & capacity`              | 1.04x≈  | 1.04x≈  | 1.03x≈  |  1.07x  |  1.07x  |  1.08x  |   1.08x   |   1.08x   |   1.83x   |   1.83x   |     1.18x      |   V3   |
| `edge: iterator.remove & toArray`           | 1.00x≈  | 1.00x≈  | 1.00x≈  | 1.00x≈  | 1.00x≈  | 1.00x≈  |  1.00x≈   |  1.00x≈   |  1.00x≈   |  1.00x≈   |     1.00x      |  Tie   |
| `edge: nulls & NullPointerException guards` |  3.63x  |  2.10x  |  2.02x  |  2.01x  |  2.02x  |  2.02x  |   2.14x   |   2.13x   |   2.07x   |   2.10x   |     2.19x      |   V3   |
| `edge: unlink & buckets`                    |  0.71x  |  0.83x  |  0.76x  |  0.66x  |  0.61x  |  0.63x  |   0.70x   |   0.62x   |   0.68x   |   0.68x   |     0.68x      |  JDK   |
| `equals(other)`                             |  1.17x  |  1.21x  |  1.29x  |  1.35x  |  1.34x  |  1.34x  |   1.35x   |   1.35x   |   1.34x   |   1.34x   |     1.30x      |   V3   |
| `hashCode()`                                |  1.08x  |  1.08x  |  1.10x  |  1.07x  |  1.08x  |  1.07x  |   1.07x   |   1.07x   |   1.08x   |   1.09x   |     1.08x      |   V3   |
| `isEmpty()`                                 |  1.20x  |  1.20x  |  1.19x  |  1.19x  |  1.20x  |  1.19x  |   1.20x   |   1.20x   |   1.20x   |   1.20x   |     1.20x      |   V3   |
| `iterator()`                                | 0.97x≈  | 0.97x≈  | 0.98x≈  | 0.97x≈  | 0.98x≈  | 0.97x≈  |  0.97x≈   |  0.97x≈   |  0.99x≈   |  0.99x≈   |     0.98x      |  Tie   |
| `iterator.remove()`                         |  1.33x  |  1.45x  |  1.43x  |  1.44x  |  1.45x  |  1.44x  |   1.46x   |   1.51x   |   1.74x   |   1.23x   |     1.44x      |   V3   |
| `remove + add(collision)`                   |  0.57x  |  0.57x  |  0.56x  |  0.56x  |  0.55x  |  0.55x  |   0.56x   |   0.57x   |   0.57x   |   0.56x   |     0.56x      |  JDK   |
| `remove + add(fresh)`                       | 0.99x≈  | 1.07x≈  |  1.26x  | 1.17x≈  |  1.67x  |  1.87x  |   2.04x   |   1.93x   |  1.45x≈   |   1.44x   |     1.45x      |   V3   |
| `remove + add(hit)`                         |  1.24x  |  1.25x  |  1.25x  |  1.26x  |  1.19x  |  1.21x  |   1.17x   |   1.18x   |   1.26x   |   1.22x   |     1.22x      |   V3   |
| `remove + add(null)`                        |  1.38x  |  1.43x  |  1.45x  |  1.42x  |  1.44x  |  1.45x  |   1.34x   |   1.44x   |   1.47x   |   1.43x   |     1.42x      |   V3   |
| `remove(hit)`                               |  1.26x  |  1.23x  |  1.30x  |  1.29x  |  1.20x  |  1.17x  |   1.18x   |   1.19x   |   1.20x   |   1.29x   |     1.23x      |   V3   |
| `remove(miss)`                              |  1.20x  |  1.10x  |  1.16x  |  1.20x  |  1.14x  |  1.15x  |   1.16x   |   1.15x   |   1.15x   |   1.17x   |     1.16x      |   V3   |
| `removeAll(equalSizeList)`                  | 224.91x | 541.38x | 635.46x | 852.02x | 736.54x | 961.71x | 1,055.28x | 1,265.24x | 1,319.53x | 1,584.69x |    815.68x     |   V3   |
| `removeAll(largerSet)`                      |  1.41x  |  1.40x  |  1.43x  |  1.45x  |  1.39x  |  1.40x  |   1.39x   |   1.38x   |   1.39x   |   1.40x   |     1.40x      |   V3   |
| `removeAll(smallList)`                      |  0.25x  |  0.23x  |  0.24x  |  0.24x  |  0.22x  |  0.23x  |   0.22x   |   0.21x   |   0.21x   |   0.20x   |     0.23x      |  JDK   |
| `removeIf(predicate)`                       |  1.51x  |  1.53x  |  1.60x  |  1.64x  |  1.52x  |  1.55x  |   1.53x   |   1.54x   |   1.52x   |   1.39x   |     1.53x      |   V3   |
| `retainAll(customSet)`                      |  1.43x  |  1.43x  |  1.48x  |  1.48x  |  1.38x  |  1.41x  |   1.37x   |   1.35x   |   1.29x   |   1.30x   |     1.39x      |   V3   |
| `retainAll(HashSet)`                        | 0.96x≈  | 0.97x≈  | 1.01x≈  | 1.00x≈  | 1.01x≈  | 1.02x≈  |  1.02x≈   |  1.02x≈   |  1.03x≈   |  1.02x≈   |     1.00x      |  Tie   |
| `retainAll(list)`                           | 251.27x | 440.72x | 657.54x | 787.60x | 787.05x | 984.20x | 1,080.31x | 1,226.05x | 1,404.09x | 1,423.58x |    807.32x     |   V3   |
| `retainAll(TreeSet)`                        | 1.03x≈  | 1.02x≈  | 1.03x≈  | 1.04x≈  | 1.04x≈  | 1.04x≈  |   1.05x   |   1.05x   |   1.05x   |   1.06x   |     1.04x      |  Tie   |
| `size()`                                    |  1.20x  |  1.21x  |  1.20x  |  1.20x  |  1.21x  |  1.20x  |   1.20x   |   1.19x   |   1.19x   |   1.20x   |     1.20x      |   V3   |
| `spliterator()`                             | 1.02x≈  | 0.96x≈  | 0.89x≈  |  0.89x  |  0.89x  |  0.92x  |  0.94x≈   |  0.97x≈   |  1.00x≈   |  1.03x≈   |     0.95x      |  Tie   |
| `toArray()`                                 |  1.17x  |  1.20x  |  1.11x  |  1.07x  | 1.02x≈  |  1.06x  |  1.00x≈   |  0.95x≈   |   1.07x   |  1.02x≈   |     1.07x      |   V3   |
| `toArray(T[])`                              |  1.19x  |  1.20x  | 0.97x≈  |  1.11x  | 1.03x≈  | 1.01x≈  |  1.03x≈   |   1.19x   |   1.10x   |   1.14x   |     1.09x      |   V3   |
| `toString()`                                |  1.36x  |  1.40x  |  1.43x  |  1.38x  |  1.30x  |  1.22x  |   1.21x   |   1.16x   |   1.20x   |   1.15x   |     1.28x      |   V3   |
| `treeifyBin(add)`                           |  0.88x  |  0.89x  |  0.87x  |  0.89x  |  0.88x  |  0.87x  |   0.89x   |   0.88x   |   0.88x   |   0.88x   |     0.88x      |  JDK   |
| `untreeifyBin(remove)`                      |  0.93x  |  0.94x  |  0.94x  |  0.93x  |  0.93x  |  0.94x  |  0.96x≈   |   0.94x   |  0.95x≈   |   0.95x   |     0.94x      |  JDK   |

### V3 vs V2

| Operation                                   |   10K   |   20K   |   30K   |   40K   |   50K   |   60K   |    70K    |    80K    |    90K    |   100K    | Geometric Mean | Winner |
|:--------------------------------------------|:-------:|:-------:|:-------:|:-------:|:-------:|:-------:|:---------:|:---------:|:---------:|:---------:|:--------------:|:------:|
| `new Set()`                                 |  2.22x  |  2.21x  |  2.19x  |  2.18x  |  2.21x  |  2.20x  |   2.19x   |   2.22x   |   2.21x   |   2.20x   |     2.20x      |   V3   |
| `new Set(capacity)`                         |  1.85x  |  1.85x  |  1.85x  |  1.86x  |  1.87x  |  1.88x  |   1.88x   |   1.88x   |   1.86x   |   1.85x   |     1.86x      |   V3   |
| `new Set(capacity, loadFactor)`             |  1.84x  |  1.84x  |  1.85x  |  1.85x  |  1.82x  |  1.80x  |   1.81x   |   1.81x   |   1.82x   |   1.80x   |     1.82x      |   V3   |
| `new Set(collection)`                       |  1.56x  |  1.52x  |  1.38x  |  1.42x  |  1.19x  |  1.20x  |  1.07x≈   |  1.00x≈   |  1.05x≈   |   1.10x   |     1.24x      |   V3   |
| `add(E)`                                    |  1.45x  |  1.36x  |  1.40x  |  1.38x  |  1.10x  |  1.12x  |   1.10x   |   1.11x   |   1.12x   |   1.12x   |     1.22x      |   V3   |
| `addAll(collection)`                        |  1.51x  |  1.50x  |  1.46x  |  1.48x  |  1.25x  |  1.28x  |   1.24x   |   1.24x   |   1.24x   |   1.25x   |     1.34x      |   V3   |
| `clear()`                                   | 1.01x≈  | 0.99x≈  | 0.99x≈  | 0.98x≈  | 0.99x≈  |  0.70x  |  0.79x≈   |  1.10x≈   |   1.52x   |  0.92x≈   |     0.98x      |  Tie   |
| `clone()`                                   |  1.78x  |  1.78x  |  1.76x  |  1.76x  |  1.28x  |  1.30x  |   1.31x   |   1.26x   |   1.24x   |   1.28x   |     1.46x      |   V3   |
| `contains(collision)`                       |  0.54x  |  0.51x  |  0.53x  |  0.52x  |  0.55x  |  0.54x  |   0.52x   |   0.51x   |   0.52x   |   0.52x   |     0.53x      |   V2   |
| `contains(hit)`                             |  1.19x  |  1.06x  |  1.06x  |  1.08x  |  1.14x  |  1.08x  |   1.06x   |   1.09x   |   1.12x   |   1.12x   |     1.10x      |   V3   |
| `contains(miss)`                            |  1.12x  |  1.25x  |  1.31x  |  1.18x  |  1.30x  |  1.27x  |   1.27x   |   1.17x   |   1.12x   |   1.30x   |     1.23x      |   V3   |
| `contains(null)`                            |  1.56x  |  1.58x  |  1.55x  |  1.57x  |  1.59x  |  1.55x  |   1.55x   |   1.57x   |   1.56x   |   1.56x   |     1.56x      |   V3   |
| `contains(treeComparable)`                  | 0.90x≈  | 1.19x≈  |  1.46x  | 1.06x≈  |  1.41x  |  2.40x  |   2.29x   |   2.00x   |   2.40x   |  1.18x≈   |     1.54x      |   V3   |
| `contains(treeNonComparable)`               |  0.61x  |  0.62x  |  0.64x  |  0.63x  |  0.61x  |  0.60x  |   0.61x   |   0.62x   |   0.60x   |   0.64x   |     0.62x      |   V2   |
| `containsAll(collection)`                   |  1.16x  |  1.13x  | 0.98x≈  |  1.15x  |  1.08x  |  1.11x  |  1.01x≈   |  1.01x≈   |   1.10x   |   1.06x   |     1.08x      |   V3   |
| `edge: bulk & equals`                       |  1.40x  |  1.46x  |  1.31x  |  1.67x  |  1.37x  |  1.56x  |   1.65x   |   1.51x   |   1.62x   |   1.73x   |     1.52x      |   V3   |
| `edge: constructor & capacity`              | 1.00x≈  | 1.00x≈  | 1.05x≈  | 1.02x≈  | 1.03x≈  | 1.05x≈  |  1.00x≈   |  1.01x≈   |  1.02x≈   |  1.00x≈   |     1.02x      |  Tie   |
| `edge: iterator.remove & toArray`           | 1.00x≈  | 1.00x≈  | 1.01x≈  | 1.00x≈  | 1.00x≈  | 1.01x≈  |  1.01x≈   |  1.01x≈   |  1.01x≈   |  1.00x≈   |     1.00x      |  Tie   |
| `edge: nulls & NullPointerException guards` |  0.66x  |  0.64x  |  0.62x  |  0.62x  |  0.62x  |  0.62x  |   0.64x   |   0.65x   |   0.64x   |   0.65x   |     0.64x      |   V2   |
| `edge: unlink & buckets`                    |  0.64x  |  0.69x  |  0.57x  |  0.57x  |  0.56x  |  0.60x  |   0.55x   |   0.53x   |   0.54x   |   0.62x   |     0.59x      |   V2   |
| `equals(other)`                             |  1.14x  |  1.21x  |  1.28x  |  1.33x  |  1.34x  |  1.32x  |   1.33x   |   1.34x   |   1.33x   |   1.33x   |     1.29x      |   V3   |
| `hashCode()`                                |  1.12x  |  1.12x  |  1.14x  |  1.10x  |  1.11x  |  1.10x  |   1.10x   |   1.12x   |   1.11x   |   1.11x   |     1.11x      |   V3   |
| `isEmpty()`                                 |  1.19x  |  1.20x  |  1.19x  |  1.19x  |  1.19x  |  1.19x  |   1.19x   |   1.19x   |   1.20x   |   1.20x   |     1.19x      |   V3   |
| `iterator()`                                | 0.96x≈  | 0.96x≈  | 0.98x≈  | 0.97x≈  | 0.97x≈  | 0.97x≈  |  0.97x≈   |  0.97x≈   |  0.97x≈   |  0.98x≈   |     0.97x      |  Tie   |
| `iterator.remove()`                         |  1.34x  |  1.44x  |  1.41x  |  1.43x  |  1.44x  |  1.42x  |   1.45x   |   1.51x   |   1.71x   |   1.22x   |     1.43x      |   V3   |
| `remove + add(collision)`                   |  0.58x  |  0.58x  |  0.58x  |  0.57x  |  0.56x  |  0.56x  |   0.57x   |   0.57x   |   0.56x   |   0.56x   |     0.57x      |   V2   |
| `remove + add(fresh)`                       | 1.02x≈  | 1.04x≈  |  1.14x  | 1.10x≈  |  1.29x  |  1.44x  |   1.54x   |  1.40x≈   |  1.30x≈   |   1.52x   |     1.26x      |   V3   |
| `remove + add(hit)`                         |  1.21x  |  1.24x  |  1.32x  |  1.28x  |  1.22x  |  1.25x  |   1.25x   |   1.22x   |   1.29x   |   1.27x   |     1.25x      |   V3   |
| `remove + add(null)`                        |  1.39x  |  1.36x  |  1.41x  |  1.40x  |  1.40x  |  1.42x  |   1.44x   |   1.40x   |   1.41x   |   1.39x   |     1.40x      |   V3   |
| `remove(hit)`                               |  1.18x  |  1.22x  |  1.26x  |  1.25x  |  1.26x  |  1.23x  |   1.27x   |   1.27x   |   1.29x   |   1.28x   |     1.25x      |   V3   |
| `remove(miss)`                              |  1.14x  |  1.10x  |  1.15x  |  1.15x  |  1.14x  |  1.16x  |   1.11x   |   1.15x   |   1.15x   |   1.15x   |     1.14x      |   V3   |
| `removeAll(equalSizeList)`                  | 255.76x | 437.24x | 637.97x | 848.89x | 733.39x | 859.11x | 1,047.35x | 1,115.50x | 1,365.49x | 1,530.09x |    788.71x     |   V3   |
| `removeAll(largerSet)`                      |  1.28x  |  1.25x  |  1.26x  |  1.28x  |  1.20x  |  1.19x  |   1.19x   |   1.19x   |   1.20x   |   1.21x   |     1.23x      |   V3   |
| `removeAll(smallList)`                      |  0.24x  |  0.22x  |  0.20x  |  0.20x  |  0.19x  |  0.19x  |   0.19x   |   0.18x   |   0.18x   |   0.17x   |     0.20x      |   V2   |
| `removeIf(predicate)`                       |  1.50x  |  1.55x  |  1.59x  |  1.62x  |  1.50x  |  1.51x  |   1.51x   |   1.53x   |   1.49x   |   1.37x   |     1.52x      |   V3   |
| `retainAll(customSet)`                      |  1.59x  |  1.60x  |  1.37x  |  1.60x  |  1.27x  |  1.28x  |   1.26x   |   1.23x   |   1.17x   |   1.19x   |     1.35x      |   V3   |
| `retainAll(HashSet)`                        | 0.96x≈  | 1.02x≈  |  0.94x  |  1.07x  |  0.92x  |  0.92x  |   0.93x   |   0.92x   |   0.93x   |   0.94x   |     0.95x      |  Tie   |
| `retainAll(list)`                           | 244.81x | 463.41x | 646.48x | 785.49x | 724.92x | 837.22x |  986.36x  | 1,211.66x | 1,400.39x | 1,427.40x |    780.16x     |   V3   |
| `retainAll(TreeSet)`                        | 1.01x≈  | 1.00x≈  | 1.02x≈  | 1.00x≈  | 1.02x≈  | 1.01x≈  |  1.02x≈   |  1.02x≈   |  1.02x≈   |  1.02x≈   |     1.01x      |  Tie   |
| `size()`                                    |  1.20x  |  1.20x  |  1.20x  |  1.20x  |  1.20x  |  1.19x  |   1.20x   |   1.19x   |   1.19x   |   1.19x   |     1.20x      |   V3   |
| `spliterator()`                             | 1.01x≈  | 0.96x≈  | 0.88x≈  |  0.88x  |  0.88x  |  0.91x  |  0.94x≈   |  0.96x≈   |  0.99x≈   |  1.03x≈   |     0.94x      |   V2   |
| `toArray()`                                 | 1.11x≈  |  1.20x  |  1.07x  |  1.08x  | 1.00x≈  | 1.04x≈  |  0.98x≈   |  0.99x≈   |  1.05x≈   |  1.01x≈   |     1.05x      |   V3   |
| `toArray(T[])`                              | 1.07x≈  |  1.18x  | 1.01x≈  |  1.20x  | 1.02x≈  | 1.02x≈  |  1.05x≈   |   1.13x   |   1.10x   |   1.14x   |     1.09x      |   V3   |
| `toString()`                                |  1.69x  |  1.73x  |  1.75x  |  1.73x  |  1.61x  |  1.60x  |   1.63x   |   1.59x   |   1.58x   |   1.47x   |     1.64x      |   V3   |
| `treeifyBin(add)`                           |  0.86x  |  0.86x  |  0.87x  |  0.86x  |  0.86x  |  0.87x  |   0.86x   |   0.86x   |   0.86x   |   0.86x   |     0.86x      |   V2   |
| `untreeifyBin(remove)`                      |  0.94x  |  0.93x  |  0.95x  |  0.93x  |  0.94x  | 0.96x≈  |   0.93x   |   0.94x   |   0.94x   |   0.93x   |     0.94x      |   V2   |

### V3 vs V1

| Operation                                   |   10K   |   20K   |   30K   |    40K    |    50K    |    60K    |    70K     |    80K     |    90K     |    100K    | Geometric Mean | Winner |
|:--------------------------------------------|:-------:|:-------:|:-------:|:---------:|:---------:|:---------:|:----------:|:----------:|:----------:|:----------:|:--------------:|:------:|
| `new Set()`                                 |  2.32x  |  2.31x  |  2.29x  |   2.28x   |   2.31x   |   2.30x   |   2.29x    |   2.32x    |   2.30x    |   2.29x    |     2.30x      |   V3   |
| `new Set(capacity)`                         | 450.27x | 763.84x | 764.54x | 1,418.94x | 1,423.76x | 1,433.94x | 24,201.50x | 24,898.55x | 25,264.96x | 25,773.18x |   3,528.18x    |   V3   |
| `new Set(capacity, loadFactor)`             | 448.31x | 761.50x | 762.08x | 1,403.46x | 1,387.15x | 1,370.79x | 22,760.62x | 23,796.54x | 24,993.72x | 24,999.44x |   3,444.29x    |   V3   |
| `new Set(collection)`                       |  0.90x  |  0.90x  |  0.91x  |   0.91x   |  0.96x≈   |  0.95x≈   |   0.87x    |   0.77x    |   0.81x    |   0.83x    |     0.88x      |   V1   |
| `add(E)`                                    |  1.08x  |  1.05x  |  1.07x  |  1.04x≈   |  1.04x≈   |  1.01x≈   |   0.97x≈   |   0.98x≈   |   0.97x≈   |   1.10x    |     1.03x      |  Tie   |
| `addAll(collection)`                        |  0.90x  |  0.90x  |  0.89x  |   0.89x   |  0.97x≈   |  0.98x≈   |   0.94x≈   |   0.95x≈   |   0.96x≈   |   0.96x≈   |     0.93x      |   V1   |
| `clear()`                                   |  4.79x  |  4.84x  |  4.02x  |   5.14x   |   3.75x   |   3.07x   |   3.94x    |   5.45x    |   5.10x    |   3.44x    |     4.28x      |   V3   |
| `clone()`                                   |  0.73x  |  0.73x  |  0.73x  |   0.74x   |   0.89x   |   0.88x   |   0.88x    |   0.84x    |   0.81x    |   0.85x    |     0.81x      |   V1   |
| `contains(collision)`                       |  0.65x  |  0.64x  |  0.65x  |   0.64x   |   0.64x   |   0.63x   |   0.64x    |   0.63x    |   0.63x    |   0.62x    |     0.64x      |   V1   |
| `contains(hit)`                             |  0.91x  |  0.84x  |  0.83x  |   0.89x   |   0.90x   |   0.90x   |   0.83x    |   0.87x    |   0.94x    |   0.90x    |     0.88x      |   V1   |
| `contains(miss)`                            |  0.94x  |  0.94x  |  1.06x  |   0.94x   |  1.03x≈   |   0.93x   |   0.96x≈   |   0.90x    |   0.95x    |   0.93x    |     0.96x      |  Tie   |
| `contains(null)`                            |  0.87x  |  0.87x  |  0.87x  |   0.90x   |   0.87x   |   0.87x   |   0.87x    |   0.87x    |   0.90x    |   0.87x    |     0.88x      |   V1   |
| `containsAll(collection)`                   | 0.98x≈  | 0.98x≈  |  0.87x  |  0.97x≈   |   0.95x   |  0.96x≈   |   0.88x    |   0.89x    |   0.97x≈   |   0.95x    |     0.94x      |   V1   |
| `edge: bulk & equals`                       |  1.11x  |  1.10x  | 1.00x≈  |   1.21x   |  1.00x≈   |   1.18x   |   1.35x    |   1.33x    |   1.01x≈   |   1.13x    |     1.14x      |   V3   |
| `edge: iterator.remove & toArray`           | 0.99x≈  | 0.98x≈  | 0.99x≈  |  0.99x≈   |  0.99x≈   |  0.99x≈   |   0.99x≈   |   0.98x≈   |   0.99x≈   |   0.99x≈   |     0.99x      |  Tie   |
| `edge: nulls & NullPointerException guards` |  2.27x  |  2.27x  |  2.21x  |   2.21x   |   2.21x   |   2.22x   |   2.27x    |   2.26x    |   2.24x    |   2.27x    |     2.24x      |   V3   |
| `edge: unlink & buckets`                    |  0.94x  |  0.93x  |  0.84x  |   0.82x   |   0.77x   |   0.80x   |   0.93x    |   0.75x    |   0.89x    |   0.76x    |     0.84x      |   V1   |
| `equals(other)`                             | 1.02x≈  | 1.00x≈  | 1.00x≈  |  1.00x≈   |  1.00x≈   |  0.99x≈   |   0.99x≈   |   1.00x≈   |   0.99x≈   |   0.99x≈   |     1.00x      |  Tie   |
| `hashCode()`                                | 0.98x≈  | 0.98x≈  | 0.99x≈  |  0.97x≈   |  0.98x≈   |  0.98x≈   |   0.98x≈   |   0.98x≈   |   0.98x≈   |   0.97x≈   |     0.98x      |  Tie   |
| `isEmpty()`                                 | 1.00x≈  | 1.00x≈  | 1.01x≈  |  0.99x≈   |  0.99x≈   |  0.99x≈   |   1.00x≈   |   0.99x≈   |   1.01x≈   |   0.99x≈   |     1.00x      |  Tie   |
| `iterator()`                                | 0.99x≈  | 0.99x≈  | 0.99x≈  |  0.97x≈   |  0.98x≈   |  0.98x≈   |   0.98x≈   |   0.98x≈   |   0.98x≈   |   0.97x≈   |     0.98x      |  Tie   |
| `iterator.remove()`                         |  0.80x  |  0.86x  |  0.85x  |   0.86x   |   0.91x   |   0.90x   |   0.93x    |   0.93x    |   0.92x    |   0.86x≈   |     0.88x      |   V1   |
| `remove + add(collision)`                   |  0.75x  |  0.81x  |  0.72x  |   0.74x   |   0.69x   |   0.69x   |   0.69x    |   0.70x    |   0.69x    |   0.69x    |     0.72x      |   V1   |
| `remove + add(fresh)`                       |  1.26x  |  1.67x  |  2.09x  |   2.19x   |   2.27x   |   2.20x   |   2.04x    |   1.86x    |   1.67x    |   1.66x    |     1.86x      |   V3   |
| `remove + add(hit)`                         |  0.86x  |  1.06x  |  1.21x  |   1.28x   |   1.35x   |   1.24x   |   1.21x    |   1.24x    |   1.25x    |   1.21x    |     1.18x      |   V3   |
| `remove + add(null)`                        | 0.97x≈  | 0.96x≈  |  1.12x  |   1.12x   |   1.18x   |   1.20x   |   1.22x    |   1.19x    |   1.16x    |   1.17x    |     1.13x      |   V3   |
| `remove(hit)`                               |  0.89x  |  1.12x  |  1.17x  |   1.33x   |   1.57x   |   1.18x   |   1.34x    |   1.25x    |   1.29x    |   1.26x    |     1.23x      |   V3   |
| `remove(miss)`                              | 1.00x≈  |  0.94x  | 1.00x≈  |  1.00x≈   |  0.99x≈   |  1.00x≈   |   1.00x≈   |   1.00x≈   |   1.00x≈   |   1.00x≈   |     0.99x      |  Tie   |
| `removeAll(equalSizeList)`                  |  0.88x  |  0.91x  |  0.91x  |   0.92x   |   0.87x   |  1.06x≈   |   1.00x≈   |   1.02x≈   |   0.91x≈   |   1.04x≈   |     0.95x      |   V1   |
| `removeAll(largerSet)`                      |  0.94x  |  0.94x  |  0.94x  |  0.95x≈   |  0.97x≈   |  0.96x≈   |   0.96x≈   |   0.97x≈   |   0.97x≈   |   0.98x≈   |     0.96x      |  Tie   |
| `removeAll(smallList)`                      |  0.22x  |  0.21x  |  0.23x  |   0.23x   |   0.22x   |   0.24x   |   0.23x    |   0.22x    |   0.22x    |   0.21x    |     0.22x      |   V1   |
| `removeIf(predicate)`                       |  0.88x  |  0.90x  |  0.91x  |   0.90x   |  0.95x≈   |  0.96x≈   |   0.96x≈   |   0.98x≈   |   0.96x≈   |   0.88x    |     0.93x      |   V1   |
| `retainAll(customSet)`                      |  0.85x  |  0.84x  |  0.87x  |   0.85x   |   0.89x   |   0.90x   |   0.89x    |   0.88x    |   0.83x    |   0.84x    |     0.86x      |   V1   |
| `retainAll(HashSet)`                        |  0.78x  |  0.76x  |  0.81x  |   0.77x   |   0.82x   |   0.82x   |   0.83x    |   0.82x    |   0.83x    |   0.83x    |     0.81x      |   V1   |
| `retainAll(list)`                           |  0.80x  |  0.82x  |  0.86x  |   0.84x   |   0.84x   |   0.89x   |   0.80x    |   0.86x    |   0.90x≈   |   0.95x≈   |     0.86x      |   V1   |
| `retainAll(TreeSet)`                        | 0.99x≈  | 0.98x≈  | 1.00x≈  |  1.01x≈   |  1.00x≈   |  1.00x≈   |   1.01x≈   |   1.02x≈   |   1.01x≈   |   1.00x≈   |     1.00x      |  Tie   |
| `size()`                                    | 1.00x≈  | 1.01x≈  | 1.00x≈  |  1.00x≈   |  1.01x≈   |  0.99x≈   |   1.01x≈   |   0.99x≈   |   0.99x≈   |   1.00x≈   |     1.00x      |  Tie   |
| `spliterator()`                             |  0.88x  |  0.82x  |  0.75x  |   0.76x   |   0.76x   |   0.79x   |   0.82x    |   0.84x    |   0.87x    |   0.89x    |     0.82x      |   V1   |
| `toArray()`                                 | 0.96x≈  | 1.08x≈  | 1.00x≈  |  1.03x≈   |  1.02x≈   |  1.02x≈   |   0.99x≈   |   0.98x≈   |   1.01x≈   |   0.97x≈   |     1.01x      |  Tie   |
| `toArray(T[])`                              |  0.87x  |  1.12x  | 0.93x≈  |  1.03x≈   |  1.00x≈   |  1.00x≈   |   1.00x≈   |   1.08x    |   1.10x    |   1.06x≈   |     1.02x      |  Tie   |
| `toString()`                                |  1.63x  |  1.58x  |  1.55x  |   1.54x   |   1.41x   |   1.34x   |   1.39x    |   1.30x    |   1.32x    |   1.28x    |     1.43x      |   V3   |

# Performance Charts

#### Note: The following performance charts are designed to be viewed in dark mode.

### Heat Maps
![heatmap.png](PerformanceTesting/V3_JDK/heatmap.png)
![heatmap.png](PerformanceTesting/V3_V2/heatmap.png)
![heatmap.png](PerformanceTesting/V3_V1/heatmap.png)

### Geometric
![geometric.png](PerformanceTesting/V3_JDK/geometric.png)
![geometric.png](PerformanceTesting/V3_V2/geometric.png)
![geometric.png](PerformanceTesting/V3_V1/geometric.png)

### Grouped Graphs

### V1 vs V2 vs V3 vs JDK Grid
![V1 vs V2 vs V3 vs JDK Grid](PerformanceTesting/JDK_V3_V2_V1/grid.png)

### V3 vs JDK Grid
![V3 vs JDK Grid](PerformanceTesting/V3_JDK/grid.png)

### V3 vs V2 Grid
![V3 vs V2 Grid](PerformanceTesting/V3_V2/grid.png)

### V3 vs V1 Grid
![V3 vs V1 Grid](PerformanceTesting/V3_V1/grid.png)

### V1 vs V2 vs V3 vs JDK Performance

![constructor() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/constructor.png)
![constructor(capacity) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/constructorCapacity.png)
![constructor(capacity, loadFactor) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/constructorCapacityLoadFactor.png)
![constructor(collection) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/constructorCollection.png)
![add(E) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/add.png)
![add(treeify) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/treeifyBinOnAdd.png)
![addAll(Collection) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/addAll.png)
![clear() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/clear.png)
![clone() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/clone.png)
![contains(collision) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsCollision.png)
![contains(hit) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsHit.png)
![contains(miss) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsMiss.png)
![contains(null) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsNull.png)
![contains(TreeComparable) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsTreeComp.png)
![contains(TreeNonComparable) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsTreeNonComp.png)
![containsAll(Collection) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/containsAll.png)
![edge(Bulk and Equals) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/edgeBulkAndEquals.png)
![edge(ConstructorBounds) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/edgeConstructorBounds.png)
![edge(IteratorToArray) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/edgeIteratorToArray.png)
![edge(Null and Args) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/edgeNullsAndArgs.png)
![edge(Null and Args) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/edgeUnlinkBucketChains.png)
![equals(O) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/equals.png)
![hashCode(O) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/hashCode.png)
![isEmpty() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/isEmpty.png)
![iterator() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/iterator.png)
![iterator,remove() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/iterRemove.png)
![remove(hit) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeHit.png)
![remove(miss) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeMiss.png)
![remove(untreeify) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/untreeifyOnRemove.png)
![removeAll(EqualList) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAllEqualList.png)
![removeAll(LargerSet) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAllLargerSet.png)
![removeAll(SmallList) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAllSmallList.png)
![remove readd collision — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAndReaddCollision.png)
![remove readd Fresh — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAndReaddFresh.png)
![remove readd — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAndReadd.png)
![remove readd — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeAndReaddNull.png)
![removeIf(predicate) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/removeIf.png)
![retainAll(HashSet) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/retainAllHashSet.png)
![retainAll(List) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/retainAllList.png)
![retainAll(OwnSet) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/retainAllOwnSet.png)
![retainAll(TreeSet) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/retainAllTreeSet.png)
![size() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/size.png)
![toArray() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/toArray.png)
![toArray(T) — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/toArrayT.png)
![toString() — V1 vs V2 vs V3 vs JDK Performance](PerformanceTesting/JDK_V3_V2_V1/toString.png)

### V3 vs JDK

<details>
<summary>Click to expand V3 vs JDK Performance charts (43 charts)</summary>

![constructor() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/constructor.png)
![constructor(capacity) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/constructorCapacity.png)
![constructor(capacity, loadFactor) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/constructorCapacityLoadFactor.png)
![constructor(collection) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/constructorCollection.png)
![add(E) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/add.png)
![add(treeify) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/treeifyBinOnAdd.png)
![addAll(Collection) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/addAll.png)
![clear() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/clear.png)
![clone() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/clone.png)
![contains(collision) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsCollision.png)
![contains(hit) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsHit.png)
![contains(miss) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsMiss.png)
![contains(null) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsNull.png)
![contains(TreeComparable) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsTreeComp.png)
![contains(TreeNonComparable) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsTreeNonComp.png)
![containsAll(Collection) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/containsAll.png)
![edge(Bulk and Equals) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/edgeBulkAndEquals.png)
![edge(ConstructorBounds) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/edgeConstructorBounds.png)
![edge(IteratorToArray) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/edgeIteratorToArray.png)
![edge(Null and Args) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/edgeNullsAndArgs.png)
![equals(O) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/equals.png)
![hashCode(O) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/hashCode.png)
![isEmpty() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/isEmpty.png)
![iterator() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/iterator.png)
![iterator,remove() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/iterRemove.png)
![remove(hit) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeHit.png)
![remove(miss) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeMiss.png)
![remove(untreeify) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/untreeifyOnRemove.png)
![removeAll(EqualList) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAllEqualList.png)
![removeAll(LargerSet) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAllLargerSet.png)
![removeAll(SmallList) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAllSmallList.png)
![remove readd collision — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAndReaddCollision.png)
![remove readd Fresh — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAndReaddFresh.png)
![remove readd — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAndReadd.png)
![remove readd — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeAndReaddNull.png)
![removeIf(predicate) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/removeIf.png)
![retainAll(HashSet) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/retainAllHashSet.png)
![retainAll(List) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/retainAllList.png)
![retainAll(OwnSet) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/retainAllOwnSet.png)
![retainAll(TreeSet) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/retainAllTreeSet.png)
![size() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/size.png)
![toArray() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/toArray.png)
![toArray(T) — V3 vs JDK Performance](PerformanceTesting/V3_JDK/toArrayT.png)
![toString() — V3 vs JDK Performance](PerformanceTesting/V3_JDK/toString.png)
</details>

### V3 vs V2
<details>
<summary>Click to expand V3 vs V2 Performance charts (43 charts)</summary>

![constructor() — V3 vs V2 Performance](PerformanceTesting/V3_V2/constructor.png)
![constructor(capacity) — V3 vs V2 Performance](PerformanceTesting/V3_V2/constructorCapacity.png)
![constructor(capacity, loadFactor) — V3 vs V2 Performance](PerformanceTesting/V3_V2/constructorCapacityLoadFactor.png)
![constructor(collection) — V3 vs V2 Performance](PerformanceTesting/V3_V2/constructorCollection.png)
![add(E) — V3 vs V2 Performance](PerformanceTesting/V3_V2/add.png)
![add(treeify) — V3 vs V2 Performance](PerformanceTesting/V3_V2/treeifyBinOnAdd.png)
![addAll(Collection) — V3 vs V2 Performance](PerformanceTesting/V3_V2/addAll.png)
![clear() — V3 vs V2 Performance](PerformanceTesting/V3_V2/clear.png)
![clone() — V3 vs V2 Performance](PerformanceTesting/V3_V2/clone.png)
![contains(collision) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsCollision.png)
![contains(hit) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsHit.png)
![contains(miss) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsMiss.png)
![contains(null) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsNull.png)
![contains(TreeComparable) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsTreeComp.png)
![contains(TreeNonComparable) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsTreeNonComp.png)
![containsAll(Collection) — V3 vs V2 Performance](PerformanceTesting/V3_V2/containsAll.png)
![edge(Bulk and Equals) — V3 vs V2 Performance](PerformanceTesting/V3_V2/edgeBulkAndEquals.png)
![edge(ConstructorBounds) — V3 vs V2 Performance](PerformanceTesting/V3_V2/edgeConstructorBounds.png)
![edge(IteratorToArray) — V3 vs V2 Performance](PerformanceTesting/V3_V2/edgeIteratorToArray.png)
![edge(Null and Args) — V3 vs V2 Performance](PerformanceTesting/V3_V2/edgeNullsAndArgs.png)
![equals(O) — V3 vs V2 Performance](PerformanceTesting/V3_V2/equals.png)
![hashCode(O) — V3 vs V2 Performance](PerformanceTesting/V3_V2/hashCode.png)
![isEmpty() — V3 vs V2 Performance](PerformanceTesting/V3_V2/isEmpty.png)
![iterator() — V3 vs V2 Performance](PerformanceTesting/V3_V2/iterator.png)
![iterator,remove() — V3 vs V2 Performance](PerformanceTesting/V3_V2/iterRemove.png)
![remove(hit) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeHit.png)
![remove(miss) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeMiss.png)
![remove(untreeify) — V3 vs V2 Performance](PerformanceTesting/V3_V2/untreeifyOnRemove.png)
![removeAll(EqualList) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAllEqualList.png)
![removeAll(LargerSet) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAllLargerSet.png)
![removeAll(SmallList) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAllSmallList.png)
![remove readd collision — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAndReaddCollision.png)
![remove readd Fresh — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAndReaddFresh.png)
![remove readd — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeAndReadd.png)
![removeIf(predicate) — V3 vs V2 Performance](PerformanceTesting/V3_V2/removeIf.png)
![retainAll(HashSet) — V3 vs V2 Performance](PerformanceTesting/V3_V2/retainAllHashSet.png)
![retainAll(List) — V3 vs V2 Performance](PerformanceTesting/V3_V2/retainAllList.png)
![retainAll(OwnSet) — V3 vs V2 Performance](PerformanceTesting/V3_V2/retainAllOwnSet.png)
![retainAll(TreeSet) — V3 vs V2 Performance](PerformanceTesting/V3_V2/retainAllTreeSet.png)
![size() — V3 vs V2 Performance](PerformanceTesting/V3_V2/size.png)
![toArray() — V3 vs V2 Performance](PerformanceTesting/V3_V2/toArray.png)
![toArray(T) — V3 vs V2 Performance](PerformanceTesting/V3_V2/toArrayT.png)
![toString() — V3 vs V2 Performance](PerformanceTesting/V3_V2/toString.png)
</details>

### V3 vs V1

<details>
<summary>Click to expand V3 vs V1 Performance charts (38 charts)</summary>

![constructor() — V3 vs V1 Performance](PerformanceTesting/V3_V1/constructor.png)
![constructor(capacity) — V3 vs V1 Performance](PerformanceTesting/V3_V1/constructorCapacity.png)
![constructor(capacity, loadFactor) — V3 vs V1 Performance](PerformanceTesting/V3_V1/constructorCapacityLoadFactor.png)
![constructor(collection) — V3 vs V1 Performance](PerformanceTesting/V3_V1/constructorCollection.png)
![add(E) — V3 vs V1 Performance](PerformanceTesting/V3_V1/add.png)
![addAll(Collection) — V3 vs V1 Performance](PerformanceTesting/V3_V1/addAll.png)
![clear() — V3 vs V1 Performance](PerformanceTesting/V3_V1/clear.png)
![clone() — V3 vs V1 Performance](PerformanceTesting/V3_V1/clone.png)
![contains(collision) — V3 vs V1 Performance](PerformanceTesting/V3_V1/containsCollision.png)
![contains(hit) — V3 vs V1 Performance](PerformanceTesting/V3_V1/containsHit.png)
![contains(miss) — V3 vs V1 Performance](PerformanceTesting/V3_V1/containsMiss.png)
![contains(null) — V3 vs V1 Performance](PerformanceTesting/V3_V1/containsNull.png)
![containsAll(Collection) — V3 vs V1 Performance](PerformanceTesting/V3_V1/containsAll.png)
![edge(Bulk and Equals) — V3 vs V1 Performance](PerformanceTesting/V3_V1/edgeBulkAndEquals.png)
![edge(IteratorToArray) — V3 vs V1 Performance](PerformanceTesting/V3_V1/edgeIteratorToArray.png)
![edge(Null and Args) — V3 vs V1 Performance](PerformanceTesting/V3_V1/edgeNullsAndArgs.png)
![edge(Null and Args) — V3 vs V1 Performance](PerformanceTesting/V3_V1/edgeUnlinkBucketChains.png)
![equals(O) — V3 vs V1 Performance](PerformanceTesting/V3_V1/equals.png)
![hashCode(O) — V3 vs V1 Performance](PerformanceTesting/V3_V1/hashCode.png)
![isEmpty() — V3 vs V1 Performance](PerformanceTesting/V3_V1/isEmpty.png)
![iterator() — V3 vs V1 Performance](PerformanceTesting/V3_V1/iterator.png)
![iterator,remove() — V3 vs V1 Performance](PerformanceTesting/V3_V1/iterRemove.png)
![remove(hit) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeHit.png)
![remove(miss) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeMiss.png)
![removeAll(EqualList) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAllEqualList.png)
![removeAll(LargerSet) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAllLargerSet.png)
![removeAll(SmallList) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAllSmallList.png)
![remove readd collision — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAndReaddCollision.png)
![remove readd Fresh — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAndReaddFresh.png)
![remove readd — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAndReadd.png)
![remove readd — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeAndReaddNull.png)
![removeIf(predicate) — V3 vs V1 Performance](PerformanceTesting/V3_V1/removeIf.png)
![retainAll(HashSet) — V3 vs V1 Performance](PerformanceTesting/V3_V1/retainAllHashSet.png)
![retainAll(List) — V3 vs V1 Performance](PerformanceTesting/V3_V1/retainAllList.png)
![retainAll(OwnSet) — V3 vs V1 Performance](PerformanceTesting/V3_V1/retainAllOwnSet.png)
![retainAll(TreeSet) — V3 vs V1 Performance](PerformanceTesting/V3_V1/retainAllTreeSet.png)
![size() — V3 vs V1 Performance](PerformanceTesting/V3_V1/size.png)
![size() — V3 vs V1 Performance](PerformanceTesting/V3_V1/spliterator.png)
![toArray() — V3 vs V1 Performance](PerformanceTesting/V3_V1/toArray.png)
![toArray(T) — V3 vs V1 Performance](PerformanceTesting/V3_V1/toArrayT.png)
![toString() — V3 vs V1 Performance](PerformanceTesting/V3_V1/toString.png)
</details>