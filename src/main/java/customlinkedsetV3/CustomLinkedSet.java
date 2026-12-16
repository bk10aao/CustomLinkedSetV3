package customlinkedsetV3;

import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;

import static java.lang.reflect.Array.newInstance;
import static java.util.Objects.requireNonNull;

/**
 * A specialized hash table and doubly-linked list-based implementation of the {@link Set}
 * interface with predictable insertion-order iteration and Red-Black tree bin fallback
 * for heavy hash collisions.
 *
 * <p>This implementation manages a power-of-two bucket array alongside an internal
 * doubly-linked list ({@code head} to {@code tail}) that preserves insertion history.
 * Buckets start as singly-linked separate chains and convert to Red-Black trees when
 * bucket size and table capacity cross their respective thresholds, untreeifying back to
 * plain nodes when deletions reduce a bin below the untreeify threshold. Re-inserting an
 * element already present in the set leaves its existing iteration position unchanged.
 *
 * <p>This class permits {@code null} elements. Basic single-element operations ({@code add},
 * {@code remove}, and {@code contains}) provide constant-time performance on average, and
 * \(O(\log n)\) worst-case lookup/insertion/removal within treeified buckets when elements
 * share colliding hashes. Bucket array allocation is deferred until first insertion, and
 * upfront pre-allocation in bulk operations is bounded to prevent excessive allocation from
 * inflated collection sizes.
 *
 * <p>This class implements optional {@link Set} capabilities, including object cloning via
 * a shallow copy pattern, and exposes fail-fast iterators that throw
 * {@link ConcurrentModificationException} if the set is structurally modified outside the
 * iterator's own {@link Iterator#remove()} method after iterator creation.
 *
 * <p><b>Note:</b> This implementation is not synchronized.
 *
 * @param <E> the type of elements maintained by this set
 * @author Benjamin Kane
 * @see <a href="https://www.linkedin.com/in/benjamin-kane-81149482/">LinkedIn</a>
 * @see <a href="https://github.com/bk10aao">GitHub account bk10aao</a>
 * @see <a href="https://github.com/bk10aao/CustomLinkedSetV3">Repository</a>
 */
public class CustomLinkedSet<E> implements Set<E>, Cloneable {

    private static final int DEFAULT_INITIAL_CAPACITY = 16;
    private static final int HASH_BITS_TO_SHIFT = 16;
    private static final int MAXIMUM_CAPACITY = 1 << 30;
    private static final int MAXIMUM_PREALLOCATE_CAPACITY = 1 << 20;
    private static final int SET_CONVERSION_THRESHOLD = 16;
    private static final int TREEIFY_THRESHOLD = 8;
    private static final int MIN_TREEIFY_CAPACITY = 64;
    private static final float DEFAULT_LOAD_FACTOR = 0.75f;

    private transient final int INITIAL_TABLE_CAPACITY;

    private transient Node<E>[] table;
    private transient Node<E> head;
    private transient Node<E> tail;

    private transient int modCount;
    private transient int size;
    private transient int threshold;

    private final float loadFactor;

    /**
     * Constructs an empty set with a default initial capacity ({@value #DEFAULT_INITIAL_CAPACITY})
     * and default load factor ({@value #DEFAULT_LOAD_FACTOR}).
     */
    public CustomLinkedSet() {
        this(DEFAULT_INITIAL_CAPACITY, DEFAULT_LOAD_FACTOR);
    }

    /**
     * Constructs an empty set with the specified initial capacity and default load factor
     * ({@value #DEFAULT_LOAD_FACTOR}).
     *
     * @param initialCapacity the initial capacity hint (rounded up to the next power of two,
     *                        clamped to {@value #MAXIMUM_CAPACITY})
     * @throws IllegalArgumentException if {@code initialCapacity} is negative
     */
    public CustomLinkedSet(final int initialCapacity) {
        this(initialCapacity, DEFAULT_LOAD_FACTOR);
    }

