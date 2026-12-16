#!/usr/bin/env python3
"""
Generate a multi-panel grid performance chart comparing V3 and V1 across all
benchmarked operations that both have results for (V1 has none for five operations, so
those are left out). Constructor panels come first. Saves as a high-resolution PNG
with transparent background.
"""

import csv
import os
import sys
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt
import matplotlib.ticker as mticker
from matplotlib.lines import Line2D
import numpy as np
import pandas as pd

BASE_DIR = os.path.dirname(os.path.abspath(__file__))

# ──────────────────────────────────────────────────────────────────────────────
# Configuration
# ──────────────────────────────────────────────────────────────────────────────

SOURCE_CANDIDATES = {
    'V1': [
        os.path.join(BASE_DIR, 'custom-linked-set-v1-results.csv'),
        os.path.join(BASE_DIR, 'custom-set-v1-results.csv'),
    ],
    'V3': [
        os.path.join(BASE_DIR, 'custom-linked-set-v3-results.csv'),
        os.path.join(BASE_DIR, 'custom-linked-set-v3-results_done.csv'),
        os.path.join(BASE_DIR, 'custom-set-v3-results_done.csv'),
        os.path.join(BASE_DIR, 'custom-set-v3-results.csv'),
        os.path.join(BASE_DIR, 'CustomSetV3_performance.csv'),
    ],
}

SERIES_ORDER = ['V3', 'V1']

OUTPUT_FILE = os.path.join(BASE_DIR, 'grid_v3_vs_v1.png')

LABEL_COLOR = 'white'

COLORS = {
    'V3': '#FF5C5C',       # Neon Coral / Red
    'V1': '#2ECFBF',       # Neon Teal
    'grid': '#252525',
}

DPI = 300

# If one series averages more than this many times the other in a panel, that panel uses a log
# y-axis so the smaller series does not flatten onto zero.
LOG_SCALE_RATIO = 20

OP_LABELS = {
    'benchmarkConstructor': 'new Set()',
    'benchmarkConstructorCapacity': 'new Set(capacity)',
    'benchmarkConstructorCapacityLoadFactor': 'new Set(capacity, loadFactor)',
    'benchmarkConstructorCollection': 'new Set(collection)',
    'benchmarkAdd': 'add(element)',
    'benchmarkAddAll': 'addAll(collection)',
    'benchmarkClear': 'clear()',
    'benchmarkClone': 'clone()',
    'benchmarkContainsHit': 'contains(hit)',
    'benchmarkContainsMiss': 'contains(miss)',
    'benchmarkContainsNull': 'contains(null)',
    'benchmarkContainsCollisionBucket': 'contains(collisionBucket)',
    'benchmarkContainsTreeBucketComparable': 'contains(treeBucketComparable)',
    'benchmarkContainsTreeBucketNonComparable': 'contains(treeBucketNonComparable)',
    'benchmarkContainsTreeBin': 'contains(treeBin)',
    'benchmarkContainsAll': 'containsAll(collection)',
    'benchmarkDeserialize': 'deserialize()',
    'benchmarkEquals': 'equals(other)',
    'benchmarkHashCode': 'hashCode()',
    'benchmarkIsEmpty': 'isEmpty()',
    'benchmarkIterator': 'iterator()',
    'benchmarkIteratorRemoveAll': 'iterator.remove()',
    'benchmarkRemoveHit': 'remove(hit)',
    'benchmarkRemoveMiss': 'remove(miss)',
    'benchmarkRemoveAndReadd': 'removeAndReadd(key)',
    'benchmarkRemoveAndReaddNull': 'removeAndReadd(null)',
    'benchmarkRemoveAndReaddFresh': 'removeAndReadd(fresh)',
    'benchmarkRemoveAndReaddCollisionBucket': 'removeAndReadd(collisionBucket)',
    'benchmarkRemoveAndReaddTreeBin': 'removeAndReadd(treeBin)',
    'benchmarkRemoveAllEqualSizeList': 'removeAll(equalSizeList)',
    'benchmarkRemoveAllLargerSet': 'removeAll(largerSet)',
    'benchmarkRemoveAllSmallList': 'removeAll(smallList)',
    'benchmarkRemoveIf': 'removeIf(predicate)',
    'benchmarkRetainAllJdkHashSetArg': 'retainAll(jdkHashSetArgument)',
    'benchmarkRetainAllList': 'retainAll(list)',
    'benchmarkRetainAllOwnSetArg': 'retainAll(ownSetArgument)',
    'benchmarkRetainAllTreeSetArg': 'retainAll(treeSetArgument)',
    'benchmarkTreeifyBinOnAdd': 'add(treeifyBin)',
    'benchmarkUntreeifyOnRemove': 'remove(untreeify)',
    'benchmarkEdgeBulkAndEqualsBranches': 'edge(bulkAndEqualsBranches)',
    'benchmarkEdgeConstructorAndBounds': 'edge(constructorAndBounds)',
    'benchmarkEdgeIteratorAndToArraySizing': 'edge(iteratorAndToArraySizing)',
    'benchmarkEdgeNullsAndNullArgs': 'edge(nullsAndNullArguments)',
    'benchmarkEdgeUnlinkAndBucketChains': 'edge(unlinkAndBucketChains)',
    'benchmarkSerialize': 'serialize()',
    'benchmarkSize': 'size()',
    'benchmarkSpliterator': 'spliterator()',
    'benchmarkToArray': 'toArray()',
    'benchmarkToArrayT': 'toArray(typedArray)',
    'benchmarkToString': 'toString()',
}

