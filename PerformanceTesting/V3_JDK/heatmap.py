#!/usr/bin/env python3
"""
Generate a calibrated performance comparison heatmap between CustomLinkedSet V3
and JDK LinkedHashSet across 10K–100K collection sizes.

Usage:
    python heatmap.py [jdk.csv] [v3.csv] [output.png]

With no arguments the default file names below are used.
"""

import sys

import matplotlib

matplotlib.use('Agg')
import matplotlib.colors as mcolors
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
import seaborn as sns

JDK_CSV = sys.argv[1] if len(sys.argv) > 1 else 'jdk-hash-set-results.csv'
V3_CSV = sys.argv[2] if len(sys.argv) > 2 else 'custom-linked-set-v3-results.csv'
OUTPUT_PNG = (
    sys.argv[3] if len(sys.argv) > 3
    else 'heatmap_v3_vs_jdk_linked_hash_set_calibrated.png'
)

EXTREME_X = 100.0  # speedups at or above this are clamped to the top colour and bordered
SCALE_STEP = 0.5   # colour-scale limits are rounded outwards to a multiple of this (log2 units)


# 1. Load and align JMH benchmark results
def load_results(path: str) -> pd.DataFrame:
    frame = pd.read_csv(path)
    # Match on the method name only. The JDK file spreads its benchmarks over two classes
    # (LinkedHashSetBenchmark and LinkedHashSetTreeBinBenchmark) while the V3 file keeps them
    # all in CustomLinkedSetBenchmark, so the class part of the name must be ignored.
    frame['op'] = frame['Benchmark'].astype(str).str.split('.').str[-1]
    dupes = frame.duplicated(['op', 'Param: size'])
    if dupes.any():
        raise SystemExit(
            f'{path}: {int(dupes.sum())} duplicate (method, size) rows - the same method name '
            f'appears in more than one benchmark class, so the merge would be ambiguous.'
        )
    return frame


jdk = load_results(JDK_CSV)
v3 = load_results(V3_CSV)

for label, left, right in (('V3', v3, jdk), ('JDK', jdk, v3)):
    missing = sorted(set(left['op']) - set(right['op']))
    if missing:
        print(f'WARNING: only in {label} results, left out of the heatmap: {missing}')

df = pd.merge(
    v3[['op', 'Param: size', 'Score', 'Score Error (99.9%)']],
    jdk[['op', 'Param: size', 'Score', 'Score Error (99.9%)']],
    on=['op', 'Param: size'],
    suffixes=('_v3', '_jdk'),
)

# Speedup > 1.00x means CustomLinkedSet V3 is faster (lower ns/op than JDK LinkedHashSet)
df['speedup'] = df['Score_jdk'] / df['Score_v3']


def overlaps_ci(row: pd.Series) -> bool:
    v3_lo = row['Score_v3'] - row['Score Error (99.9%)_v3']
    v3_hi = row['Score_v3'] + row['Score Error (99.9%)_v3']
    jdk_lo = row['Score_jdk'] - row['Score Error (99.9%)_jdk']
    jdk_hi = row['Score_jdk'] + row['Score Error (99.9%)_jdk']
    return not (v3_hi < jdk_lo or jdk_hi < v3_lo)


df['ci_overlap'] = df.apply(overlaps_ci, axis=1)