    /**
     * Constructs an empty set with the specified initial capacity and load factor.
     *
     * @param initialCapacity the initial capacity hint (rounded up to the next power of two,
     *                        clamped to {@value #MAXIMUM_CAPACITY})
     * @param loadFactor      the load factor threshold multiplier used when resizing
     * @throws IllegalArgumentException if {@code initialCapacity} is negative, {@code loadFactor}
     *                                  is less than or equal to {@code 0.0f}, or {@code loadFactor}
     *                                  is {@code NaN}
     */
    public CustomLinkedSet(final int initialCapacity, final float loadFactor) {
        if (initialCapacity < 0 || loadFactor <= 0 || Float.isNaN(loadFactor))
            throw new IllegalArgumentException();
        this.loadFactor = loadFactor;
        int cap = tableSizeFor(initialCapacity);
        this.INITIAL_TABLE_CAPACITY = cap;
        this.threshold = (int) Math.min(cap * (double) loadFactor, Integer.MAX_VALUE);
    }

    /**
     * Constructs a new set containing the unique elements from the specified collection in the
     * order returned by the collection's iterator, using the default load factor
     * ({@value #DEFAULT_LOAD_FACTOR}).
     *
     * @param c the collection whose elements are to be placed into this set
     * @throws NullPointerException if {@code c} is {@code null}
     */
    public CustomLinkedSet(final Collection<? extends E> c) {
        this(capacityFor(c), DEFAULT_LOAD_FACTOR);
        addAll(c);
    }

    /**
     * Adds the specified element to this set if it is not already present, appending it to
     * the end of the insertion-order sequence when added.
     *
     * @param e element to be added to this set (may be {@code null})
     * @return {@code true} if this set did not already contain the specified element
     */
    public boolean add(final E e) {
        if (table == null)
            resize(INITIAL_TABLE_CAPACITY > 0 ? INITIAL_TABLE_CAPACITY : DEFAULT_INITIAL_CAPACITY);
        int h = hash(e);
        Node<E>[] tab = table;
        int index = (tab.length - 1) & h;
        Node<E> first = tab[index];
        return first instanceof TreeNode<E> treeFirst ? addTreeNode(e, treeFirst, tab, h) :
                                                        addNode(e, first, h, index);
    }

    /**
     * Adds all unique elements from the specified collection to this set in iteration order.
     * Upfront capacity pre-allocation is capped at {@value #MAXIMUM_PREALLOCATE_CAPACITY}.
     *
     * @param c collection containing elements to be added to this set
     * @return {@code true} if this set changed as a result of the call
     * @throws NullPointerException if {@code c} is {@code null}
     */
    public boolean addAll(final Collection<? extends E> c) {
        requireNonNull(c);
        if (c.isEmpty())
            return false;
        int initialSize = size;
        if (c.size() <= MAXIMUM_PREALLOCATE_CAPACITY)
            ensureCapacity(c.size());
        for (E e : c)
            add(e);
        return size > initialSize;
    }

    /**
     * Removes all elements from this set. The set will be empty after this call returns.
     */
    public void clear() {
        if (size == 0)
            return;
        size = 0;
        modCount++;
        if (table != null)
            Arrays.fill(table, null);
        head = null;
        tail = null;
    }

    /**
     * Returns a shallow copy of this {@code CustomLinkedSet} instance: the elements themselves
     * are not cloned, and iteration order is preserved.
     *
     * @return a clone of this set
     */
    @Override
    public CustomLinkedSet<E> clone() {
        try {
            CustomLinkedSet<E> copy = (CustomLinkedSet<E>) super.clone();
            copy.table = (this.table == null) ? null : (Node<E>[]) new Node[this.table.length];
            copy.head = null;
            copy.tail = null;
            copy.size = 0;
            for (Node<E> node = this.head; node != null; node = node.after)
                copy.add(node.element);
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new InternalError(e);
        }
    }

