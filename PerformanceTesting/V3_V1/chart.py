#!/usr/bin/env python3
"""
Generate performance benchmark charts as PNG files with transparent background.
Compares V3 and V1 across all benchmarked operations that both have results for.
V1 has no results for five operations, so no chart is made for those.
Supports both JMH CSV exports (Benchmark, Param: size, Score) and legacy
semicolon-separated CSVs (Size, <operation>).
"""

import csv
import os
import zipfile
import matplotlib
import matplotlib.pyplot as plt
import matplotlib.ticker as mticker
from matplotlib.lines import Line2D
import numpy as np
import pandas as pd

matplotlib.use('Agg')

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
        os.path.join(BASE_DIR, 'custom-set-v3-results.csv'),
    ],
}

SERIES_ORDER = ['V1', 'V3']  # V3 is drawn last so it sits on top where the lines overlap

OUTPUT_DIR = os.path.join(BASE_DIR, 'V3_V1')
ZIP_PATH = os.path.join(BASE_DIR, 'V3_V1_charts.zip')

COLORS = {
    'V1': '#2ECFBF',       # Neon Teal
    'V3': '#FF5C5C',       # Neon Coral / Red
    'grid': '#252525',
}

FIGURE_SIZE = (12, 6.5)
DPI = 300

# If one series averages more than this many times another in a chart, that chart uses a log
# y-axis so the smaller series does not flatten onto zero.
LOG_SCALE_RATIO = 20

