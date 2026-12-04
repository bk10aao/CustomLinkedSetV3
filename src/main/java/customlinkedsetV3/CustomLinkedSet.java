package customlinkedsetV3;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;

import static java.lang.reflect.Array.newInstance;
import static java.util.Objects.requireNonNull;


public class CustomLinkedSet<E> implements Set<E>, Cloneable {

    private static final int DEFAULT_INITIAL_CAPACITY = 16;
    private static final int HASH_BITS_TO_SHIFT = 16;
    private static final int MAXIMUM_CAPACITY = 1 << 30;
    private static final int MAXIMUM_PREALLOCATE_CAPACITY = 1 << 20;
    private static final int SET_CONVERSION_THRESHOLD = 16;
    private static final float DEFAULT_LOAD_FACTOR = 0.75f;

    private transient Node<E>[] table;
    private transient Node<E> head;
    private transient Node<E> tail;

    private transient int initialTableCapacity;
    private transient int size;
    private transient int threshold;
    private final float loadFactor;

    public CustomLinkedSet() {
        this.loadFactor = DEFAULT_LOAD_FACTOR;
        this.initialTableCapacity = DEFAULT_INITIAL_CAPACITY;
    }

    public CustomLinkedSet(final int initialCapacity) {
        this(initialCapacity, DEFAULT_LOAD_FACTOR);
    }

    public CustomLinkedSet(final int initialCapacity, final float loadFactor) {
        if (initialCapacity < 0 || loadFactor <= 0 || Float.isNaN(loadFactor))
            throw new IllegalArgumentException();
        this.loadFactor = loadFactor;
        int cap = tableSizeFor(initialCapacity);
        this.initialTableCapacity = cap;
        this.threshold = (int) Math.min(cap * (double) loadFactor, Integer.MAX_VALUE);
    }

    public CustomLinkedSet(final Collection<? extends E> c) {
        this.loadFactor = DEFAULT_LOAD_FACTOR;
        this.initialTableCapacity = capacityFor(c);
        this.threshold = (int) Math.min(this.initialTableCapacity * (double) loadFactor, Integer.MAX_VALUE);
        addAll(c);
    }

    public boolean add(final E e) {
        if (table == null)
            resize(initialTableCapacity > 0 ? initialTableCapacity : DEFAULT_INITIAL_CAPACITY);
        else if (size >= threshold)
            resize(table.length << 1);
        int h = hash(e);
        int index = (table.length - 1) & h;
        for (Node<E> node = table[index]; node != null; node = node.next)
            if (node.hash == h && (Objects.equals(e, node.element)))
                return false;
        Node<E> newNode = new Node<>(h, e, table[index]);
        table[index] = newNode;
        linkTail(newNode);
        size++;
        return true;
    }

    public void clear() {
        if(size == 0)
            return;
        size = 0;
        if (table != null)
            Arrays.fill(table, null);
        head = null;
        tail = null;
    }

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

    public boolean contains(final Object o) {
        Node<E> node = findNode(o);
        return node != null;
    }

    public boolean containsAll(final Collection<?> c) {
        requireNonNull(c);
        if (c == this || c.isEmpty())
            return true;
        if (isEmpty() || (c instanceof Set<?> && c.size() > size()))
            return false;
        for (Object e : c)
            if (findNode(e) == null)
                return false;
        return true;
    }