    /**
     * Returns {@code true} if this set contains the specified element.
     *
     * @param o element whose presence in this set is to be tested (may be {@code null})
     * @return {@code true} if this set contains the specified element
     */
    public boolean contains(final Object o) {
        return findNode(o) != null;
    }

    /**
     * Returns {@code true} if this set contains all elements in the specified collection.
     *
     * @param c collection to be checked for containment in this set
     * @return {@code true} if this set contains all elements of {@code c}
     * @throws NullPointerException if {@code c} is {@code null}
     */
    public boolean containsAll(final Collection<?> c) {
        requireNonNull(c);
        if (c == this || c.isEmpty())
            return true;
        if (isEmpty())
            return false;
        for (Object e : c)
            if (findNode(e) == null)
                return false;
        return true;
    }

    @Override
    public boolean equals(final Object o) {
        if (o == this)
            return true;
        if (!(o instanceof Set<?> other) || other.size() != size())
            return false;
        return containsAll(other);
    }

    @Override
    public int hashCode() {
        int sum = 0;
        for (Node<E> node = head; node != null; node = node.after)
            sum += Objects.hashCode(node.element);
        return sum;
    }

    /**
     * Returns {@code true} if this set contains no elements.
     *
     * @return {@code true} if this set has size {@code 0}
     */
    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * Returns a fail-fast iterator over the elements in this set in insertion order.
     *
     * <p>The returned iterator's {@code next()} method throws {@link NoSuchElementException}
     * when no elements remain and {@link ConcurrentModificationException} if the set is
     * structurally modified after iterator creation other than via the iterator's own
     * {@code remove()} method. Its {@code remove()} method throws {@link IllegalStateException}
     * if called before {@code next()} or twice in a row, and
     * {@link ConcurrentModificationException} on external structural modification.
     *
     * @return an {@link Iterator} over the elements in this set
     */
    public Iterator<E> iterator() {
        return new Iterator<>() {
            private Node<E> next = head;
            private Node<E> lastReturned = null;
            private int expectedModCount = modCount;

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public E next() {
                checkForComodification();
                Node<E> curr = next;
                if (curr == null)
                    throw new NoSuchElementException();
                lastReturned = curr;
                next = curr.after;
                return curr.element;
            }

            @Override
            public void remove() {
                if (lastReturned == null)
                    throw new IllegalStateException();
                checkForComodification();
                CustomLinkedSet.this.remove(lastReturned.element);
                lastReturned = null;
                expectedModCount = modCount;
            }

            private void checkForComodification() {
                if (modCount != expectedModCount) {
                    throw new ConcurrentModificationException();
                }
            }
        };
    }

    /**
     * Removes the specified element from this set if present, updating the bucket bin
     * (including tree balancing or untreeification when applicable) and unlinking the
     * corresponding entry from the insertion-order doubly-linked list.
     *
     * @param o element to be removed from this set (may be {@code null})
     * @return {@code true} if an element was removed as a result of this call
     */
    public boolean remove(final Object o) {
        Node<E>[] tab = table;
        if (tab == null || tab.length == 0)
            return false;
        int h = hash(o);
        int index = (tab.length - 1) & h;
        Node<E> first = tab[index];
        if (first == null)
            return false;
        return first instanceof TreeNode<E> treeFirst ? removeTreeNode(o, treeFirst, h, tab) :
                                                        removeNode(o, first, h, tab, index);
    }

    /**
     * Removes from this set all elements that are contained in the specified collection.
     *
     * @param c collection containing elements to be removed from this set
     * @return {@code true} if this set changed as a result of the call
     * @throws NullPointerException if {@code c} is {@code null}
     */
    public boolean removeAll(final Collection<?> c) {
        requireNonNull(c);
        if (isEmpty() || c.isEmpty())
            return false;
        if (c == this) {
            clear();
            return true;
        }
        return (c instanceof Set<?> && c.size() < size()) ? removeAllSet(c) : convertAndRemoveAll(c);
    }

