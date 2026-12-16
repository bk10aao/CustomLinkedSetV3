#!/usr/bin/env python3
"""
Generate a geometric mean relative performance comparison chart between
CustomLinkedSet V3 and JDK LinkedHashSet
(excluding removeAll, retainAll and constructors).
Compatible with long-form and wide-format JMH CSV performance reports.
Uncapped version with independent axis limits.
"""

import io
import matplotlib

matplotlib.use('Agg')
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from scipy.stats import gmean

V3_CSV = 'custom-linked-set-v3-results.csv'
JDK_CSV = 'jdk-hash-set-results.csv'
OUTPUT_PNG = 'geometric_v3_vs_jdk.png'

EXCLUDED_OPS = {
    'benchmarkConstructor',
    'benchmarkConstructorCapacity',
    'benchmarkConstructorCapacityLoadFactor',
    'benchmarkConstructorCollection',
    'benchmarkRemoveAllEqualSizeList',
    'benchmarkRemoveAllLargerSet',
    'benchmarkRemoveAllSmallList',
    'benchmarkRetainAllJdkHashSetArg',
    'benchmarkRetainAllList',
    'benchmarkRetainAllOwnSetArg',
    'benchmarkRetainAllTreeSetArg',
}


def load_jmh_wide_matrix(filepath: str) -> pd.DataFrame:
    """Load wide- or long-format JMH CSV and pivot to Size-indexed benchmark scores."""
    with open(filepath, 'r', encoding='utf-8') as f:
        lines = [line.strip() for line in f if line.strip()]
    sample_line = lines[1] if len(lines) > 1 else lines[0]
    sep = ';' if ';' in sample_line else ','
    df = pd.read_csv(io.StringIO('\n'.join(lines)), sep=sep)
    df.columns = [c.strip() for c in df.columns]

    if {'Benchmark', 'Param: size', 'Score'}.issubset(df.columns):
        work = df[['Benchmark', 'Param: size', 'Score']].copy()
        work['Size'] = pd.to_numeric(work['Param: size'], errors='coerce')
        work['Score'] = pd.to_numeric(work['Score'], errors='coerce')
        work['op'] = work['Benchmark'].astype(str).str.split('.').str[-1]
        work = work.dropna(subset=['Size', 'Score'])
        pivoted = work.pivot_table(
            index='Size',
            columns='op',
            values='Score',
            aggfunc='first',
        )
        pivoted.columns.name = None
        return pivoted

    size_col = next((c for c in df.columns if c.lower() == 'size'), 'Size')
    df[size_col] = pd.to_numeric(df[size_col], errors='coerce')
    df = df.dropna(subset=[size_col]).set_index(size_col)
    df.rename(
        columns={c: c.strip().split('.')[-1] for c in df.columns},
        inplace=True,
    )
    return df


v3_pivot = load_jmh_wide_matrix(V3_CSV)
jdk_pivot = load_jmh_wide_matrix(JDK_CSV)

common_sizes = sorted(set(v3_pivot.index).intersection(set(jdk_pivot.index)))
v3_pivot = v3_pivot.loc[common_sizes]
jdk_pivot = jdk_pivot.loc[common_sizes]

benchmarks = [
    b for b in v3_pivot.columns
    if b in jdk_pivot.columns and b not in EXCLUDED_OPS
]

v3_fixed = v3_pivot[benchmarks].apply(pd.to_numeric, errors='coerce')
jdk_fixed = jdk_pivot[benchmarks].apply(pd.to_numeric, errors='coerce')

# Fail loudly instead of silently replacing a missing or zero score with 1 ns, which
# would give a wrong ratio with no warning.
invalid = v3_fixed.isna() | jdk_fixed.isna() | (v3_fixed <= 0) | (jdk_fixed <= 0)
if invalid.any().any():
    raise ValueError(
        'Missing, zero or negative scores for: '
        + ', '.join(sorted(invalid.columns[invalid.any()]))
    )

ratios = []
labels = []
colors = []

v3_win_color = '#4DA6FF'   # Blue  → V3 faster
jdk_win_color = '#FF4D4D'  # Red   → JDK faster

for b in benchmarks:
    v3_vals = v3_fixed[b].dropna()
    jdk_vals = jdk_fixed[b].dropna()
    if v3_vals.empty or jdk_vals.empty:
        continue

    # JDK time / V3 time → >1 means V3 is faster
    per_size_ratios = jdk_vals / v3_vals
    g_ratio = float(gmean(per_size_ratios))

    if g_ratio >= 1.0:
        ratios.append(g_ratio - 1.0)
        colors.append(v3_win_color)
    else:
        speedup = 1.0 / g_ratio
        ratios.append(-(speedup - 1.0))
        colors.append(jdk_win_color)

    clean_label = (
        b.replace('benchmark', '', 1)
         .replace('(K,V)', '')
         .replace('(K)', '')
         .replace('(V)', '')
         .replace('(Object o)', '')
         .replace('(Object)', '')
         .replace('(Collection)', '')
         .replace('(int,float)', '')
         .replace('(int)', '')
         .replace('(T[])', '')
         .replace('()', '')
    )
    labels.append(clean_label)

if not ratios:
    raise ValueError('No common benchmarks with valid data found.')