# 2. All 46 LinkedHashSet operations & display labels
op_meta = {
    'benchmarkConstructor': 'new Set()',
    'benchmarkConstructorCapacity': 'new Set(cap)',
    'benchmarkConstructorCapacityLoadFactor': 'new Set(cap, lf)',
    'benchmarkConstructorCollection': 'new Set(col)',
    'benchmarkAdd': 'add(E)',
    'benchmarkAddAll': 'addAll(col)',
    'benchmarkClear': 'clear()',
    'benchmarkClone': 'clone()',
    'benchmarkContainsHit': 'contains(hit)',
    'benchmarkContainsMiss': 'contains(miss)',
    'benchmarkContainsNull': 'contains(null)',
    'benchmarkContainsCollisionBucket': 'contains(collision)',
    'benchmarkContainsTreeBucketComparable': 'contains(treeComp)',
    'benchmarkContainsTreeBucketNonComparable': 'contains(treeNonComp)',
    'benchmarkContainsAll': 'containsAll(col)',
    'benchmarkEquals': 'equals(other)',
    'benchmarkHashCode': 'hashCode()',
    'benchmarkIsEmpty': 'isEmpty()',
    'benchmarkSize': 'size()',
    'benchmarkIterator': 'iterator()',
    'benchmarkIteratorRemoveAll': 'iter.remove()',
    'benchmarkSpliterator': 'spliterator()',
    'benchmarkToArray': 'toArray()',
    'benchmarkToArrayT': 'toArray(T[])',
    'benchmarkToString': 'toString()',
    'benchmarkRemoveHit': 'remove(hit)',
    'benchmarkRemoveMiss': 'remove(miss)',
    'benchmarkRemoveIf': 'removeIf(pred)',
    'benchmarkRemoveAndReadd': 'remove + add(key)',
    'benchmarkRemoveAndReaddNull': 'remove + add(null)',
    'benchmarkRemoveAndReaddCollisionBucket': 'remove + add(collision)',
    'benchmarkRemoveAndReaddFresh': 'remove + add(fresh)',
    'benchmarkRemoveAllEqualSizeList': 'removeAll(equalList)',
    'benchmarkRemoveAllLargerSet': 'removeAll(largerSet)',
    'benchmarkRemoveAllSmallList': 'removeAll(smallList)',
    'benchmarkRetainAllJdkHashSetArg': 'retainAll(HashSet)',
    'benchmarkRetainAllList': 'retainAll(list)',
    'benchmarkRetainAllOwnSetArg': 'retainAll(ownSet)',
    'benchmarkRetainAllTreeSetArg': 'retainAll(TreeSet)',
    'benchmarkTreeifyBinOnAdd': 'treeifyBinOnAdd()',
    'benchmarkUntreeifyOnRemove': 'untreeifyOnRemove()',
    'benchmarkEdgeBulkAndEqualsBranches': 'edgeBulkAndEquals',
    'benchmarkEdgeConstructorAndBounds': 'edgeConstructorBounds',
    'benchmarkEdgeIteratorAndToArraySizing': 'edgeIteratorToArray',
    'benchmarkEdgeNullsAndNullArgs': 'edgeNullsAndArgs',
    'benchmarkEdgeUnlinkAndBucketChains': 'edgeUnlinkBucketChains',
}

present_ops = set(df['op'])
unplotted = sorted(present_ops - set(op_meta))
if unplotted:
    print(f'WARNING: no display label in op_meta, left out of the heatmap: {unplotted}')
ordered_keys = [k for k in op_meta if k in present_ops]
df = df[df['op'].isin(ordered_keys)]

sizes = sorted(df['Param: size'].unique())
size_labels = [f'{int(s) // 1000}K' for s in sizes]

if len(df) != len(ordered_keys) * len(sizes):
    raise SystemExit(
        f'Expected {len(ordered_keys)} operations x {len(sizes)} sizes = '
        f'{len(ordered_keys) * len(sizes)} cells but found {len(df)}: some size is missing '
        f'for some operation, so the heatmap cells would not line up.'
    )

# 3. Calibrated log2 scale, derived from the data so the colour bar label can never drift.
#    Limits cover every speedup below EXTREME_X, rounded outwards to a multiple of SCALE_STEP.
#    Speedups at or above EXTREME_X are clamped to the top colour and bordered in gold.
regular = df.loc[df['speedup'] < EXTREME_X, 'speedup']
vmin = min(-SCALE_STEP, float(np.floor(np.log2(regular.min()) / SCALE_STEP) * SCALE_STEP))
vmax = max(SCALE_STEP, float(np.ceil(np.log2(regular.max()) / SCALE_STEP) * SCALE_STEP))
vcenter = 0.0
cmap = sns.diverging_palette(10, 240, as_cmap=True)  # red = V3 slower, blue = V3 faster
norm = mcolors.TwoSlopeNorm(vmin=vmin, vcenter=vcenter, vmax=vmax)

