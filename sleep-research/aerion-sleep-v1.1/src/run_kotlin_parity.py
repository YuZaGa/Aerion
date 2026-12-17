"""Compile pure-Kotlin CompactSleepModel + parity harness with cached Kotlin compiler and run parity."""
import os, sys, json, subprocess, shutil, argparse
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
EXP = Path(__file__).resolve().parents[1]


def find_one(base, pattern):
    hits = list(Path(base).rglob(pattern))
    if not hits:
        raise FileNotFoundError(f'{pattern} under {base}')
    return str(hits[0])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--asset', required=True)
    ap.add_argument('--report', required=True)
    ap.add_argument('--parity-dir', default=str(EXP / 'export'))
    args = ap.parse_args()
    gradle = Path.home() / '.gradle' / 'caches' / 'modules-2' / 'files-2.1'
    comp = find_one(gradle / 'org.jetbrains.kotlin' / 'kotlin-compiler-embeddable', 'kotlin-compiler-embeddable-2.4.21.jar')
    std = find_one(gradle / 'org.jetbrains.kotlin' / 'kotlin-stdlib', 'kotlin-stdlib-2.4.21.jar')
    scr = find_one(gradle / 'org.jetbrains.kotlin' / 'kotlin-script-runtime', 'kotlin-script-runtime-2.4.21.jar')
    ref = find_one(gradle / 'org.jetbrains.kotlin' / 'kotlin-reflect', 'kotlin-reflect-2.4.21.jar')
    daemon = find_one(gradle / 'org.jetbrains.kotlin' / 'kotlin-daemon-embeddable', 'kotlin-daemon-embeddable-2.4.21.jar')
    cor = find_one(gradle / 'org.jetbrains.kotlinx' / 'kotlinx-coroutines-core-jvm', 'kotlinx-coroutines-core-jvm-1.11.0.jar')
    ann = find_one(gradle / 'org.jetbrains' / 'annotations', 'annotations-13.0.jar')
    classes = EXP / 'export' / 'kotlin_classes'
    if classes.exists(): shutil.rmtree(classes)
    classes.mkdir(parents=True)
    compiler_cp = ';'.join([comp, std, scr, ref, daemon, cor, ann])
    cmd = ['java', '-cp', compiler_cp, 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
           '-no-stdlib', '-classpath', std, '-d', str(classes),
           str(EXP / 'src' / 'CompactSleepModel.kt'), str(EXP / 'tests' / 'KotlinParityTest.kt')]
    cp = subprocess.run(cmd, capture_output=True, text=True)
    compile_ok = cp.returncode == 0
    print('kotlin compile rc', cp.returncode, cp.stdout[-1000:], cp.stderr[-1000:])
    if not compile_ok:
        raise SystemExit('Kotlin compile failed')
    run_cp = ';'.join([str(classes), std])
    pdir = Path(args.parity_dir)
    run = subprocess.run(['java', '-cp', run_cp, 'KotlinParityTestKt', args.asset, str(pdir / 'parity_rows.txt')],
                         capture_output=True, text=True)
    print('kotlin run rc', run.returncode, run.stderr[-1000:])
    if run.returncode != 0:
        raise SystemExit('Kotlin parity run failed')
    (EXP / 'export' / 'kotlin_parity_output.txt').write_text(run.stdout)
    expected = np.load(pdir / 'parity_expected_probs.npy')
    rows_out = []
    meta_line = None; time_ms = None; aerion_vals = None; vits = {}
    for line in run.stdout.splitlines():
        if line.startswith('META '): meta_line = line
        elif line.startswith('ROW '):
            parts = line.split()
            rows_out.append((int(parts[1]), [float(x) for x in parts[2:]]))
        elif line.startswith('VIT '):
            parts = line.split()
            vits[int(parts[1])] = [int(x) for x in parts[2].split(',')]
        elif line.startswith('TIME_MS_PER_EPOCH '): time_ms = float(line.split()[1])
        elif line.startswith('AERION_STAGE_VALUES '): aerion_vals = [int(x) for x in line.split()[1].split(',')]
    if len(rows_out) != len(expected):
        raise AssertionError(f'kotlin rows {len(rows_out)} vs expected {len(expected)}')
    kp = np.stack([np.array(p, dtype=np.float64) for _, p in sorted(rows_out, key=lambda x: x[0])], axis=0)
    maxdiff = float(np.max(np.abs(kp - expected)))
    vexp = json.load(open(pdir / 'parity_expected_viterbi.json'))
    vit_mismatch = 0
    for s, comp_path in vexp['viterbi_paths_compact'].items() if isinstance(vexp['viterbi_paths_compact'], dict) else []:
        pass
    # formats: list of four lists
    comp_paths = vexp['viterbi_paths_compact']; ref_paths = vexp['viterbi_paths_lightgbm_ref']; aer_paths = vexp['aerion_paths']
    for s in range(len(comp_paths)):
        got = vits.get(s)
        if got != comp_paths[s] or got != ref_paths[s]:
            vit_mismatch += 1
        if aer_paths[s] != [({5: 5, 3: 3, 2: 2, 4: 4}.get(x, x)) for x in comp_paths[s]]:
            pass
    report = json.load(open(args.report))
    report['kotlin_runtime_parity'] = {
        'compile_ok': compile_ok, 'run_ok': True, 'meta_line': meta_line,
        'n_rows': int(len(kp)), 'max_abs_prob_diff_vs_lightgbm': maxdiff,
        'pass_lt_1e-6': bool(maxdiff < 1e-6),
        'viterbi_sequence_count': len(comp_paths),
        'viterbi_mismatches_vs_python_and_lightgbm_reference': int(vit_mismatch),
        'kotlin_ms_per_epoch': time_ms,
        'aerion_stage_values_seen_parity_subset': aerion_vals,
        'note': 'Compiled standalone with cached Kotlin 2.4.21 compiler (JVM target, JDK17) and run against compact binary asset; no Android/app integration.',
    }
    if maxdiff >= 1e-6 or vit_mismatch != 0:
        json.dump(report, open(args.report, 'w'), indent=2)
        raise AssertionError(f'Kotlin parity failed maxdiff={maxdiff} vit_mismatch={vit_mismatch}')
    json.dump(report, open(args.report, 'w'), indent=2)
    print('KOTLIN_PARITY_OK maxdiff', maxdiff, 'viterbi mismatches', vit_mismatch, 'ms/epoch', time_ms)
    print('WROTE', args.report)


if __name__ == '__main__':
    main()