    public boolean addAll(Collection<? extends E> c) {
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
        Node<E>[] tab = table;
        if (tab != null)
            for (Node<E> node : tab)
                while (node != null) {
                    if (node.element != null)
                        sum += node.element.hashCode();
                    node = node.next;
                }
        return sum;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public Iterator<E> iterator() {
        return new Iterator<>() {
            private Node<E> next = head;
            private Node<E> lastReturned = null;

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public E next() {
                Node<E> curr = next;
                if (curr == null)
                    throw new NoSuchElementException();
                lastReturned = curr;
                next = curr.after;
                return curr.element;
            }

            @Override
            public void remove() {
                if (lastReturned == null) {
                    throw new IllegalStateException();
                }
                CustomLinkedSet.this.remove(lastReturned.element);
                lastReturned = null;
            }
        };
    }

    public boolean remove(final Object o) {
        Node<E>[] tab = table;
        if(tab == null || tab.length == 0)
            return false;
        int h = hash(o);
        int index = (tab.length - 1) & h;
        Node<E> previous = null;
        Node<E> current = tab[index];
        while(current != null) {
            if(current.hash == h && (Objects.equals(o, current.element))) {
                if(previous == null)
                    tab[index] = current.next;
                else
                    previous.next = current.next;
                unlink(current);
                size--;
                return true;
            }
            previous = current;
            current = current.next;
        }
        return false;
    }

    public boolean removeAll(final Collection<?> c) {
        requireNonNull(c);
        if (isEmpty() || c.isEmpty())
            return false;
        if (c == this) {
            clear();
            return true;
        }
        boolean modified = false;
        if (c instanceof Set<?> && c.size() < size()) {
            for (Object o : c)
                if (remove(o))
                    modified = true;
            return modified;
        }
        Collection<?> lookup = (!(c instanceof Set<?>) && c.size() > SET_CONVERSION_THRESHOLD)
                ? new HashSet<>(c)
                : c;
        Iterator<E> it = iterator();
        while (it.hasNext())
            if (lookup.contains(it.next())) {
                it.remove();
                modified = true;
            }
        return modified;
    }

    public boolean retainAll(final Collection<?> c) {
        requireNonNull(c);
        if (isEmpty() || c == this)
            return false;
        if (c.isEmpty()) {
            clear();
            return true;
        }
        Collection<?> lookup = (!(c instanceof Set<?>) && c.size() > SET_CONVERSION_THRESHOLD)
                ? new HashSet<>(c)
                : c;
        boolean modified = false;
        Iterator<E> it = iterator();
        while (it.hasNext())
            if (!lookup.contains(it.next())) {
                it.remove();
                modified = true;
            }
        return modified;
    }

    public int size() {
        return size;
    }

    public Spliterator<E> spliterator() {
        return Spliterators.spliterator(this, Spliterator.DISTINCT | Spliterator.ORDERED);
    }

    public Object[] toArray() {
        Object[] arr = new Object[size];
        int index = 0;
        for (Node<E> node = head; node != null; node = node.after)
            arr[index++] = node.element;
        return arr;
    }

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

    @Override
    public String toString() {
        if (size == 0 || head == null)
            return "[]";
        StringBuilder sb = new StringBuilder((int) Math.min(1 << 20, Math.max(16L, size * 8L))).append('[');
        for (Node<E> node = head; node != null; node = node.after) {
            if (node != head)
                sb.append(", ");
            sb.append(node.element);
        }
        return sb.append(']').toString();
    }

    private static <E> int capacityFor(final Collection<? extends E> c) {
        requireNonNull(c);
        return Math.max(DEFAULT_INITIAL_CAPACITY, tableSizeFor((int) Math.min(Math.max((long) Math.ceil(c.size() /
                                                                (double) DEFAULT_LOAD_FACTOR), 1L), MAXIMUM_CAPACITY)));
    }

    private void ensureCapacity(final int additional) {
        if (additional <= 0)
            return;
        int boundedAdditional = Math.min(additional, MAXIMUM_PREALLOCATE_CAPACITY);
        long totalNeeded = (long) size + boundedAdditional;
        long rawCapacity = (long) Math.ceil(totalNeeded / (double) loadFactor);
        int capped = (int) Math.min(Math.max(rawCapacity, 1L), MAXIMUM_CAPACITY);
        int target = tableSizeFor(capped);
        int currentCapacity = (table == null) ? 0 : table.length;
        if (target > currentCapacity)
            resize(target);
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

    private static int hash(final Object key) {
        int h;
        return (key == null) ? 0 : (h = key.hashCode()) ^ (h >>> 16);
    }

    private void linkTail(final Node<E> node) {
        if(head == null)
            head = node;
        else {
            tail.after = node;
            node.before = tail;
        }
        tail = node;
    }

    private Node<E> findNode(final Object o) {
        Node<E>[] tab = table;
        if (tab == null || tab.length == 0) {
            return null;
        }
        int h = hash(o);
        int index = (tab.length - 1) & h;
        for (Node<E> node = tab[index]; node != null; node = node.next) {
            if (node.hash == h && Objects.equals(o, node.element)) {
                return node;
            }
        }
        return null;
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
                    do {
                        Node<E> next = e.next;
                        int index = (newCapacity - 1) & e.hash;
                        e.next = newTable[index];
                        newTable[index] = e;
                        e = next;
                    } while (e != null);
                }
            }
        }
        table = newTable;
        threshold = (int) Math.min(newCapacity * (double) loadFactor, Integer.MAX_VALUE);
    }

    private void unlink(final Node<E> node) {
        if(node.before != null)
            node.before.after = node.after;
        else
            head = node.after;
        if(node.after != null)
            node.after.before = node.before;
        else
            tail = node.before;
        node.before = null;
        node.after = null;
    }

    private static final class Node<E> {
        final int hash;
        final E element;
        Node<E> next;
        Node<E> before;
        Node<E> after;

        public Node(int hash, E element, Node<E> next) {
            this.hash = hash;
            this.element = element;
            this.next = next;
        }
    }
}