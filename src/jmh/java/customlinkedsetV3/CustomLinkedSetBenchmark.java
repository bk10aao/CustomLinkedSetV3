package customlinkedsetV3;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.results.format.ResultFormatType;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.RunnerException;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 10, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
public class CustomLinkedSetBenchmark {

    private static final int LOOKUP_BLOCK = 1000;
    private static final int BUCKET_COLLISION_KEYS = 256;
    private static final int TREE_BUCKET_KEYS = 32;
    private static final int UNTREEIFY_START_KEYS = 12;
    private static final int UNTREEIFY_REMOVE_COUNT = 7; // 12 -> 5 (<= UNTREEIFY_THRESHOLD of 6)

    @Param({"10000", "20000", "30000", "40000", "50000", "60000", "70000", "80000", "90000", "100000"})
    public int size;

    // ---- read-only fixtures -------------------------------------------------------------------------------------
    private CustomLinkedSet<Integer> baseSet;
    private CustomLinkedSet<Integer> equalSet;
    private CustomLinkedSet<Integer> nullSet;
    private Integer[] hitKeys;
    private Integer[] missKeys;
    private Integer singleMissKey;

    private Collection<Integer> inputCollection;
    private Collection<Integer> smallInputCollection;
    private Collection<Integer> removeSmallList;      // N/5 elements -> iterates argument when set is larger
    private Collection<Integer> removeEqualSizeList;  // N elements (half overlapping)
    private Set<Integer> removeLargerSet;             // 2N elements (half overlapping)
    private Collection<Integer> retainList;           // N/2 even numbers, a List
    private Set<Integer> retainJdkHashSet;            // java.util.HashSet
    private Set<Integer> retainOwnSet;                // CustomLinkedSet
    private Set<Integer> retainTreeSet;               // TreeSet

    private CustomLinkedSet<Collider> treeCollisionSet;
    private Collider[] treeColliders;
    private CustomLinkedSet<ComparableCollider> comparableTreeSet;
    private ComparableCollider[] comparableColliders;
    private List<Collider> untreeifyInitialKeys;

    // ---- fixtures restored after every operation ----------------------------------------------------------------
    private CustomLinkedSet<Integer> mutableSet;
    private CustomLinkedSet<Integer> hitRemoveSet;
    private CustomLinkedSet<Collider> collisionBucketSet;
    private Collider[] colliders;

    private int removeCursor;
    private int hitRemoveCursor;

    /** Elements that share one hash code so they chain into a single bucket. */
    public static final class Collider {
        final int id;

        Collider(int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Collider c && c.id == id;
        }
    }

    /** Comparable elements sharing one hash code for treeified bin comparison. */
    public static final class ComparableCollider implements Comparable<ComparableCollider> {
        final int id;

        ComparableCollider(int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ComparableCollider c && c.id == id;
        }

        @Override
        public int compareTo(ComparableCollider other) {
            return Integer.compare(this.id, other.id);
        }
    }

    /** Fresh copy per invocation for destructive operations (clone time is NOT measured). */
    @State(Scope.Thread)
    public static class Fresh {
        @Param({"10000", "20000", "30000", "40000", "50000", "60000", "70000", "80000", "90000", "100000"})
        public int size;

        CustomLinkedSet<Integer> base;
        CustomLinkedSet<Integer> work;

        @Setup(Level.Trial)
        public void trial() {
            base = new CustomLinkedSet<>();
            for (int i = 0; i < size; i++) {
                base.add(i);
            }
        }

        @Setup(Level.Invocation)
        public void fresh() {
            work = copyOf(base);
        }
    }

    /** Fresh treeified collision set per invocation for untreeification benchmarks. */
    @State(Scope.Thread)
    public static class FreshTreeBin {
        CustomLinkedSet<Collider> work;
        Collider[] keysToRemove;

        @Setup(Level.Trial)
        public void setupKeys() {
            keysToRemove = new Collider[UNTREEIFY_REMOVE_COUNT];
        }

