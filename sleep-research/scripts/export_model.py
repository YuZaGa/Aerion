"""Export the final LightGBM + Viterbi model to portable JSON and pure-Kotlin source.

The Kotlin class is self-contained (embedding arrays) and mirrors LightGBM numeric
tree traversal exactly: for each node, NaN -> default_left, else value <= threshold
goes left.  It returns Aerion stage codes: 2 Deep, 3 Light, 4 REM, 5 Awake.
"""
import os, sys, json, math, time
from pathlib import Path
import numpy as np
import lightgbm as lgb
import joblib

ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / 'models'


def flatten_tree(root):
    """Return arrays feature, threshold, left, right, default_left, value."""
    features = []; thresholds = []; left = []; right = []; dleft = []; values = []

    def add(node):
        idx = len(features)
        features.append(-1); thresholds.append(0.0); left.append(-1); right.append(-1)
        dleft.append(1); values.append(0.0)
        if 'leaf_value' in node:
            values[idx] = float(node['leaf_value'])
            return idx
        features[idx] = int(node['split_feature'])
        thresholds[idx] = float(node['threshold'])
        dleft[idx] = 1 if bool(node.get('default_left', True)) else 0
        l = add(node['left_child'])
        r = add(node['right_child'])
        left[idx] = l; right[idx] = r
        return idx

    add(root)
    return features, thresholds, left, right, dleft, values


def predict_exported(model_json, X):
    """Reference Python traversal of exported flattened trees; returns probs."""
    feat = model_json['nodes']['feature']; thr = model_json['nodes']['threshold']
    lef = model_json['nodes']['left']; rig = model_json['nodes']['right']
    dl = model_json['nodes']['default_left']; val = model_json['nodes']['value']
    offs = model_json['tree_offsets']; tcls = model_json['tree_classes']
    nclass = model_json['num_class']
    raw = np.zeros((len(X), nclass), dtype=np.float64)
    for i in range(len(X)):
        x = X[i]
        for t in range(len(offs) - 1):
            node = offs[t]
            while feat[node] >= 0:
                v = x[feat[node]]
                if math.isnan(float(v)):
                    go_left = bool(dl[node])
                else:
                    go_left = float(v) <= thr[node]
                node = lef[node] if go_left else rig[node]
            raw[i, tcls[t]] += val[node]
    raw -= raw.max(axis=1, keepdims=True)
    e = np.exp(raw)
    return e / e.sum(axis=1, keepdims=True)


def fmt_float(v):
    v = float(v)
    if not math.isfinite(v):
        return '0.0f'
    s = format(v, '.8g')
    if ('e' in s) or ('E' in s):
        return s + 'f'
    if '.' not in s:
        s += '.0'
    return s + 'f'