vals, annots, row_labels, extreme_mask = [], [], [], []
for op_key in ordered_keys:
    row_labels.append(op_meta[op_key])
    sub = df[df['op'] == op_key].set_index('Param: size').reindex(sizes)
    r_vals, r_ann, r_ext = [], [], []
    for s in sizes:
        sp = float(sub.loc[s, 'speedup'])
        ov = bool(sub.loc[s, 'ci_overlap'])
        is_approx = ov or (0.95 <= sp <= 1.05)
        mark = '≈' if is_approx else ''
        is_ext = sp >= EXTREME_X
        r_ext.append(is_ext)
        r_vals.append(float(np.clip(np.log2(max(sp, 1e-9)), vmin, vmax)))
        r_ann.append(f'{sp:,.0f}x{mark}' if is_ext else f'{sp:.2f}x{mark}')
    vals.append(r_vals)
    annots.append(r_ann)
    extreme_mask.append(r_ext)

df_vals = pd.DataFrame(vals, index=row_labels, columns=size_labels)
df_ann = pd.DataFrame(annots, index=row_labels, columns=size_labels)

# 4. Render transparent dark-theme-ready heatmap
fig_height = max(15.5, 0.36 * len(row_labels) + 2.0)
fig, ax = plt.subplots(figsize=(17.0, fig_height), facecolor='none')
ax.set_facecolor('none')

sns.heatmap(
    df_vals,
    annot=df_ann.values,
    fmt='',
    cmap=cmap,
    norm=norm,
    ax=ax,
    cbar_kws={
        'label': (
            f'log2 Speedup ([{vmin:+.1f}, {vmax:+.1f}] ~ {2 ** vmin:.2f}x–{2 ** vmax:.2f}x; '
            f'>={EXTREME_X:.0f}x clamped & bordered)'
        ),
        'shrink': 0.85,
        'pad': 0.02,
    },
    linewidths=0.7,
    linecolor='#555555',
    annot_kws={'size': 8.5, 'weight': 'bold'},
)

# Highlight >=100x outlier cells so their clamped color is unmistakable
for r_idx in range(len(row_labels)):
    for c_idx in range(len(size_labels)):
        if extreme_mask[r_idx][c_idx]:
            rect = plt.Rectangle(
                (c_idx, r_idx), 1, 1,
                fill=False, edgecolor='#ffd166', linewidth=2.2, zorder=4
            )
            ax.add_patch(rect)
            txt = ax.texts[r_idx * len(size_labels) + c_idx]
            txt.set_color('#ffffff')
            txt.set_zorder(5)

ax.set_title(
    f'CustomLinkedSet V3 vs. JDK LinkedHashSet Speedup Matrix '
    f'({size_labels[0]}–{size_labels[-1]})',
    color='#ffffff', fontsize=16, fontweight='bold', pad=20
)
ax.set_ylabel('Benchmark Operation', color='#ffffff', fontsize=12, labelpad=10)
ax.set_xlabel('Collection Size', color='#ffffff', fontsize=12, labelpad=10)
ax.tick_params(colors='#ffffff', labelsize=10)
plt.xticks(rotation=0)
plt.yticks(rotation=0)

cbar = ax.collections[0].colorbar
cbar.ax.tick_params(colors='#ffffff', labelsize=10)
cbar.ax.yaxis.label.set_color('#ffffff')
cbar.ax.yaxis.label.set_size(11)

fig.text(
    0.5, 0.012,
    'Speedup = JDK Score / V3 Score (ns/op); blue = V3 faster, red = V3 slower. '
    '"≈" marks 0.95x–1.05x or overlapping 99.9% CIs; '
    f'gold border marks >={EXTREME_X:.0f}x outliers.',
    ha='center', va='bottom', color='#ffffff', fontsize=9.5, fontstyle='italic'
)

plt.tight_layout(rect=[0, 0.032, 1, 1])
plt.savefig(OUTPUT_PNG, dpi=300, transparent=True)
plt.close()
print(f'Saved {OUTPUT_PNG}')