        @Setup(Level.Invocation)
        public void fresh() {
            work = new CustomLinkedSet<>(64);
            for (int i = 0; i < UNTREEIFY_START_KEYS; i++) {
                Collider key = new Collider(i);
                work.add(key);
                if (i < UNTREEIFY_REMOVE_COUNT) {
                    keysToRemove[i] = key;
                }
            }
        }
    }

    static CustomLinkedSet<Integer> copyOf(CustomLinkedSet<Integer> s) {
        return s.clone();
    }

    @Setup(Level.Trial)
    public void setupTrial() {
        Random random = new Random(42);

        baseSet = new CustomLinkedSet<>();
        equalSet = new CustomLinkedSet<>();
        for (int i = 0; i < size; i++) {
            baseSet.add(i);
            equalSet.add(i);
        }
        mutableSet = copyOf(baseSet);
        hitRemoveSet = copyOf(baseSet);
        singleMissKey = size + 1;

        nullSet = new CustomLinkedSet<>(baseSet);
        nullSet.add(null);

        hitKeys = new Integer[LOOKUP_BLOCK];
        missKeys = new Integer[LOOKUP_BLOCK];
        for (int i = 0; i < LOOKUP_BLOCK; i++) {
            hitKeys[i] = random.nextInt(size);
            missKeys[i] = size + random.nextInt(size);
        }

        inputCollection = range(0, size);
        smallInputCollection = range(0, Math.max(1, size / 10));
        removeSmallList = range(0, size / 5);
        removeEqualSizeList = range(size / 2, size / 2 + size);
        removeLargerSet = new CustomLinkedSet<>(range(size / 2, size / 2 + 2 * size));

        Collection<Integer> evens = new ArrayList<>(size / 2);
        for (int i = 0; i < size; i += 2) {
            evens.add(i);
        }
        retainList = evens;
        retainJdkHashSet = new HashSet<>(evens);
        retainOwnSet = new CustomLinkedSet<>(evens);
        retainTreeSet = new TreeSet<>(evens);

        collisionBucketSet = new CustomLinkedSet<>(1024);
        colliders = new Collider[BUCKET_COLLISION_KEYS];
        for (int i = 0; i < BUCKET_COLLISION_KEYS; i++) {
            colliders[i] = new Collider(i);
            collisionBucketSet.add(colliders[i]);
        }

        treeCollisionSet = new CustomLinkedSet<>(64);
        treeColliders = new Collider[TREE_BUCKET_KEYS];
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            treeColliders[i] = new Collider(i);
            treeCollisionSet.add(treeColliders[i]);
        }