    /**
     * Retains only the elements in this set that are contained in the specified collection.
     *
     * @param c collection containing elements to be retained in this set
     * @return {@code true} if this set changed as a result of the call
     * @throws NullPointerException if {@code c} is {@code null}
     */
    public boolean retainAll(final Collection<?> c) {
        requireNonNull(c);
        if (isEmpty() || c == this)
            return false;
        if (c.isEmpty()) {
            clear();
            return true;
        }
        return (c instanceof Set<?> && c.size() < size()) ? retainAllSet(c) : convertAndRetainAll(c);
    }

    /**
     * Returns the number of elements in this set.
     *
     * @return the number of elements in this set
     */
    public int size() {
        return size;
    }

    /**
     * Creates a {@link Spliterator} over the elements in this set reporting
     * {@link Spliterator#DISTINCT} and {@link Spliterator#ORDERED}.
     *
     * @return a {@code Spliterator} over the elements in this set
     */
    public Spliterator<E> spliterator() {
        return Spliterators.spliterator(this, Spliterator.DISTINCT | Spliterator.ORDERED);
    }

    /**
     * Returns an array containing all elements in this set in insertion order.
     *
     * @return an array containing all elements in this set
     */
    public Object[] toArray() {
        Object[] arr = new Object[size];
        int index = 0;
        for (Node<E> node = head; node != null; node = node.after)
            arr[index++] = node.element;
        return arr;
    }

    /**
     * Returns an array containing all elements in this set in insertion order; the runtime type
     * of the returned array is that of the specified array.
     *
     * @param <T> the component type of the array
     * @param a   the array into which elements are stored if large enough, or a new array of the
     *            same component type otherwise
     * @return an array containing all elements in this set
     * @throws NullPointerException if {@code a} is {@code null}
     */
    public <T> T[] toArray(final T[] a) {
        requireNonNull(a, "Array must not be null.");
        T[] arr = a.length < size ? (T[]) newInstance(a.getClass().getComponentType(), size) : a;
        int index = 0;
        for (Node<E> node = head; node != null; node = node.after)
            arr[index++] = (T) node.element;
        if (arr.length > size)
            arr[size] = null;
        return arr;
    }

    /**
     * Returns a string representation of this set in insertion order, formatted as
     * {@code [e1, e2, ...]}.
     *
     * @return a string representation of this set
     */
    @Override
    public String toString() {
        if (size == 0 || head == null)
            return "[]";
        StringBuilder sb = new StringBuilder((int) Math.min(1 << 20, Math.max(16L, size * 8L))).append('[');
        for (Node<E> node = head; node != null; node = node.after) {
            if (node != head)
                sb.append(", ");
            sb.append(node.element == this ? "(this Collection)" : node.element);
        }
        return sb.append(']').toString();
    }

    private boolean addNode(final E e, Node<E> first, final int h, final int index) {
        int binCount = 0;
        for (Node<E> node = first; node != null; node = node.next) {
            if (node.hash == h && (Objects.equals(e, node.element)))
                return false;
            binCount++;
        }
        Node<E> newNode = new Node<>(h, e, first);
        table[index] = newNode;
        linkTail(newNode);
        size++;
        modCount++;
        if (binCount >= TREEIFY_THRESHOLD - 1)
            treeifyBin(index);
        if (size > threshold)
            resize(table.length << 1);
        return true;
    }

    private boolean addTreeNode(final E e, final TreeNode<E> treeFirst, final Node<E>[] tab, final int h) {
        if (treeFirst.putTreeVal(tab, h, e, this) != null)
            return false;
        size++;
        modCount++;
        if (size > threshold)
            resize(table.length << 1);
        return true;
    }

    private static <E> int capacityFor(final Collection<? extends E> c) {
        requireNonNull(c);
        return Math.max(DEFAULT_INITIAL_CAPACITY, tableSizeFor((int) Math.min(Math.max((long) Math.ceil(c.size() /
                                                                (double) DEFAULT_LOAD_FACTOR), 1L), MAXIMUM_CAPACITY)));
    }