# Mapping: op_key -> (method(non-abbreviated context/param) title, output filename stem)
OP_META = {
    'benchmarkConstructor': ('new Set()', 'constructor'),
    'benchmarkConstructorCapacity': ('new Set(capacity)', 'constructorCapacity'),
    'benchmarkConstructorCapacityLoadFactor': (
        'new Set(capacity, loadFactor)',
        'constructorCapacityLoadFactor',
    ),
    'benchmarkConstructorCollection': (
        'new Set(collection)',
        'constructorCollection',
    ),
    'benchmarkAdd': ('add(element)', 'add'),
    'benchmarkAddAll': ('addAll(collection)', 'addAll'),
    'benchmarkClear': ('clear()', 'clear'),
    'benchmarkClone': ('clone()', 'clone'),
    'benchmarkContainsHit': ('contains(hit)', 'containsHit'),
    'benchmarkContainsMiss': ('contains(miss)', 'containsMiss'),
    'benchmarkContainsNull': ('contains(null)', 'containsNull'),
    'benchmarkContainsCollisionBucket': ('contains(collisionBucket)', 'containsCollision'),
    'benchmarkContainsTreeBucketComparable': (
        'contains(treeBucketComparable)',
        'containsTreeComp',
    ),
    'benchmarkContainsTreeBucketNonComparable': (
        'contains(treeBucketNonComparable)',
        'containsTreeNonComp',
    ),
    'benchmarkContainsTreeBin': ('contains(treeBin)', 'containsTreeBin'),
    'benchmarkContainsAll': ('containsAll(collection)', 'containsAll'),
    'benchmarkDeserialize': ('deserialize()', 'deserialize'),
    'benchmarkEquals': ('equals(other)', 'equals'),
    'benchmarkHashCode': ('hashCode()', 'hashCode'),
    'benchmarkIsEmpty': ('isEmpty()', 'isEmpty'),
    'benchmarkIteratorRemoveAll': ('iterator.remove()', 'iterRemove'),
    'benchmarkIterator': ('iterator()', 'iterator'),
    'benchmarkRemoveHit': ('remove(hit)', 'removeHit'),
    'benchmarkRemoveMiss': ('remove(miss)', 'removeMiss'),
    'benchmarkRemoveAndReadd': ('removeAndReadd(key)', 'removeAndReadd'),
    'benchmarkRemoveAndReaddNull': ('removeAndReadd(null)', 'removeAndReaddNull'),
    'benchmarkRemoveAndReaddFresh': ('removeAndReadd(fresh)', 'removeAndReaddFresh'),
    'benchmarkRemoveAndReaddCollisionBucket': (
        'removeAndReadd(collisionBucket)',
        'removeAndReaddCollision',
    ),
    'benchmarkRemoveAndReaddTreeBin': (
        'removeAndReadd(treeBin)',
        'removeAndReaddTreeBin',
    ),
    'benchmarkRemoveAllEqualSizeList': (
        'removeAll(equalSizeList)',
        'removeAllEqualList',
    ),
    'benchmarkRemoveAllLargerSet': (
        'removeAll(largerSet)',
        'removeAllLargerSet',
    ),
    'benchmarkRemoveAllSmallList': (
        'removeAll(smallList)',
        'removeAllSmallList',
    ),
    'benchmarkRemoveIf': ('removeIf(predicate)', 'removeIf'),
    'benchmarkRetainAllJdkHashSetArg': (
        'retainAll(jdkHashSetArgument)',
        'retainAllHashSet',
    ),
    'benchmarkRetainAllList': ('retainAll(list)', 'retainAllList'),
    'benchmarkRetainAllOwnSetArg': (
        'retainAll(ownSetArgument)',
        'retainAllOwnSet',
    ),
    'benchmarkRetainAllTreeSetArg': (
        'retainAll(treeSetArgument)',
        'retainAllTreeSet',
    ),
    'benchmarkTreeifyBinOnAdd': ('add(treeifyBin)', 'treeifyBinOnAdd'),
    'benchmarkUntreeifyOnRemove': ('remove(untreeify)', 'untreeifyOnRemove'),
    'benchmarkEdgeBulkAndEqualsBranches': (
        'edge(bulkAndEqualsBranches)',
        'edgeBulkAndEquals',
    ),
    'benchmarkEdgeConstructorAndBounds': (
        'edge(constructorAndBounds)',
        'edgeConstructorBounds',
    ),
    'benchmarkEdgeIteratorAndToArraySizing': (
        'edge(iteratorAndToArraySizing)',
        'edgeIteratorToArray',
    ),
    'benchmarkEdgeNullsAndNullArgs': (
        'edge(nullsAndNullArguments)',
        'edgeNullsAndArgs',
    ),
    'benchmarkEdgeUnlinkAndBucketChains': (
        'edge(unlinkAndBucketChains)',
        'edgeUnlinkBucketChains',
    ),
    'benchmarkSerialize': ('serialize()', 'serialize'),
    'benchmarkSize': ('size()', 'size'),
    'benchmarkSpliterator': ('spliterator()', 'spliterator'),
    'benchmarkToArray': ('toArray()', 'toArray'),
    'benchmarkToArrayT': ('toArray(typedArray)', 'toArrayT'),
    'benchmarkToString': ('toString()', 'toString'),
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
    (Size, <op_col>) into a DataFrame with columns ['op', 'size', 'score'].
    """
    with open(filepath, 'r', encoding='utf-8') as f:
        first_line = f.readline()

    if 'Benchmark' in first_line and 'Score' in first_line:
        df = pd.read_csv(filepath)
        df['op'] = df['Benchmark'].astype(str).str.split('.').str[-1]
        size_col = 'Param: size' if 'Param: size' in df.columns else None
        if size_col is None:
            for col in df.columns:
                if col.lower().endswith('size'):
                    size_col = col
                    break
        if size_col is None:
            raise ValueError(f"Could not find size column in JMH CSV: {filepath}")
        out = pd.DataFrame({
            'op': df['op'],
            'size': pd.to_numeric(df[size_col], errors='coerce'),
            'score': pd.to_numeric(df['Score'], errors='coerce'),
        }).dropna(subset=['size', 'score'])
        out['size'] = out['size'].astype(int)
        return out.groupby(['op', 'size'], as_index=False)['score'].mean()

    rows = []
    with open(filepath, 'r', encoding='utf-8') as f:
        reader = csv.DictReader(f, delimiter=';')
        for row in reader:
            raw_size = (row.get('Size') or '').strip()
            if not raw_size:
                continue
            size = int(float(raw_size))
            for k, v in row.items():
                if not k or k == 'Size':
                    continue
                val = (v or '').strip()
                if not val:
                    continue
                op_key = LEGACY_COL_TO_OP.get(k, k)
                rows.append({'op': op_key, 'size': size, 'score': float(val)})
    return pd.DataFrame(rows)


# ──────────────────────────────────────────────────────────────────────────────
# Chart Generation
# ──────────────────────────────────────────────────────────────────────────────

def format_y_axis(value, pos):
    # 10 significant digits keeps every tick label exact (0.52, 2.25, 27.5, 3,500,000,000)
    return f'{value:,.10g}'


def format_x_tick(size):
    if size >= 1000 and size % 1000 == 0:
        return f'{size // 1000}K'
    return f'{size:,}'


def create_chart(op_key, title_label, active_series, series_frames, canonical_sizes, output_path):
    """Create a single comparison line chart across all available series."""
    fig, ax = plt.subplots(figsize=FIGURE_SIZE, dpi=DPI)
    fig.patch.set_alpha(0)
    ax.set_facecolor('none')

    x_positions = list(range(len(canonical_sizes)))
    legend_elements = []
    series_means = []
    series_maxes = []

    for series_name in active_series:
        sdf = series_frames[series_name]
        op_sub = (
            sdf[sdf['op'] == op_key]
            .set_index('size')['score']
            .reindex(canonical_sizes)
        )
        vals = op_sub.values.astype(float)
        if not np.isfinite(vals).any():
            continue  # this series has no data for this operation: no line, no legend entry
        series_means.append(float(np.nanmean(vals)))
        series_maxes.append(float(np.nanmax(vals)))
        color = COLORS[series_name]

        ax.plot(x_positions, vals, color=color, linewidth=1.8, zorder=2)
        ax.scatter(
            x_positions,
            vals,
            color=color,
            s=40,
            marker='o',
            edgecolors=color,
            linewidths=1.5,
            zorder=3,
        )

        legend_elements.append(
            Line2D(
                [0],
                [0],
                marker='o',
                color='none',
                markerfacecolor=color,
                markeredgecolor=color,
                markeredgewidth=1.5,
                markersize=8,
                label=series_name,
                linestyle='none',
            )
        )

    # Start the y-axis at zero so tiny differences are not blown up; use a log axis when
    # one series is far above the other (zero is not possible on a log axis).
    use_log = (
        len(series_means) > 1
        and min(series_means) > 0
        and max(series_means) / min(series_means) > LOG_SCALE_RATIO
    )
    if use_log:
        ax.set_yscale('log')
    else:
        ax.set_ylim(0, max(series_maxes) * 1.08)  # 8% headroom so top markers are not clipped

    ax.grid(True, color=COLORS['grid'], linewidth=0.8, linestyle='-', zorder=0)
    ax.set_axisbelow(True)

    ax.set_xticks(x_positions)
    ax.set_xticklabels(
        [format_x_tick(s) for s in canonical_sizes],
        color='white',
        fontsize=10,
        rotation=25,
        ha='right',
    )
    ax.tick_params(axis='x', colors='white', length=0, pad=8)
    ax.set_xlim(-0.4, len(canonical_sizes) - 0.6)

    ax.yaxis.set_major_formatter(mticker.FuncFormatter(format_y_axis))
    ax.tick_params(axis='y', which='both', colors='white', length=0, pad=8)
    for tick_label in ax.get_yticklabels():
        tick_label.set_color('white')
        tick_label.set_fontsize(10)

    for spine in ax.spines.values():
        spine.set_visible(False)

    ax.set_xlabel('Size', color='white', fontsize=12, labelpad=12)
    ax.set_ylabel(
        'Time (ns/op, log scale)' if use_log else 'Time (ns/op)',
        color='white', fontsize=11, labelpad=10,
    )

    ax.set_title(
        title_label, color='white', fontsize=15, fontweight='bold', pad=14
    )

    leg = ax.legend(
        handles=legend_elements,
        loc='upper center',
        bbox_to_anchor=(0.5, -0.28),
        ncol=len(legend_elements),
        frameon=False,
        fontsize=12,
        handlelength=1.5,
        handletextpad=0.6,
        columnspacing=2.2,
    )
    for text in leg.get_texts():
        text.set_color('white')
        text.set_fontsize(12)

    plt.tight_layout(rect=[0, 0.22, 1, 1])
    fig.savefig(
        output_path,
        dpi=DPI,
        transparent=True,
        bbox_inches='tight',
        facecolor='none',
        edgecolor='none',
    )
    plt.close(fig)

    if not os.path.exists(output_path) or os.path.getsize(output_path) == 0:
        raise RuntimeError(f"Generated image at {output_path} is missing or 0 bytes.")


# ──────────────────────────────────────────────────────────────────────────────
# Main
# ──────────────────────────────────────────────────────────────────────────────

def main():
    series_frames = {}
    all_sizes = set()
    all_ops = set()
    ops_per_series = []

    for series_name in SERIES_ORDER:
        resolved = resolve_source_file(series_name)
        if resolved is None:
            print(f"Note: No CSV found for {series_name}; skipping this series.")
            continue
        print(f"Loading {series_name} from {resolved}...")
        sdf = load_benchmark_file(resolved)
        series_frames[series_name] = sdf
        all_sizes.update(sdf['size'].unique())
        all_ops.update(sdf['op'].unique())
        ops_per_series.append(set(sdf['op'].unique()))
        print(f"  Loaded {len(sdf)} rows across {sdf['op'].nunique()} operations")

    active_series = [s for s in SERIES_ORDER if s in series_frames]
    if not active_series:
        raise RuntimeError("No benchmark CSV files were found for any series.")

    # Only chart operations that every series has results for. V1 has none for
    # contains(treeBucketComparable), contains(treeBucketNonComparable),
    # edge(constructorAndBounds), add(treeifyBin) and remove(untreeify), so those get no chart.
    common_ops = set.intersection(*ops_per_series)
    skipped = sorted(all_ops - common_ops)
    if skipped:
        print(f"Note: no chart for {len(skipped)} operations that not every CSV has: {', '.join(skipped)}")
    all_ops = common_ops

    canonical_sizes = sorted(all_sizes)
    os.makedirs(OUTPUT_DIR, exist_ok=True)

    combined_meta = dict(OP_META)
    for op_key in sorted(all_ops):
        if op_key not in combined_meta:
            clean_stem = op_key.replace('benchmark', '')
            clean_stem = clean_stem[:1].lower() + clean_stem[1:] if clean_stem else op_key
            combined_meta[op_key] = (clean_stem, clean_stem)

    ctors = sorted(
        [(k, v[0], v[1]) for k, v in combined_meta.items() if k in all_ops and v[1].startswith('constructor')],
        key=lambda x: x[1].lower(),
    )
    methods = sorted(
        [(k, v[0], v[1]) for k, v in combined_meta.items() if k in all_ops and not v[1].startswith('constructor')],
        key=lambda x: x[1].lower(),
    )
    ordered_ops = ctors + methods

    generated_files = []
    for op_key, title_label, fname in ordered_ops:
        out_path = os.path.join(OUTPUT_DIR, f'{fname}.png')
        create_chart(op_key, title_label, active_series, series_frames, canonical_sizes, out_path)
        generated_files.append(out_path)

    with zipfile.ZipFile(ZIP_PATH, 'w', zipfile.ZIP_DEFLATED) as zf:
        for p in generated_files:
            zf.write(p, arcname=os.path.basename(p))

    print(f"Generated {len(generated_files)} charts for {active_series} in {OUTPUT_DIR}/ and archived to {ZIP_PATH}")


if __name__ == '__main__':
    main()