sorted_indices = np.argsort(ratios)
sorted_ratios = [ratios[idx] for idx in sorted_indices]
sorted_labels = [labels[idx] for idx in sorted_indices]
sorted_colors = [colors[idx] for idx in sorted_indices]

# Geometric-mean JDK/V3 ratio of the excluded operations, summarised in a footnote so the
# chart does not hide their best and worst results.
excluded_gmeans = {}
for op in EXCLUDED_OPS:
    if op in v3_pivot.columns and op in jdk_pivot.columns:
        per_size = (jdk_pivot[op] / v3_pivot[op]).dropna()
        per_size = per_size[np.isfinite(per_size) & (per_size > 0)]
        if not per_size.empty:
            excluded_gmeans[op] = float(gmean(per_size))


def fmt_factor(x: float) -> str:
    return f'{x:,.0f}x' if x >= 100 else f'{x:.2f}x'


excluded_note = ''
if excluded_gmeans:
    best_op = max(excluded_gmeans, key=excluded_gmeans.get)
    worst_op = min(excluded_gmeans, key=excluded_gmeans.get)
    note_parts = []
    if excluded_gmeans[best_op] > 1.0:
        note_parts.append(
            f'V3 faster by up to {fmt_factor(excluded_gmeans[best_op])} '
            f'({best_op.replace("benchmark", "", 1)})'
        )
    if excluded_gmeans[worst_op] < 1.0:
        note_parts.append(
            f'JDK faster by up to {fmt_factor(1.0 / excluded_gmeans[worst_op])} '
            f'({worst_op.replace("benchmark", "", 1)})'
        )
    if note_parts:
        excluded_note = (
            f'Not shown ({len(excluded_gmeans)} excluded operations): '
            + '; '.join(note_parts) + '.'
        )

negative_ratios = [r for r in sorted_ratios if r < 0]
positive_ratios = [r for r in sorted_ratios if r > 0]
max_left_val = abs(min(negative_ratios)) if negative_ratios else 0.25
max_right_val = max(positive_ratios) if positive_ratios else 0.25

left_limit = -(max_left_val * 1.25)
right_limit = max_right_val * 1.25

fig_height = max(6.0, len(sorted_labels) * 0.45)
fig, ax = plt.subplots(figsize=(12, fig_height), facecolor='none')
ax.set_facecolor('none')

ax.barh(
    range(len(sorted_labels)),
    sorted_ratios,
    color=sorted_colors,
    alpha=0.9,
    height=0.65,
)

ax.axvline(x=0, color='#ffffff', linewidth=1.4, zorder=1)
ax.set_xlim(left_limit, right_limit)

left_ticks = np.arange(np.floor(left_limit * 4) / 4.0, 0, 0.25)
right_ticks = np.arange(0.25, right_limit + 0.001, 0.5 if right_limit > 1.5 else 0.25)
ticks = np.concatenate([left_ticks, [0], right_ticks])

tick_labels = []
for t in ticks:
    if abs(t) < 0.01:
        tick_labels.append('Tie')
    else:
        factor = abs(t) + 1.0
        side = 'JDK' if t < 0 else 'V3'
        tick_labels.append(
            f'{factor:.2f}x {side}' if t == ticks[0] or t == ticks[-1] else f'{factor:.2f}x'
        )

ax.set_xticks(ticks)
ax.set_xticklabels(tick_labels, color='#ffffff', fontsize=10)
ax.set_ylim(-0.5, len(sorted_labels) - 0.5)
ax.set_yticks(range(len(sorted_labels)))
ax.set_yticklabels(sorted_labels, color='#ffffff', fontsize=10)

for idx, r in enumerate(sorted_ratios):
    val = abs(r)
    text_str = 'Tie' if val < 0.02 else f'{val + 1.0:.2f}x'

    if r >= 0:
        ax.text(r + 0.02, idx, f'  {text_str}',
                va='center', ha='left', color='#ffffff', fontsize=9, fontweight='bold')
    else:
        ax.text(r - 0.02, idx, f'{text_str}  ',
                va='center', ha='right', color='#ffffff', fontsize=9, fontweight='bold')

ax.set_title(
    'Overall Relative Performance Comparison (CustomLinkedSet V3 vs JDK LinkedHashSet)\n'
    '(Geometric Mean Across All Sizes – removeAll / retainAll / Constructors excluded)',
    fontsize=14, fontweight='bold', pad=15, color='#ffffff'
)

ax.set_xlabel(
    '← JDK Faster  |  Relative Speedup Factor (Uncapped)  |  V3 Faster →',
    fontsize=12, labelpad=10, color='#ffffff'
)

if excluded_note:
    ax.text(
        0.5, -0.075, excluded_note, transform=ax.transAxes,
        ha='center', va='top', color='#ffffff', fontsize=9.5, fontstyle='italic'
    )

ax.grid(False)
ax.tick_params(colors='#ffffff', which='both', length=0)

for spine in ax.spines.values():
    spine.set_edgecolor('#555555')
    spine.set_linewidth(0.8)

plt.tight_layout()
plt.savefig(OUTPUT_PNG, dpi=300, transparent=True, bbox_inches='tight')
plt.close()

print('Generated geometric comparison graph (V3 vs JDK, outliers excluded) successfully!')