    private boolean convertAndRemoveAll(final Collection<?> c) {
        Collection<?> lookup = (!(c instanceof Set<?>) && c.size() > SET_CONVERSION_THRESHOLD) ? new HashSet<>(c) : c;
        Iterator<E> it = iterator();
        boolean modified = false;
        while (it.hasNext())
            if (lookup.contains(it.next())) {
                it.remove();
                modified = true;
            }
        return modified;
    }

    private boolean convertAndRetainAll(final Collection<?> c) {
        Collection<?> lookup = (!(c instanceof Set<?>) && c.size() > SET_CONVERSION_THRESHOLD) ? new HashSet<>(c) : c;
        Iterator<E> it = iterator();
        boolean modified = false;
        while (it.hasNext())
            if (!lookup.contains(it.next())) {
                it.remove();
                modified = true;
            }
        return modified;
    }

    private void ensureCapacity(final int additional) {
        if (additional <= 0)
            return;
        int boundedAdditional = Math.min(additional, MAXIMUM_PREALLOCATE_CAPACITY);
        long totalNeeded = (long) size + boundedAdditional;
        long rawCapacity = (long) Math.ceil(totalNeeded / (double) loadFactor);
        int capped = (int) Math.min(Math.max(rawCapacity, 1L), MAXIMUM_CAPACITY);
        int target = tableSizeFor(capped);
        if (table == null)
            resize(target);
        else
            while (table.length < target && table.length < MAXIMUM_CAPACITY)
                resize(table.length << 1);
    }

    private Node<E> findNode(final Object o) {
        Node<E>[] tab = table;
        if (tab == null || tab.length == 0)
            return null;
        int h = hash(o);
        int index = (tab.length - 1) & h;
        Node<E> first = tab[index];
        if (first == null)
            return null;
        if (first instanceof TreeNode<E> treeFirst)
            return (Node<E>) treeFirst.getTreeNode(h, o);
        for (Node<E> node = first; node != null; node = node.next)
            if (node.hash == h && Objects.equals(o, node.element))
                return node;
        return null;
    }

    private static int hash(final Object key) {
        int h;
        return (key == null) ? 0 : (h = key.hashCode()) ^ (h >>> 16);
    }

    void linkTail(final Node<E> node) {
        if (head == null)
            head = node;
        else {
            tail.after = node;
            node.before = tail;
        }
        tail = node;
    }

    private boolean removeNode(final Object o, final Node<E> first, final int h, final Node<E>[] tab, final int index) {
        Node<E> previous = null;
        Node<E> current = first;
        while (current != null) {
            if (current.hash == h && Objects.equals(o, current.element)) {
                if (previous == null)
                    tab[index] = current.next;
                else
                    previous.next = current.next;
                unlink(current);
                size--;
                modCount++;
                return true;
            }
            previous = current;
            current = current.next;
        }
        return false;
    }

    private boolean removeAllSet(final Collection<?> c) {
        boolean modified = false;
        for (Object o : c)
            if (remove(o))
                modified = true;
        return modified;
    }

    private boolean removeTreeNode(final Object o, final TreeNode<E> treeFirst, final int h, final Node<E>[] tab) {
        TreeNode<E> target = (TreeNode<E>) treeFirst.getTreeNode(h, o);
        if (target == null)
            return false;
        target.removeTreeNode(tab, this);
        unlink(target);
        size--;
        modCount++;
        return true;
    }

    /**
     * Puts newNode in oldNode's place in the insertion-order list.
     * Used when a tree bin is untreeified and each TreeNode is replaced by a plain Node.
     *
     * @param oldNode the node being replaced
     * @param newNode the node taking its place
     */
    void replaceLink(final Node<E> oldNode, final Node<E> newNode) {
        Node<E> b = oldNode.before, a = oldNode.after;
        newNode.before = b;
        newNode.after = a;
        if (b == null)
            head = newNode;
        else
            b.after = newNode;
        if (a == null)
            tail = newNode;
        else
            a.before = newNode;
    }