def write_kotlin(path, model_json, kotlin_package='app.aerion.sleepmodel'):
    n = model_json['nodes']
    N = len(model_json['feature_names'])
    lines = []
    lines.append(f'package {kotlin_package}')
    lines.append('')
    lines.append('/**')
    lines.append(' * Aerion v1 sleep-stage model: pure-Kotlin GBDT (4-class) + Viterbi decoder.')
    lines.append(' *')
    lines.append(' * Auto-generated from the trained LightGBM model by sleep-research/scripts/export_model.py.')
    lines.append(' * Feature schema: 60-second epochs; see SLEEP_MODEL_REPORT.md / model_meta.json.')
    lines.append(' * Aerion output stage codes: 2 Deep, 3 Light, 4 REM, 5 Awake.')
    lines.append(' * Deterministic, fully offline; no Xiaomi libraries or assets are used.')
    lines.append(' */')
    lines.append(f'object SleepModelV1 {{')
    lines.append(f'    const val NUM_CLASSES = {model_json["num_class"]}')
    lines.append(f'    const val EPOCH_SECONDS = {model_json["epoch_seconds"]}')
    lines.append(f'    val CLASS_NAMES = arrayOf({", ".join(json.dumps(c) for c in model_json["classes"])})')
    lines.append(f'    val AERION_STAGE_CODES = intArrayOf({", ".join(str(c) for c in model_json["classes_aerion_codes"])})')
    lines.append(f'    val FEATURE_NAMES = arrayOf(')
    for i, name in enumerate(model_json['feature_names']):
        comma = ',' if i < N - 1 else ''
        lines.append(f'        {json.dumps(name)}{comma}')
    lines.append('    )')
    lines.append(f'    private const val LAMBDA: Double = {repr(float(model_json["lambda"]))}')
    lines.append('    private val TRANSITION_LOG = arrayOf(')
    for i, row in enumerate(model_json['transition_matrix']):
        vals = ', '.join(repr(float(math.log(max(float(v), 1e-12)))) for v in row)
        comma = ',' if i < len(model_json['transition_matrix']) - 1 else ''
        lines.append(f'        doubleArrayOf({vals}){comma}')
    lines.append('    )')
    lines.append('')
    lines.append(f'    private val TREE_OFFSETS = intArrayOf(')
    offs = model_json['tree_offsets']
    for i in range(0, len(offs), 32):
        lines.append('        ' + ', '.join(str(x) for x in offs[i:i + 32]) + (',' if i + 32 < len(offs) else ''))
    lines.append('    )')
    lines.append(f'    private val TREE_CLASSES = byteArrayOf(')
    tcls = model_json['tree_classes']
    for i in range(0, len(tcls), 64):
        lines.append('        ' + ', '.join(str(x) for x in tcls[i:i + 64]) + (',' if i + 64 < len(tcls) else ''))
    lines.append('    )')

    def emit_array(name, ktype, vals, fmt, chunk=32):
        lines.append(f'    private val {name} = {ktype}(')
        for i in range(0, len(vals), chunk):
            line_vals = ', '.join(fmt(v) for v in vals[i:i + chunk])
            comma = ',' if i + chunk < len(vals) else ''
            lines.append('        ' + line_vals + comma)
        lines.append('    )')

    emit_array('NODE_FEATURE', 'shortArrayOf', n['feature'], lambda v: str(int(v)), chunk=48)
    emit_array('NODE_THRESHOLD', 'floatArrayOf', n['threshold'], fmt_float, chunk=8)
    emit_array('NODE_LEFT', 'intArrayOf', n['left'], lambda v: str(int(v)), chunk=32)
    emit_array('NODE_RIGHT', 'intArrayOf', n['right'], lambda v: str(int(v)), chunk=32)
    emit_array('NODE_DEFAULT_LEFT', 'byteArrayOf', n['default_left'], lambda v: str(int(v)), chunk=64)
    emit_array('NODE_VALUE', 'floatArrayOf', n['value'], fmt_float, chunk=8)

    lines.append('')
    lines.append('    /** Per-epoch GBDT class probabilities (softmax of summed tree raw scores). */')
    lines.append('    fun predictEpochProbabilities(features: FloatArray): FloatArray {')
    lines.append('        val raw = DoubleArray(NUM_CLASSES)')
    lines.append('        for (t in 0 until TREE_OFFSETS.size - 1) {')
    lines.append('            var node = TREE_OFFSETS[t]')
    lines.append('            while (NODE_FEATURE[node].toInt() >= 0) {')
    lines.append('                val f = NODE_FEATURE[node].toInt()')
    lines.append('                val v = features[f]')
    lines.append('                val goLeft = if (v.isNaN()) NODE_DEFAULT_LEFT[node].toInt() != 0 else v <= NODE_THRESHOLD[node]')
    lines.append('                node = if (goLeft) NODE_LEFT[node] else NODE_RIGHT[node]')
    lines.append('            }')
    lines.append('            raw[TREE_CLASSES[t].toInt()] += NODE_VALUE[node].toDouble()')
    lines.append('        }')
    lines.append('        var maxRaw = raw[0]')
    lines.append('        for (c in 1 until NUM_CLASSES) if (raw[c] > maxRaw) maxRaw = raw[c]')
    lines.append('        var sum = 0.0')
    lines.append('        val probs = FloatArray(NUM_CLASSES)')
    lines.append('        for (c in 0 until NUM_CLASSES) {')
    lines.append('            val e = kotlin.math.exp(raw[c] - maxRaw)')
    lines.append('            probs[c] = e.toFloat()')
    lines.append('            sum += e')
    lines.append('        }')
    lines.append('        for (c in 0 until NUM_CLASSES) probs[c] = (probs[c].toDouble() / sum).toFloat()')
    lines.append('        return probs')
    lines.append('    }')
    lines.append('')
    lines.append('    /** Viterbi-decoded class indices (0 Wake, 1 Light, 2 Deep, 3 REM) for one night. */')
    lines.append('    fun decodeNightClasses(epochFeatures: Array<FloatArray>): IntArray {')
    lines.append('        val n = epochFeatures.size')
    lines.append('        if (n == 0) return IntArray(0)')
    lines.append('        val dp = Array(n) { DoubleArray(NUM_CLASSES) }')
    lines.append('        val back = Array(n) { IntArray(NUM_CLASSES) }')
    lines.append('        val p0 = predictEpochProbabilities(epochFeatures[0])')
    lines.append('        for (c in 0 until NUM_CLASSES) {')
    lines.append('            dp[0][c] = kotlin.math.ln(maxOf(p0[c].toDouble(), 1e-12))')
    lines.append('        }')
    lines.append('        for (i in 1 until n) {')
    lines.append('            val p = predictEpochProbabilities(epochFeatures[i])')
    lines.append('            for (c in 0 until NUM_CLASSES) {')
    lines.append('                var best = Double.NEGATIVE_INFINITY')
    lines.append('                var bestPrev = 0')
    lines.append('                for (prev in 0 until NUM_CLASSES) {')
    lines.append('                    val score = dp[i - 1][prev] + LAMBDA * TRANSITION_LOG[prev][c]')
    lines.append('                    if (score > best) { best = score; bestPrev = prev }')
    lines.append('                }')
    lines.append('                dp[i][c] = best + kotlin.math.ln(maxOf(p[c].toDouble(), 1e-12))')
    lines.append('                back[i][c] = bestPrev')
    lines.append('            }')
    lines.append('        }')
    lines.append('        var cur = 0')
    lines.append('        for (c in 1 until NUM_CLASSES) if (dp[n - 1][c] > dp[n - 1][cur]) cur = c')
    lines.append('        val out = IntArray(n)')
    lines.append('        for (i in n - 1 downTo 0) {')
    lines.append('            out[i] = cur')
    lines.append('            cur = back[i][cur]')
    lines.append('        }')
    lines.append('        return out')
    lines.append('    }')
    lines.append('')
    lines.append('    /** Viterbi-decoded Aerion stage codes (2 Deep, 3 Light, 4 REM, 5 Awake). */')
    lines.append('    fun decodeNightAerionStages(epochFeatures: Array<FloatArray>): IntArray {')
    lines.append('        val cls = decodeNightClasses(epochFeatures)')
    lines.append('        val out = IntArray(cls.size)')
    lines.append('        for (i in cls.indices) out[i] = AERION_STAGE_CODES[cls[i]]')
    lines.append('        return out')
    lines.append('    }')
    lines.append('}')
    path.write_text('\n'.join(lines) + '\n', encoding='utf-8')


