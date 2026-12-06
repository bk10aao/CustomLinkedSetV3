#!/usr/bin/env python3
"""
Generate a calibrated performance comparison heatmap between CustomLinkedSet V3
and CustomLinkedSet V1 across 10K–100K collection sizes.
"""

import matplotlib

matplotlib.use('Agg')
import matplotlib.colors as mcolors
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
import seaborn as sns

V1_CSV = 'custom-linked-set-v1-results.csv'
V3_CSV = 'custom-linked-set-v3-results.csv'
OUTPUT_PNG = 'heatmap.png'

# 1. Load and align JMH benchmark results
v1 = pd.read_csv(V1_CSV)
v3 = pd.read_csv(V3_CSV)

v1['op'] = v1['Benchmark'].astype(str).str.split('.').str[-1]
v3['op'] = v3['Benchmark'].astype(str).str.split('.').str[-1]

df = pd.merge(
    v3[['op', 'Param: size', 'Score', 'Score Error (99.9%)']],
    v1[['op', 'Param: size', 'Score', 'Score Error (99.9%)']],
    on=['op', 'Param: size'],
    suffixes=('_v3', '_v1'),
)

# Speedup > 1.00x means CustomLinkedSet V3 is faster (lower ns/op than CustomLinkedSet V1)
df['speedup'] = df['Score_v1'] / df['Score_v3']


def overlaps_ci(row: pd.Series) -> bool:
    v3_lo = row['Score_v3'] - row['Score Error (99.9%)_v3']
    v3_hi = row['Score_v3'] + row['Score Error (99.9%)_v3']
    v1_lo = row['Score_v1'] - row['Score Error (99.9%)_v1']
    v1_hi = row['Score_v1'] + row['Score Error (99.9%)_v1']
    return not (v3_hi < v1_lo or v1_hi < v3_lo)


df['ci_overlap'] = df.apply(overlaps_ci, axis=1)

# 2. CustomLinkedSet operations & display labels (filtering to operations present in both V3 and V1)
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

ordered_keys = [k for k in op_meta if k in set(df['op'])]
sizes = sorted(df['Param: size'].unique())
size_labels = [f'{s // 1000}K' for s in sizes]

# 3. Expanded log2 scale (-2.5 to +2.5 ~ 0.18x to 5.66x)
cmap = sns.diverging_palette(10, 240, as_cmap=True)
vmin, vcenter, vmax = -2.5, 0.0, 2.5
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
        is_ext = sp >= 100.0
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
        'label': 'log2 Speedup ([-2.5, +2.5] ~ 0.18x–5.66x; >=100x clamped & bordered)',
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
    'CustomLinkedSet V3 vs. CustomLinkedSet V1 Speedup Matrix (10K–100K)',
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
    'Speedup = V1 Score / V3 Score (ns/op); log2 scale [-2.5, +2.5] (~0.18x–5.66x). "≈" marks 0.95x–1.05x or overlapping 99.9% CIs; gold border marks >=100x outliers.',
    ha='center', va='bottom', color='#ffffff', fontsize=9.5, fontstyle='italic'
)

plt.tight_layout(rect=[0, 0.032, 1, 1])
plt.savefig(OUTPUT_PNG, dpi=300, transparent=True)
plt.close()
print(f'Saved {OUTPUT_PNG}')