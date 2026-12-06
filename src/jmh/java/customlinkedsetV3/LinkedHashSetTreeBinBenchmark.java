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

import java.util.LinkedHashSet;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 10, time = 1, timeUnit = TimeUnit.SECONDS)
@Fork(value = 3, jvmArgsAppend = {"-Xms2g", "-Xmx2g"})
public class LinkedHashSetTreeBinBenchmark {

    private static final int LOOKUP_BLOCK = 1000;
    private static final int TREE_BUCKET_KEYS = 32;
    private static final int UNTREEIFY_START_KEYS = 12;
    private static final int UNTREEIFY_REMOVE_COUNT = 7; // 12 -> 5 (<= untreeify threshold of 6)

    @Param({"10000", "20000", "30000", "40000", "50000", "60000", "70000", "80000", "90000", "100000"})
    public int size;

    private LinkedHashSet<Integer> baseSet;
    private Integer[] hitKeys;
    private int removeCursor;

    private LinkedHashSet<Collider> treeCollisionSet;
    private Collider[] treeColliders;
    private LinkedHashSet<ComparableCollider> comparableTreeSet;
    private ComparableCollider[] comparableColliders;

    /** Elements sharing one hash code without Comparable. */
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

    /** Fresh copy per invocation for destructive single-element remove/re-add benchmarks. */
    @State(Scope.Thread)
    public static class Fresh {
        @Param({"10000", "20000", "30000", "40000", "50000", "60000", "70000", "80000", "90000", "100000"})
        public int size;

        LinkedHashSet<Integer> base;
        LinkedHashSet<Integer> work;

        @Setup(Level.Trial)
        public void trial() {
            base = new LinkedHashSet<>();
            for (int i = 0; i < size; i++) {
                base.add(i);
            }
        }

        @Setup(Level.Invocation)
        @SuppressWarnings("unchecked")
        public void fresh() {
            work = (LinkedHashSet<Integer>) base.clone();
        }
    }

    /** Fresh treeified collision set per invocation for untreeification benchmarks. */
    @State(Scope.Thread)
    public static class FreshTreeBin {
        @Param({"10000", "20000", "30000", "40000", "50000", "60000", "70000", "80000", "90000", "100000"})
        public int size;

        LinkedHashSet<Collider> work;
        Collider[] keysToRemove;

        @Setup(Level.Trial)
        public void setupKeys() {
            keysToRemove = new Collider[UNTREEIFY_REMOVE_COUNT];
        }

        @Setup(Level.Invocation)
        public void fresh() {
            work = new LinkedHashSet<>(64);
            for (int i = 0; i < UNTREEIFY_START_KEYS; i++) {
                Collider key = new Collider(i);
                work.add(key);
                if (i < UNTREEIFY_REMOVE_COUNT) {
                    keysToRemove[i] = key;
                }
            }
        }
    }

    @Setup(Level.Trial)
    public void setupTrial() {
        Random random = new Random(42);

        baseSet = new LinkedHashSet<>();
        for (int i = 0; i < size; i++) {
            baseSet.add(i);
        }

        hitKeys = new Integer[LOOKUP_BLOCK];
        for (int i = 0; i < LOOKUP_BLOCK; i++) {
            hitKeys[i] = random.nextInt(size);
        }

        treeCollisionSet = new LinkedHashSet<>(64);
        treeColliders = new Collider[TREE_BUCKET_KEYS];
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            treeColliders[i] = new Collider(i);
            treeCollisionSet.add(treeColliders[i]);
        }

        comparableTreeSet = new LinkedHashSet<>(64);
        comparableColliders = new ComparableCollider[TREE_BUCKET_KEYS];
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            comparableColliders[i] = new ComparableCollider(i);
            comparableTreeSet.add(comparableColliders[i]);
        }

        if (baseSet.size() != size
                || treeCollisionSet.size() != TREE_BUCKET_KEYS
                || comparableTreeSet.size() != TREE_BUCKET_KEYS) {
            throw new IllegalStateException("tree bin fixture setup failed");
        }
    }

    @Benchmark
    public int benchmarkTreeifyBinOnAdd() {
        LinkedHashSet<Collider> set = new LinkedHashSet<>(64);
        for (int i = 0; i < TREE_BUCKET_KEYS; i++) {
            set.add(new Collider(i));
        }
        return set.size();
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
    public int benchmarkUntreeifyOnRemove(FreshTreeBin f) {
        for (int i = 0; i < UNTREEIFY_REMOVE_COUNT; i++) {
            f.work.remove(f.keysToRemove[i]);
        }
        return f.work.size();
    }

    @Benchmark
    public boolean benchmarkRemoveAndReaddFresh(Fresh f) {
        Integer key = hitKeys[removeCursor];
        removeCursor = (removeCursor + 1 == LOOKUP_BLOCK) ? 0 : removeCursor + 1;
        boolean removed = f.work.remove(key);
        f.work.add(key);
        return removed;
    }

    public static void main(String[] args) throws RunnerException {
        Options opt = new OptionsBuilder()
                .include(LinkedHashSetTreeBinBenchmark.class.getSimpleName())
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
                .result("linked-hash-set-tree-bin-results.csv")
                .resultFormat(ResultFormatType.CSV)
                .build();
        new Runner(opt).run();
    }
}