LEGACY_COL_TO_OP = {
    'add(E)': 'benchmarkAdd',
    'addAll(Collection)': 'benchmarkAddAll',
    'clear()': 'benchmarkClear',
    'clone()': 'benchmarkClone',
    'constructor()': 'benchmarkConstructor',
    'constructor(Collection)': 'benchmarkConstructorCollection',
    'constructor(int)': 'benchmarkConstructorCapacity',
    'constructor(int, double)': 'benchmarkConstructorCapacityLoadFactor',
    'contains(Object)': 'benchmarkContainsHit',
    'containsAll(Collection)': 'benchmarkContainsAll',
    'equals(Object)': 'benchmarkEquals',
    'hashCode()': 'benchmarkHashCode',
    'isEmpty()': 'benchmarkIsEmpty',
    'iterator()': 'benchmarkIterator',
    'remove(Object)': 'benchmarkRemoveHit',
    'removeAll(Collection)': 'benchmarkRemoveAllEqualSizeList',
    'retainAll(Collection)': 'benchmarkRetainAllList',
    'size()': 'benchmarkSize',
    'spliterator()': 'benchmarkSpliterator',
    'toArray()': 'benchmarkToArray',
    'toArray(T[])': 'benchmarkToArrayT',
    'toString()': 'benchmarkToString',
}


# ──────────────────────────────────────────────────────────────────────────────
# Data Loading
# ──────────────────────────────────────────────────────────────────────────────

def resolve_source_file(series_name):
    """Return the first existing candidate CSV path for a series, or None."""
    for path in SOURCE_CANDIDATES.get(series_name, []):
        if os.path.exists(path):
            return path
    return None


def load_benchmark_file(filepath):
    """
    Load either a JMH CSV (Benchmark, Param: size, Score) or a semicolon CSV
    (Size, <op_col>) and return dict: {size: {op_key: mean_time_value}}.
    """
    with open(filepath, 'r', encoding='utf-8') as f:
        first_line = f.readline()

    if 'Benchmark' in first_line and 'Score' in first_line:
        df = pd.read_csv(filepath)
        df['op'] = df['Benchmark'].astype(str).str.split('.').str[-1]
        size_col = 'Param: size' if 'Param: size' in df.columns else next(
            (c for c in df.columns if c.lower().endswith('size')), None
        )
        if size_col is None:
            raise ValueError(f"Could not find size column in JMH CSV: {filepath}")

        clean = pd.DataFrame({
            'op': df['op'],
            'size': pd.to_numeric(df[size_col], errors='coerce'),
            'score': pd.to_numeric(df['Score'], errors='coerce'),
        }).dropna(subset=['size', 'score'])
        clean['size'] = clean['size'].astype(int)

        grouped = clean.groupby(['op', 'size'], as_index=False)['score'].mean()
        data = {}
        for _, row in grouped.iterrows():
            s = int(row['size'])
            data.setdefault(s, {})[row['op']] = float(row['score'])
        return data

    data = {}
    with open(filepath, 'r', encoding='utf-8') as f:
        reader = csv.DictReader(f, delimiter=';')
        for row in reader:
            raw_size = (row.get('Size') or '').strip()
            if not raw_size:
                continue
            size = int(float(raw_size))
            parsed = {}
            for k, v in row.items():
                if not k or k == 'Size':
                    continue
                val = (v or '').strip()
                op_key = LEGACY_COL_TO_OP.get(k, k)
                parsed[op_key] = float(val) if val else np.nan
            data[size] = parsed
    return data


