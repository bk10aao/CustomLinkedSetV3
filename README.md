# Custom Linked Set V3

Standalone implementation of a hash-table and doubly-linked-list-based `Set` with predictable insertion-order iteration 
and support for `null` elements.

Rather than wrapping a separate map instance, `CustomLinkedSet` manages its own power-of-two bucket array with separate 
chaining alongside a doubly-linked list (`head` to `tail`) preserving insertion order, deferring bucket allocation until
first insertion and bounding upfront pre-allocation in bulk operations.

## Build and Test

1. To build and test the project run command `./gradlew clean build`
2. To test the project run command `./gradlew clean test`

## Performance Advantages & Architectural Optimizations

`CustomLinkedSet` (V3) is a standalone, insertion-ordered set backed by a separate-chaining hash table and an internal 
doubly-linked list (`head` to `tail`), pairing lazy/bounded allocation and threshold-aware bulk operations with fail-fast
iteration.

### 1. Direct `Node<E>` Storage Without `Map.Entry` or `PRESENT` Overhead
Unlike map-backed set implementations that store entries inside a `Map.Entry` and pair keys with a dummy `PRESENT` 
sentinel object (`Object`), `CustomLinkedSet` stores elements directly in its own internal `Node<E>` (`hash`, `element`,
`next`, `before`, and `after`). Avoiding wrapper entry objects and sentinel value references eliminates 
per-entry dummy-value indirection and keeps node layout dedicated strictly to set membership and insertion-order 
links.

### 2. Lazy Backing Table Allocation
Constructors record `INITIAL_TABLE_CAPACITY`, `loadFactor`, and `threshold` without allocating the backing `Node<E>[]` 
bucket array upfront. The bucket array is allocated on first insertion via `add(E)` (or when `ensureCapacity` expands 
capacity during a non-empty `addAll`), avoiding wasted array allocation for sets that remain empty or are populated 
lazily.

### 3. Bounded Pre-Sizing on Bulk Insertion
`CustomLinkedSet(Collection)` and `addAll(Collection)` estimate and pre-size capacity using `capacityFor` 
/ `ensureCapacity` (`tableSizeFor` scaled by `loadFactor` and clamped to `MAXIMUM_CAPACITY`), reducing intermediate 
table resizes during bulk loads. Unlike unbounded pre-sizing against mock or inflated `Collection.size()` values, 
`addAll` and `ensureCapacity` cap pre-allocation at `MAXIMUM_PREALLOCATE_CAPACITY` (`1 << 20`) to prevent excessive 
memory allocation.

### 4. Threshold-Aware `removeAll` and `retainAll`
For non-`Set` arguments larger than `SET_CONVERSION_THRESHOLD` (`16`), `removeAll` and `retainAll` wrap the argument in 
a temporary `HashSet` (`lookup`), avoiding repeated $O(M)$ scans on large lists while skipping `HashSet` allocation 
overhead on small non-`Set` collections (`<= 16` elements). When given a `Set` argument in `removeAll` with 
`c.size() < size()`, it iterates directly over `c` and calls `remove(o)`.

### 5. Predictable Insertion Order Without Map Wrapper Indirection
Instead of delegating to a separate `LinkedHashMap` instance, `CustomLinkedSet` maintains its own `Node<E>` bucket 
chains alongside `before` and `after` doubly-linked list pointers (`head` and `tail`). Appending new elements via 
`linkTail` and unlinking via `unlink` preserves insertion order in $O(1)$ average time, and re-inserting an existing 
element leaves its iteration position unchanged.

### 6. Proven Hash Table & Iterator Techniques (Parity, Not Advantage)
The following design choices mirror standard JDK collection patterns for parity and predictability:

* Power-of-two table capacity (`tableSizeFor`) and bitwise bucket masking `(table.length - 1) & h`
* Secondary hash mixing `h ^ (h >>> 16)` with `0` hash for `null` elements
* Fail-fast `modCount` / `expectedModCount` checking in `iterator().next()` and `iterator().remove()`
* `Spliterator` reporting `Spliterator.DISTINCT | Spliterator.ORDERED`

They are noted for completeness rather than as algorithmic improvements over the JDK.

### 7. Independent Implementation
`CustomLinkedSet` does not wrap `java.util.HashMap` or `java.util.LinkedHashMap`, keeping its internal `Node<E>` layout,
lazy/capped allocation rules, and doubly-linked list invariants self-contained.

## Trade-Offs & Architectural Limitations

### 1. Temporary `HashSet` Allocation in Bulk Operations
When `removeAll` or `retainAll` receives a non-`Set` collection with more than `SET_CONVERSION_THRESHOLD` (`16`) 
elements, allocating `new HashSet<>(c)` incurs short-lived heap allocation and element hashing overhead on each call. 
Repeated bulk calls with large lists can increase young-generation GC activity.

### 2. Linear Bucket Chain Search Under High Hash Contention
Unlike treeified bins (`TreeNode` / Red-Black trees), collision buckets in `CustomLinkedSet` are singly-linked chains 
traversed linearly using `node.hash == h && Objects.equals(...)`. Under heavy hash collisions or adversarial inputs, 
bucket lookup, insertion, and removal degrade toward $O(k)$ per bucket rather than $O(\log k)$.

### 3. Extra Doubly-Linked List Pointers per Node
Each `Node<E>` stores `hash`, `element`, `next`, `before`, and `after` references, plus object header overhead. While 
this gives $O(1)$ unlinking during `remove` and `Iterator.remove()` without scanning buckets, the `before` and `after` 
references add per-entry memory overhead compared to an unordered set.

### 4. Manual `clone()` Reconstruction
`clone()` performs a shallow copy via `super.clone()` and rebuilds the table, `head`/`tail` pointers, and `size` by 
re-inserting elements along `this.head`. Any future changes to `Node<E>` fields, capacity/threshold state, or structural
invariants must be kept aligned with `clone()`.

### 5. Best-Effort Fail-Fast Semantics Only
`modCount` detects structural modifications (`add`, `clear`, `remove`) made outside the iterator after creation, except 
for `Iterator.remove()`, which updates `expectedModCount = modCount`. As in standard JDK collections, fail-fast checks 
are best-effort and not a substitute for external synchronization under concurrent threads.

### 6. Fixed Load Factor and `MAXIMUM_CAPACITY` Ceiling
`loadFactor` is `final` after construction, and table capacity is bounded at `MAXIMUM_CAPACITY` (`1 << 30`). Once a set 
reaches `MAXIMUM_CAPACITY`, further growth cannot expand the bucket array beyond that ceiling.