        comparableTreeSet = new CustomLinkedSet<>(64);
        comparableColliders = new ComparableCollider[TREE_BUCKET_KEYS];
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            comparableColliders[i] = new ComparableCollider(i);
            comparableTreeSet.add(comparableColliders[i]);
        }

        untreeifyInitialKeys = new ArrayList<>(UNTREEIFY_START_KEYS);
        for (int i = 0; i < UNTREEIFY_START_KEYS; i++) {
            untreeifyInitialKeys.add(new Collider(i));
        }

        if (!baseSet.equals(equalSet)
                || !nullSet.contains(null)
                || collisionBucketSet.size() != BUCKET_COLLISION_KEYS
                || treeCollisionSet.size() != TREE_BUCKET_KEYS
                || comparableTreeSet.size() != TREE_BUCKET_KEYS) {
            throw new IllegalStateException("fixture setup failed");
        }
    }

    private static Collection<Integer> range(int fromInclusive, int toExclusive) {
        ArrayList<Integer> list = new ArrayList<>(toExclusive - fromInclusive);
        for (int i = fromInclusive; i < toExclusive; i++) {
            list.add(i);
        }
        return list;
    }

    private static void check(boolean condition, String msg) {
        if (!condition) {
            throw new AssertionError(msg);
        }
    }

    // =========================================================================================================
    // Constructors
    // =========================================================================================================

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkConstructor() {
        return new CustomLinkedSet<>();
    }

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkConstructorCapacity() {
        return new CustomLinkedSet<>(size);
    }

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkConstructorCapacityLoadFactor() {
        return new CustomLinkedSet<>(size, 0.75f);
    }

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkConstructorCollection() {
        return new CustomLinkedSet<>(inputCollection);
    }

    // =========================================================================================================
    // Insertion and copying
    // =========================================================================================================

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkAdd() {
        CustomLinkedSet<Integer> s = new CustomLinkedSet<>();
        for (int j = 0; j < size; j++) {
            s.add(j);
        }
        return s;
    }

    @Benchmark
    public boolean benchmarkAddAll() {
        CustomLinkedSet<Integer> s = new CustomLinkedSet<>();
        return s.addAll(inputCollection);
    }

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkClone() {
        return copyOf(baseSet);
    }

    @Benchmark
    public int benchmarkTreeifyBinOnAdd() {
        CustomLinkedSet<Collider> set = new CustomLinkedSet<>(64);
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            set.add(new Collider(i));
        }
        return set.size();
    }

    // =========================================================================================================
    // Lookup
    // =========================================================================================================

    @Benchmark
    @OperationsPerInvocation(LOOKUP_BLOCK)
    public int benchmarkContainsHit() {
        int hits = 0;
        for (Integer key : hitKeys) {
            if (baseSet.contains(key)) {
                hits++;
            }
        }
        return hits;
    }

    @Benchmark
    @OperationsPerInvocation(LOOKUP_BLOCK)
    public int benchmarkContainsMiss() {
        int hits = 0;
        for (Integer key : missKeys) {
            if (baseSet.contains(key)) {
                hits++;
            }
        }
        return hits;
    }

    @Benchmark
    public boolean benchmarkContainsNull() {
        return nullSet.contains(null);
    }

    @Benchmark
    @OperationsPerInvocation(BUCKET_COLLISION_KEYS)
    public int benchmarkContainsCollisionBucket() {
        int hits = 0;
        for (Collider c : colliders) {
            if (collisionBucketSet.contains(c)) {
                hits++;
            }
        }
        return hits;
    }

    @Benchmark
    @OperationsPerInvocation(TREE_BUCKET_KEYS)
    public int benchmarkContainsTreeBucketNonComparable() {
        int hits = 0;
        for (Collider c : treeColliders) {
            if (treeCollisionSet.contains(c)) {
                hits++;
            }
        }
        return hits;
    }

    @Benchmark
    @OperationsPerInvocation(TREE_BUCKET_KEYS)
    public int benchmarkContainsTreeBucketComparable() {
        int hits = 0;
        for (ComparableCollider c : comparableColliders) {
            if (comparableTreeSet.contains(c)) {
                hits++;
            }
        }
        return hits;
    }

    @Benchmark
    public boolean benchmarkContainsAll() {
        return baseSet.containsAll(smallInputCollection);
    }

    @Benchmark
    public boolean benchmarkEquals() {
        return baseSet.equals(equalSet);
    }

    @Benchmark
    public int benchmarkHashCode() {
        return baseSet.hashCode();
    }

    @Benchmark
    public boolean benchmarkIsEmpty() {
        return baseSet.isEmpty();
    }

    @Benchmark
    public int benchmarkSize() {
        return baseSet.size();
    }

    // =========================================================================================================
    // Traversal and conversion
    // =========================================================================================================

    @Benchmark
    public int benchmarkIterator() {
        int sum = 0;
        for (Integer item : baseSet) {
            sum += item;
        }
        return sum;
    }

    @Benchmark
    public int benchmarkSpliterator() {
        Spliterator<Integer> spliterator = baseSet.spliterator();
        final int[] sum = {0};
        spliterator.forEachRemaining(i -> sum[0] += i);
        return sum[0];
    }

    @Benchmark
    public Object[] benchmarkToArray() {
        return baseSet.toArray();
    }

    @Benchmark
    public Integer[] benchmarkToArrayT() {
        return baseSet.toArray(new Integer[0]);
    }

    @Benchmark
    public String benchmarkToString() {
        return baseSet.toString();
    }

    // =========================================================================================================
    // Single-element removal
    // =========================================================================================================

    @Benchmark
    public boolean benchmarkRemoveHit() {
        Integer key = hitKeys[hitRemoveCursor];
        hitRemoveCursor = (hitRemoveCursor + 1 == LOOKUP_BLOCK) ? 0 : hitRemoveCursor + 1;
        boolean removed = hitRemoveSet.remove(key);
        hitRemoveSet.add(key);
        return removed;
    }

    @Benchmark
    public boolean benchmarkRemoveMiss() {
        return baseSet.remove(singleMissKey);
    }

    @Benchmark
    public boolean benchmarkRemoveAndReadd() {
        Integer key = hitKeys[removeCursor];
        removeCursor = (removeCursor + 1 == LOOKUP_BLOCK) ? 0 : removeCursor + 1;
        boolean removed = mutableSet.remove(key);
        mutableSet.add(key);
        return removed;
    }

    @Benchmark
    public boolean benchmarkRemoveAndReaddFresh(Fresh f) {
        Integer key = hitKeys[removeCursor];
        removeCursor = (removeCursor + 1 == LOOKUP_BLOCK) ? 0 : removeCursor + 1;
        boolean removed = f.work.remove(key);
        f.work.add(key);
        return removed;
    }

    @Benchmark
    public boolean benchmarkRemoveAndReaddNull() {
        boolean removed = nullSet.remove(null);
        nullSet.add(null);
        return removed;
    }

    @Benchmark
    @OperationsPerInvocation(BUCKET_COLLISION_KEYS)
    public int benchmarkRemoveAndReaddCollisionBucket() {
        int removed = 0;
        for (Collider c : colliders) {
            if (collisionBucketSet.remove(c)) {
                removed++;
            }
            collisionBucketSet.add(c);
        }
        return removed;
    }

    @Benchmark
    public int benchmarkUntreeifyOnRemove(FreshTreeBin f) {
        for (int i = 0; i < UNTREEIFY_REMOVE_COUNT; i++) {
            f.work.remove(f.keysToRemove[i]);
        }
        return f.work.size();
    }

    // =========================================================================================================
    // Bulk removal on a fresh copy per invocation
    // =========================================================================================================

    @Benchmark
    public boolean benchmarkRemoveAllSmallList(Fresh f) {
        return f.work.removeAll(removeSmallList);
    }

    @Benchmark
    public boolean benchmarkRemoveAllEqualSizeList(Fresh f) {
        return f.work.removeAll(removeEqualSizeList);
    }

    @Benchmark
    public boolean benchmarkRemoveAllLargerSet(Fresh f) {
        return f.work.removeAll(removeLargerSet);
    }

    @Benchmark
    public boolean benchmarkRemoveIf(Fresh f) {
        return f.work.removeIf(i -> (i & 1) == 0);
    }

    @Benchmark
    public int benchmarkIteratorRemoveAll(Fresh f) {
        int removed = 0;
        for (Iterator<Integer> it = f.work.iterator(); it.hasNext(); ) {
            it.next();
            it.remove();
            removed++;
        }
        return removed;
    }

    @Benchmark
    public CustomLinkedSet<Integer> benchmarkClear(Fresh f) {
        f.work.clear();
        return f.work;
    }

    // =========================================================================================================
    // retainAll with every kind of argument (fresh copy per invocation)
    // =========================================================================================================

    @Benchmark
    public boolean benchmarkRetainAllList(Fresh f) {
        return f.work.retainAll(retainList);
    }

    @Benchmark
    public boolean benchmarkRetainAllJdkHashSetArg(Fresh f) {
        return f.work.retainAll(retainJdkHashSet);
    }

    @Benchmark
    public boolean benchmarkRetainAllOwnSetArg(Fresh f) {
        return f.work.retainAll(retainOwnSet);
    }

    @Benchmark
    public boolean benchmarkRetainAllTreeSetArg(Fresh f) {
        return f.work.retainAll(retainTreeSet);
    }

    // =========================================================================================================
    // Edge-case & branch-coverage scenarios
    // =========================================================================================================

    @Benchmark
    public int benchmarkEdgeConstructorAndBounds() {
        expectIllegalArgument(() -> new CustomLinkedSet<Integer>(-1));
        expectIllegalArgument(() -> new CustomLinkedSet<Integer>(16, 0.0f));
        expectIllegalArgument(() -> new CustomLinkedSet<Integer>(16, -0.5f));
        expectIllegalArgument(() -> new CustomLinkedSet<Integer>(16, Float.NaN));
        expectNullPointer(() -> new CustomLinkedSet<Integer>(null));

        CustomLinkedSet<Integer> zeroCap = new CustomLinkedSet<>(0);
        check(zeroCap.isEmpty() && zeroCap.add(1) && zeroCap.contains(1), "zeroCap failed");
        check(!zeroCap.addAll(List.of(1)), "duplicate-only addAll should return false");

        // Large-collection capacityFor path without int overflow
        Collection<Object> largeView = new java.util.AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE - 1;
            }

            @Override
            public Iterator<Object> iterator() {
                return Collections.emptyIterator();
            }
        };
        CustomLinkedSet<Object> largeCapSet = new CustomLinkedSet<>(largeView);
        check(largeCapSet.isEmpty(), "large capacityFor set should be empty");
        return zeroCap.size();
    }

    @Benchmark
    public boolean benchmarkEdgeNullsAndNullArgs() {
        CustomLinkedSet<String> set = new CustomLinkedSet<>();
        check(set.add("a"), "add a");
        check(set.add(null) && !set.add(null), "duplicate null failed");
        check(set.add("b"), "add b");
        check(set.contains(null), "contains null");
        check("[a, null, b]".equals(set.toString()), "mixed null toString failed");
        check(set.hashCode() == ("a".hashCode() + "b".hashCode()), "mixed null hashCode failed");
        check(set.remove(null) && !set.remove(null), "remove null");
        check("[a, b]".equals(set.toString()), "post-remove null toString failed");

        expectNullPointer(() -> set.addAll(null));
        expectNullPointer(() -> set.containsAll(null));
        expectNullPointer(() -> set.removeAll(null));
        expectNullPointer(() -> set.retainAll(null));
        expectNullPointer(() -> set.toArray((String[]) null));
        return true;
    }

    @Benchmark
    public int benchmarkEdgeUnlinkAndBucketChains() {
        // Single-element removal resets head and tail to null
        CustomLinkedSet<String> single = new CustomLinkedSet<>();
        check(!single.contains("x") && !single.remove("x"), "empty table lookup/remove");
        check(single.add("only") && single.remove("only") && single.isEmpty() && "[]".equals(single.toString()),
                "single-element remove failed");

        // Head, middle, and tail removal in doubly-linked list + bucket chain removal
        CustomLinkedSet<Collider> chainSet = new CustomLinkedSet<>(16);
        Collider c0 = new Collider(0);
        Collider c1 = new Collider(1);
        Collider c2 = new Collider(2);
        Collider c3 = new Collider(3);
        chainSet.addAll(List.of(c0, c1, c2, c3));

        // Remove middle element (c1)
        check(chainSet.remove(c1) && chainSet.size() == 3, "remove middle");
        // Remove head element (c0)
        check(chainSet.remove(c0) && chainSet.size() == 2, "remove head");
        // Remove tail element (c3)
        check(chainSet.remove(c3) && chainSet.size() == 1, "remove tail");
        check(chainSet.contains(c2), "remaining element");
        return chainSet.size();
    }

    @Benchmark
    public int benchmarkEdgeIteratorAndToArraySizing() {
        CustomLinkedSet<String> set = new CustomLinkedSet<>(List.of("first", "second", "third"));
        Iterator<String> it = set.iterator();
        expectIllegalState(it::remove);
        check("first".equals(it.next()), "first");
        it.remove();
        expectIllegalState(it::remove);
        check("second".equals(it.next()) && "third".equals(it.next()), "next elements");
        it.remove();
        check(!it.hasNext(), "end of iterator");
        expectNoSuchElement(it::next);

        String[] smaller = new String[0];
        String[] resSmaller = set.toArray(smaller);
        check(resSmaller != smaller && resSmaller.length == 1 && "second".equals(resSmaller[0]), "smaller array");

        String[] exact = new String[1];
        check(set.toArray(exact) == exact && "second".equals(exact[0]), "exact array");

        String[] larger = new String[]{"x", "y"};
        check(set.toArray(larger) == larger && "second".equals(larger[0]) && larger[1] == null, "larger array");
        return set.size();
    }

    @Benchmark
    public boolean benchmarkEdgeBulkAndEqualsBranches() {
        CustomLinkedSet<Integer> set = new CustomLinkedSet<>(List.of(1, 2, 3, 4));
        check(!set.addAll(Collections.emptyList()), "empty addAll");
        check(set.containsAll(set) && set.containsAll(Collections.emptyList()), "self/empty containsAll");
        check(!set.removeAll(Collections.emptyList()) && !set.retainAll(set), "noop bulk");

        check(!new CustomLinkedSet<Integer>().containsAll(List.of(1)), "empty set containsAll");
        check(!set.containsAll(new HashSet<>(Arrays.asList(1, 2, 3, 4, 5))), "larger set containsAll");
        check(!set.containsAll(List.of(1, 99)), "missing containsAll");

        CustomLinkedSet<Integer> s1 = set.clone();
        check(s1.removeAll(Set.of(2, 99)) && s1.size() == 3, "smaller set removeAll");

        CustomLinkedSet<Integer> s2 = set.clone();
        check(s2.removeAll(List.of(1, 4, 100)) && s2.size() == 2, "list removeAll");

        CustomLinkedSet<Integer> s3 = set.clone();
        check(s3.removeAll(s3) && s3.isEmpty(), "self removeAll");

        CustomLinkedSet<Integer> r1 = set.clone();
        check(r1.retainAll(List.of(2, 4, 50)) && r1.size() == 2, "list retainAll");

        CustomLinkedSet<Integer> r2 = set.clone();
        check(r2.retainAll(Set.of(1, 3)) && r2.size() == 2, "set retainAll");

        CustomLinkedSet<Integer> r3 = set.clone();
        check(r3.retainAll(Collections.emptyList()) && r3.isEmpty() && !r3.retainAll(List.of(1)), "empty retainAll");

        check(set.equals(set) && set.equals(new HashSet<>(List.of(4, 3, 2, 1))), "equals true");
        check(!set.equals(List.of(1, 2, 3, 4))
                && !set.equals(new HashSet<>(List.of(1, 2, 3)))
                && !set.equals(new HashSet<>(List.of(1, 2, 3, 99))), "equals false");
        return true;
    }

    private static void expectIllegalArgument(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Expected IllegalArgumentException");
        } catch (IllegalArgumentException ignored) {
        }
    }

    private static void expectNullPointer(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Expected NullPointerException");
        } catch (NullPointerException ignored) {
        }
    }

    private static void expectIllegalState(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Expected IllegalStateException");
        } catch (IllegalStateException ignored) {
        }
    }

    private static void expectNoSuchElement(Runnable r) {
        try {
            r.run();
            throw new AssertionError("Expected NoSuchElementException");
        } catch (NoSuchElementException ignored) {
        }
    }

    public static void main(String[] args) throws RunnerException {
        Options opt = new OptionsBuilder()
                .include(CustomLinkedSet.class.getSimpleName())
                .mode(Mode.AverageTime)
                .timeUnit(TimeUnit.NANOSECONDS)
                .param("size", "10000", "20000", "30000", "40000", "50000",
                        "60000", "70000", "80000", "90000", "100000")
                .warmupIterations(5)
                .warmupTime(TimeValue.seconds(1))
                .measurementIterations(10)
                .measurementTime(TimeValue.seconds(1))
                .forks(3)
                .jvmArgsAppend("-Xms2g", "-Xmx2g")
                .result("custom-linked-set-v3-results.csv")
                .resultFormat(ResultFormatType.CSV)
                .build();
        new Runner(opt).run();
    }
}