def format_y_axis(value, pos):
    """Format y-axis labels compactly (2.5k, 1.25M, 3.5G) without losing any digits."""
    if value == 0:
        return '0'
    for divisor, suffix in ((1e9, 'G'), (1e6, 'M'), (1e3, 'k')):
        if abs(value) >= divisor:
            return f'{value / divisor:,.10g}{suffix}'
    return f'{value:,.10g}'


def format_x_tick(size):
    """Format x-axis size ticks cleanly."""
    if size >= 1000 and size % 1000 == 0:
        return f'{size // 1000}K'
    return f'{size:,}'


# ──────────────────────────────────────────────────────────────────────────────
# Main Grid Generation
# ──────────────────────────────────────────────────────────────────────────────

def main():
    datasets = {}
    canonical_sizes = set()
    discovered_ops = set()

    for name in SERIES_ORDER:
        path = resolve_source_file(name)
        if path is None:
            print(f"Warning: No data file found for {name}. Skipping {name}.")
            continue
        print(f"Loading {name} from {path}...")
        data = load_benchmark_file(path)
        datasets[name] = data
        canonical_sizes.update(data.keys())
        for size_ops in data.values():
            discovered_ops.update(size_ops.keys())

    if not datasets:
        print("Error: No performance datasets found in the directory.")
        sys.exit(1)

    canonical_sizes = sorted(canonical_sizes)
    print(f"Unified sizes for x-axis: {canonical_sizes}")

    ordered_op_keys = [k for k in OP_LABELS.keys() if k in discovered_ops]
    for extra_op in sorted(discovered_ops):
        if extra_op not in OP_LABELS:
            ordered_op_keys.append(extra_op)

    # Only compare operations that every data file has results for. V1 has none for
    # contains(treeBucketComparable), contains(treeBucketNonComparable),
    # edge(constructorAndBounds), add(treeifyBin) and remove(untreeify).
    comparable = [
        k for k in ordered_op_keys
        if all(
            any(np.isfinite(ops.get(k, np.nan)) for ops in data.values())
            for data in datasets.values()
        )
    ]
    left_out = [OP_LABELS.get(k, k) for k in ordered_op_keys if k not in comparable]
    if left_out:
        print(f"Note: left out because not every data file has them: {', '.join(left_out)}")
    ordered_op_keys = comparable

    # Constructor panels always come first (in the order listed in OP_LABELS), then the rest.
    constructor_keys = [k for k in ordered_op_keys if k.startswith('benchmarkConstructor')]
    other_keys = [k for k in ordered_op_keys if not k.startswith('benchmarkConstructor')]
    ordered_op_keys = constructor_keys + other_keys

    n_ops = len(ordered_op_keys)
    ncols = 4
    nrows = (n_ops + ncols - 1) // ncols
    row_height = max(3.8, 22 / max(nrows, 1))

    fig, axes = plt.subplots(
        nrows=nrows,
        ncols=ncols,
        figsize=(18, nrows * row_height),
        dpi=DPI,
        facecolor='none',
    )
    fig.patch.set_alpha(0)
    axes_flat = np.atleast_1d(axes).flatten()

    x_positions = list(range(len(canonical_sizes)))
    legend_elements = [
        Line2D(
            [0],
            [0],
            marker='o',
            color='none',
            markerfacecolor=COLORS[name],
            markeredgecolor=COLORS[name],
            markeredgewidth=1.5,
            markersize=8,
            label=name,
            linestyle='none',
        )
        for name in SERIES_ORDER
        if name in datasets
    ]

    for idx, op_key in enumerate(ordered_op_keys):
        ax = axes_flat[idx]
        ax.set_facecolor('none')
        title_label = OP_LABELS.get(op_key, op_key)
        series_means, series_maxes = [], []

        for name in SERIES_ORDER:
            if name not in datasets:
                continue
            data = datasets[name]
            values = [
                data[s].get(op_key, np.nan) if s in data else np.nan
                for s in canonical_sizes
            ]
            finite_values = np.array(values, dtype=float)
            if np.isfinite(finite_values).any():
                series_means.append(float(np.nanmean(finite_values)))
                series_maxes.append(float(np.nanmax(finite_values)))
            color = COLORS[name]
            ax.plot(x_positions, values, color=color, linewidth=1.2, zorder=2)
            ax.scatter(
                x_positions,
                values,
                color=color,
                s=20,
                marker='o',
                edgecolors=color,
                linewidths=1.0,
                zorder=3,
            )

        # Start the y-axis at zero so small differences are not blown up; use a log axis when
        # one series is far above the other (zero is not possible on a log axis).
        use_log = (
            len(series_means) > 1
            and min(series_means) > 0
            and max(series_means) / min(series_means) > LOG_SCALE_RATIO
        )
        if use_log:
            ax.set_yscale('log')
        elif series_maxes:
            ax.set_ylim(0, max(series_maxes) * 1.08)  # 8% headroom so top markers are not clipped

        ax.grid(True, color=COLORS['grid'], linewidth=0.6, linestyle='-', zorder=0)
        ax.set_axisbelow(True)

        ax.set_xticks(x_positions)
        ax.set_xticklabels(
            [format_x_tick(s) for s in canonical_sizes],
            color=LABEL_COLOR,
            fontsize=8,
            rotation=25,
            ha='right',
        )
        if idx + ncols >= n_ops:  # lowest panel in its column
            ax.set_xlabel('Size', color=LABEL_COLOR, fontsize=9, labelpad=6)

        if idx % ncols == 0:
            ax.set_ylabel('Time (ns/op)', color=LABEL_COLOR, fontsize=9, labelpad=6)

        ax.tick_params(axis='x', colors=LABEL_COLOR, labelcolor=LABEL_COLOR, length=0, pad=4)
        ax.set_xlim(-0.4, len(canonical_sizes) - 0.6)

        ax.yaxis.set_major_formatter(mticker.FuncFormatter(format_y_axis))
        ax.tick_params(
            axis='y', which='both', colors=LABEL_COLOR, labelcolor=LABEL_COLOR, length=0, pad=4
        )
        for label in ax.get_yticklabels():
            label.set_color(LABEL_COLOR)
            label.set_fontsize(8)

        for spine in ax.spines.values():
            spine.set_visible(False)

        ax.set_title(
            title_label + (' (log scale)' if use_log else ''),
            color=LABEL_COLOR, fontsize=11, fontweight='bold', pad=6,
        )

    for idx in range(n_ops, len(axes_flat)):
        fig.delaxes(axes_flat[idx])

    fig.suptitle(
        'CustomSet Performance Comparison Grid (V3 vs V1)',
        color=LABEL_COLOR,
        fontsize=16,
        fontweight='bold',
        y=0.98,
    )

    leg = fig.legend(
        handles=legend_elements,
        loc='upper center',
        bbox_to_anchor=(0.5, 0.95),
        ncol=len(legend_elements),
        frameon=False,
        fontsize=12,
        handlelength=1.5,
        handletextpad=0.6,
        columnspacing=3.0,
    )
    for text in leg.get_texts():
        text.set_color(LABEL_COLOR)
        text.set_fontsize(12)

    plt.tight_layout(rect=[0, 0.02, 1, 0.93])
    fig.savefig(
        OUTPUT_FILE,
        dpi=DPI,
        transparent=True,
        bbox_inches='tight',
        facecolor='none',
        edgecolor='none',
    )
    plt.close(fig)
    print(f"\n✓ Grid comparison chart successfully generated and saved to '{OUTPUT_FILE}' ({n_ops} operations across {nrows}x{ncols} grid)!")


if __name__ == '__main__':
    main()