def main():
    meta = json.load(open(MODELS / 'model_meta.json'))
    model = joblib.load(MODELS / 'final_lgbm.joblib')
    dump = model.booster_.dump_model()
    feature_names = meta['feature_names']
    assert len(feature_names) == int(dump['max_feature_idx']) + 1, 'feature count mismatch'
    nclass = int(dump['num_class'])
    nodes = {'feature': [], 'threshold': [], 'left': [], 'right': [], 'default_left': [], 'value': []}
    tree_offsets = [0]
    tree_classes = []
    for t in dump['tree_info']:
        f, th, le, ri, dl, va = flatten_tree(t['tree_structure'])
        base = len(nodes['feature'])
        nodes['feature'].extend(f)
        nodes['threshold'].extend(th)
        nodes['left'].extend([(x + base) if x >= 0 else -1 for x in le])
        nodes['right'].extend([(x + base) if x >= 0 else -1 for x in ri])
        nodes['default_left'].extend(dl)
        nodes['value'].extend(va)
        tree_offsets.append(len(nodes['feature']))
        tree_classes.append(int(t['tree_index']) % nclass)
    exported = {
        'schema': 'aerion-sleep-model-v1',
        'pipeline_version': meta['pipeline_version'],
        'epoch_seconds': meta['epoch_seconds'],
        'classes': meta['classes'],
        'classes_aerion_codes': [meta['aerion_stage_codes'][c] for c in meta['classes']],
        'feature_names': feature_names,
        'num_class': nclass,
        'tree_count': len(tree_classes),
        'tree_offsets': tree_offsets,
        'tree_classes': tree_classes,
        'nodes': nodes,
        'transition_matrix': meta['transition_matrix'],
        'lambda': meta['lambda'],
        'scheme': meta['scheme'],
        'metadata': {
            'bidsleep_archive_sha256': meta.get('bidsleep_archive_sha256'),
            'walch_archive_sha256': meta.get('walch_archive_sha256'),
            'license_note': 'Our own trained model weights/code; training data BIDSleep and Walch SleepAccel are ODC-By 1.0 (attribution in SLEEP_MODEL_REPORT.md).',
            'exported_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        },
    }
    # Verify exported traversal matches LightGBM on real-ish rows from Walch cache features if available
    from dataset import assemble_walch
    d = assemble_walch(scheme=meta['scheme'], jitter=0.0, verbose=False)
    m = d['y'] >= 0
    X = d['X'][m]
    rng = np.random.default_rng(7)
    sel = rng.choice(len(X), size=min(200, len(X)), replace=False)
    probs_ref = model.predict_proba(X[sel])
    if probs_ref.shape[1] != 4:
        full = np.zeros((len(probs_ref), 4))
        for j, c in enumerate(model.classes_):
            full[:, int(c)] = probs_ref[:, j]
        probs_ref = full
    probs_exp = predict_exported(exported, X[sel])
    maxdiff = float(np.max(np.abs(probs_ref - probs_exp)))
    print('export verification max prob diff on 200 rows:', maxdiff)
    assert maxdiff < 1e-5, f'exported traversal mismatch {maxdiff}'
    exported['verification_max_abs_prob_diff'] = maxdiff
    json.dump(exported, open(MODELS / 'sleep_model_v1.json', 'w'), separators=(',', ':'))
    write_kotlin(MODELS / 'SleepModelV1.kt', exported)
    print('wrote', MODELS / 'sleep_model_v1.json', (MODELS / 'sleep_model_v1.json').stat().st_size, 'bytes')
    print('wrote', MODELS / 'SleepModelV1.kt', (MODELS / 'SleepModelV1.kt').stat().st_size, 'bytes')
    print('nodes', len(nodes['feature']), 'trees', len(tree_classes), 'features', len(feature_names))


if __name__ == '__main__':
    main()