    private void resize(final int newCapacity) {
        Node<E>[] oldTable = table;
        int oldCapacity = (oldTable == null) ? 0 : oldTable.length;
        if (oldCapacity == MAXIMUM_CAPACITY) {
            threshold = Integer.MAX_VALUE;
            return;
        }
        Node<E>[] newTable = (Node<E>[]) new Node[newCapacity];
        if (oldTable != null) {
            for (int i = 0; i < oldCapacity; i++) {
                Node<E> e = oldTable[i];
                if (e != null) {
                    oldTable[i] = null;
                    if (e instanceof TreeNode<E> treeNode) {
                        treeNode.split(newTable, i, oldCapacity, this);
                    } else if (e.next == null) {
                        newTable[(newCapacity - 1) & e.hash] = e;
                    } else {
                        Node<E> loHead = null, loTail = null;
                        Node<E> hiHead = null, hiTail = null;
                        Node<E> next;
                        do {
                            next = e.next;
                            if ((e.hash & oldCapacity) == 0) {
                                if (loTail == null)
                                    loHead = e;
                                else
                                    loTail.next = e;
                                loTail = e;
                            } else {
                                if (hiTail == null)
                                    hiHead = e;
                                else
                                    hiTail.next = e;
                                hiTail = e;
                            }
                        } while ((e = next) != null);

                        if (loTail != null) {
                            loTail.next = null;
                            newTable[i] = loHead;
                        }
                        if (hiTail != null) {
                            hiTail.next = null;
                            newTable[i + oldCapacity] = hiHead;
                        }
                    }
                }
            }
        }
        table = newTable;
        threshold = (int) Math.min(newCapacity * (double) loadFactor, Integer.MAX_VALUE);
    }

    private boolean retainAllSet(final Collection<?> c) {
        boolean modified = false;
        Iterator<E> it = iterator();
        while (it.hasNext())
            if (!c.contains(it.next())) {
                it.remove();
                modified = true;
            }
        return modified;
    }

    private static int tableSizeFor(final int cap) {
        int n = cap - 1;
        n |= n >>> 1;
        n |= n >>> 2;
        n |= n >>> 4;
        n |= n >>> 8;
        n |= n >>> HASH_BITS_TO_SHIFT;
        return (n < 0) ? 1 : (n >= MAXIMUM_CAPACITY) ? MAXIMUM_CAPACITY : n + 1;
    }

    private void treeifyBin(final int index) {
        Node<E>[] currentTab = table;
        if (currentTab == null || currentTab.length < MIN_TREEIFY_CAPACITY) {
            resize(currentTab == null ? DEFAULT_INITIAL_CAPACITY : currentTab.length << 1);
            return;
        }
        Node<E> first = currentTab[index];
        if (first == null || first instanceof TreeNode<?>)
            return;
        TreeNode<E> hd = null;
        TreeNode<E> tl = null;
        for (Node<E> p = first; p != null; p = p.next) {
            TreeNode<E> treeNode = new TreeNode<>(p.hash, p.element, null);
            treeNode.before = p.before;
            treeNode.after = p.after;
            if (p.before == null)
                head = treeNode;
            else
                p.before.after = treeNode;
            if (p.after == null)
                tail = treeNode;
            else
                p.after.before = treeNode;

            if (tl == null)
                hd = treeNode;
            else {
                treeNode.previous = tl;
                tl.next = treeNode;
            }
            tl = treeNode;
        }
        currentTab[index] = hd;
        hd.treeify(currentTab);
    }

    private void unlink(final Node<E> node) {
        if (node.before == null)
            head = node.after;
        else
            node.before.after = node.after;
        if (node.after == null)
            tail = node.before;
        else
            node.after.before = node.before;
        node.before = null;
        node.after = null;
    }
}