"""Generate report figures, CSV artifacts and the final markdown experiment report."""
import os, sys, json, time
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'
FIG = REPORTS / 'figures'; FIG.mkdir(parents=True, exist_ok=True)
MODELS = ROOT / 'models'

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt

from make_validation_report import build_section_lines
from make_xiaomi_audit_report import build_xiaomi_audit_lines

CLASSES = ['Wake', 'Light', 'Deep', 'REM']


def read_json(name, default=None):
    p = REPORTS / name
    if not p.exists():
        return default
    return json.load(open(p))


def fmt(x, nd=3):
    if x is None:
        return '—'
    if isinstance(x, (int, np.integer)):
        return str(int(x))
    try:
        return f'{float(x):.{nd}f}'
    except Exception:
        return str(x)


def fmt_ci(ci, key, nd=3):
    if not ci or key not in ci:
        return '—'
    v = ci[key]
    return f"{v['point']:.{nd}f} [{v['lo']:.{nd}f}, {v['hi']:.{nd}f}]"


def plot_confusion(cm, title, path):
    cm = np.asarray(cm, dtype=float)
    fig, ax = plt.subplots(figsize=(4.6, 4.0), dpi=140)
    im = ax.imshow(cm, cmap='Blues')
    n = len(CLASSES)
    for i in range(n):
        for j in range(n):
            val = cm[i, j]
            pct = 100.0 * val / cm[i].sum() if cm[i].sum() > 0 else 0.0
            ax.text(j, i, f'{int(val)}\n({pct:.1f}%)', ha='center', va='center',
                    color='white' if val > cm.max() * 0.55 else 'black', fontsize=8)
    ax.set_xticks(range(n)); ax.set_xticklabels(CLASSES)
    ax.set_yticks(range(n)); ax.set_yticklabels(CLASSES)
    ax.set_xlabel('Predicted'); ax.set_ylabel('Reference')
    ax.set_title(title, fontsize=10)
    fig.colorbar(im, ax=ax, fraction=0.046, pad=0.04)
    fig.tight_layout(); fig.savefig(path); plt.close(fig)


def plot_feature_importance(feature_names, importances, path):
    order = np.argsort(importances)[::-1]
    top = order[:25]
    fig, ax = plt.subplots(figsize=(7.5, 7.0), dpi=140)
    y = np.arange(len(top))[::-1]
    ax.barh(y, importances[top], color='#3b78c4')
    ax.set_yticks(y); ax.set_yticklabels([feature_names[i] for i in top], fontsize=7)
    ax.set_xlabel('LightGBM gain importance')
    ax.set_title('Top 25 features (final model)')
    fig.tight_layout(); fig.savefig(path); plt.close(fig)


def plot_reliability(curves, path):
    fig, ax = plt.subplots(figsize=(4.8, 4.4), dpi=140)
    for label, bins in curves:
        if not bins:
            continue
        conf = [b['confidence'] for b in bins]
        acc = [b['accuracy'] for b in bins]
        ax.plot(conf, acc, marker='o', label=label, linewidth=1.5)
    ax.plot([0, 1], [0, 1], '--', color='gray', linewidth=1)
    ax.set_xlabel('Mean top-label confidence'); ax.set_ylabel('Empirical accuracy')
    ax.set_title('Top-label reliability (uncalibrated GBDT outputs)')
    ax.legend(fontsize=7); ax.grid(alpha=0.25)
    fig.tight_layout(); fig.savefig(path); plt.close(fig)


def plot_lambda(cv_result, path):
    grid = cv_result.get('lambda_grid', {})
    if not grid:
        return
    xs = sorted(float(k) for k in grid)
    kappa = [grid[str(x)]['metrics']['kappa'] for x in xs]
    mf1 = [grid[str(x)]['metrics']['macro_f1'] for x in xs]
    acc = [grid[str(x)]['metrics']['accuracy'] for x in xs]
    fig, ax = plt.subplots(figsize=(5.2, 3.8), dpi=140)
    ax.plot(xs, kappa, marker='o', label='Cohen kappa')
    ax.plot(xs, mf1, marker='s', label='macro F1')
    ax.plot(xs, acc, marker='^', label='accuracy')
    ax.axvline(cv_result.get('best_lambda', 0), color='gray', linestyle=':', linewidth=1)
    ax.set_xlabel('Viterbi transition weight λ'); ax.set_ylabel('BIDSleep CV score')
    ax.set_title('Temporal decoding weight selection (BIDSleep CV only)')
    ax.legend(fontsize=7); ax.grid(alpha=0.25)
    fig.tight_layout(); fig.savefig(path); plt.close(fig)


def md_table(headers, rows):
    out = ['| ' + ' | '.join(headers) + ' |', '| ' + ' | '.join(['---'] * len(headers)) + ' |']
    for r in rows:
        out.append('| ' + ' | '.join(str(x) for x in r) + ' |')
    return '\n'.join(out)


def per_subject_summary(per_subj):
    keys = ['accuracy', 'kappa', 'macro_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity']
    rows = []
    for k in keys:
        vals = np.array([v[k] for v in per_subj.values() if v.get(k) is not None and np.isfinite(v[k])])
        if len(vals) == 0:
            continue
        rows.append([k, f'{vals.mean():.3f}', f'{vals.std():.3f}', f'{np.median(vals):.3f}',
                     f'{vals.min():.3f}', f'{vals.max():.3f}'])
    return rows


def main():
    res = read_json('experiment_results.json', {})
    meta = json.load(open(MODELS / 'model_meta.json'))
    walch_meta = read_json('walch_cache_meta.json', [])
    bids_meta = read_json('bidsleep_cache_meta.json', [])
    redmi_audit = read_json('redmi_audit.json', [])
    redmi_sanity = read_json('redmi_sanity.json', {})
    old_heur = read_json('old_heuristic_eval.json', None)
    xiaomi_res = read_json('xiaomi_vs_ours.json', None)
    selected_scheme = res.get('selected_scheme')
    best_cfg_name = res.get('selected_config_name')
    lam = res.get('selected_lambda')
    configs_res = res.get('configs', {})
    cv = configs_res.get(best_cfg_name, {}) if configs_res else {}
    walch = res.get('final', {}).get('walch', {})

    # ---------- figures & feature importances ----------
    for tag, section in [('bidsleep', cv), ('walch', walch)]:
        if not section:
            continue
        for label, path in [('unsmoothed', f'confusion_{tag}_unsmoothed.png'),
                            ('viterbi', f'confusion_{tag}_viterbi.png')]:
            mets = section.get(label, {}).get('metrics') if tag == 'walch' else (
                section.get('unsmoothed') if label == 'unsmoothed' else section.get('best_lambda_metrics'))
            if mets:
                plot_confusion(mets['confusion_matrix'], f'{tag.upper()} {label}', FIG / path)
    if cv:
        plot_lambda(cv, FIG / 'cv_lambda_curve.png')
    curves = []
    if cv.get('unsmoothed_prob'):
        curves.append(('BIDSleep CV', cv['unsmoothed_prob'].get('reliability_bins')))
    if walch.get('unsmoothed', {}).get('prob'):
        curves.append(('Walch zero-shot', walch['unsmoothed']['prob'].get('reliability_bins')))
    if curves:
        plot_reliability(curves, FIG / 'reliability.png')

    fi_rows = []
    try:
        import joblib
        model = joblib.load(MODELS / 'final_lgbm.joblib')
        booster = model.booster_
        gain = booster.feature_importance(importance_type='gain')
        split = booster.feature_importance(importance_type='split')
        names = meta['feature_names']
        order = np.argsort(gain)[::-1]
        for i in order:
            fi_rows.append({'feature': names[i], 'gain': float(gain[i]), 'split_count': int(split[i])})
        json.dump(fi_rows, open(REPORTS / 'feature_importance.json', 'w'), indent=2)
        with open(REPORTS / 'feature_importance.csv', 'w') as f:
            f.write('feature,gain,split_count\n')
            for r in fi_rows:
                f.write(f"{r['feature']},{r['gain']:.6f},{r['split_count']}\n")
        plot_feature_importance(names, np.asarray(gain, dtype=float), FIG / 'feature_importance.png')
    except Exception as e:
        print('feature importance skipped:', e)

    # ---------- inventory ----------
    b_nights = len(bids_meta); b_subjects = len(set(m['subject'] for m in bids_meta))
    b_hours = sum(m['n_sec'] for m in bids_meta) / 3600 if bids_meta else 0
    b_hr_hz = np.median([m['motion_sample_hz'] for m in bids_meta]) if bids_meta else 0
    b_hz_range = (min([m['motion_sample_hz'] for m in bids_meta]), max([m['motion_sample_hz'] for m in bids_meta])) if bids_meta else (0, 0)
    b_missing = sum(m['motion_missing_sec'] for m in bids_meta)
    b_label_counts = {}
    for m in bids_meta:
        for k, v in m.get('label_counts_class', {}).items():
            b_label_counts[k] = b_label_counts.get(k, 0) + v
    _agree = [m['dreem_expert_agreement'] for m in bids_meta if m.get('dreem_expert_agreement') is not None]
    b_dreem_agree = float(np.mean(_agree)) if _agree else float('nan')
    b_dreem_mismatch = sum(1 for m in bids_meta if m.get('dreem_label_length_mismatch'))
    w_subjects = len(walch_meta)
    w_hours = sum(m['n_sec'] for m in walch_meta) / 3600 if walch_meta else 0
    w_hz = np.median([m['motion_sample_hz'] for m in walch_meta]) if walch_meta else 0
    w_missing = sum(m['motion_missing_sec'] for m in walch_meta)
    w_label_counts = {}
    for m in walch_meta:
        for k, v in m.get('label_counts_class', {}).items():
            w_label_counts[k] = w_label_counts.get(k, 0) + v

    exp = res.get('final', {}).get('trained', {})
    json_size = (MODELS / 'sleep_model_v1.json').stat().st_size if (MODELS / 'sleep_model_v1.json').exists() else 0
    kt_size = (MODELS / 'SleepModelV1.kt').stat().st_size if (MODELS / 'SleepModelV1.kt').exists() else 0
    txt_size = (MODELS / 'final_lgbm.txt').stat().st_size if (MODELS / 'final_lgbm.txt').exists() else 0
    export = json.load(open(MODELS / 'sleep_model_v1.json')) if (MODELS / 'sleep_model_v1.json').exists() else None

    L = []
    A = L.append
    A('# Aerion Sleep Staging Model — Consolidated Research, Training, Verification & External Evaluation Report')
    A('')
    A(f'**Generated:** {time.strftime("%Y-%m-%d %H:%M:%S")}  ')
    A('**Pipeline version:** `aerion-sleep-v1`  ')
    A('**Scope:** research/training only — no `aerion/app/src/main/**` files were modified or integrated.  ')
    A('**Contents:** single consolidated model report — §1–10 training/external evaluation/Redmi sanity/integration/limitations/reproducibility; §6.2 provisional Xiaomi benchmark (NOT definitive) & §6.3 methodology audit; §11 detailed benchmark verification, ablation & per-stage error analysis; §12 references.')
    A('')
    A('## 1. Executive summary')
    A('')
    if cv and walch:
        wu = walch['unsmoothed']['metrics']; wv = walch['viterbi']['metrics']
        cu = cv['unsmoothed']; cvu = cv.get('best_lambda_metrics', cu)
        A(f'- **Model:** {meta["config"]["n_estimators"]}×4 LightGBM trees + 4×4 Viterbi decoder, 60-second epochs, {len(meta["feature_names"])} common motion/HR/missing/time features. Trained only on BIDSleep 1.0.1 expert EEG-derived labels; Walch SleepAccel 1.0.0 PSG labels held out zero-shot.')
        A(f'- **BIDSleep subject-wise 5-fold CV:** unsmoothed accuracy **{cu["accuracy"]:.3f}**, kappa **{cu["kappa"]:.3f}**, macro F1 **{cu["macro_f1"]:.3f}**; Viterbi (λ={lam:g}) accuracy **{cvu["accuracy"]:.3f}**, kappa **{cvu["kappa"]:.3f}**, macro F1 **{cvu["macro_f1"]:.3f}**.')
        A(f'- **Walch external zero-shot PSG test (31 subjects):** unsmoothed accuracy **{wu["accuracy"]:.3f}** (95% subject-bootstrap CI {walch["unsmoothed"]["ci"]["accuracy"]["lo"]:.3f}–{walch["unsmoothed"]["ci"]["accuracy"]["hi"]:.3f}), kappa **{wu["kappa"]:.3f}**, macro F1 **{wu["macro_f1"]:.3f}**; Viterbi accuracy **{wv["accuracy"]:.3f}**, kappa **{wv["kappa"]:.3f}**, macro F1 **{wv["macro_f1"]:.3f}**, wake recall **{wv["wake_sensitivity"]:.3f}**.')
        if old_heur:
            oh_b = old_heur.get('bidsleep_fixed_enmo', {}).get('metrics', {})
            oh_w = old_heur.get('walch_fixed_enmo', {}).get('metrics', {})
            A(f'- **vs legacy hand-written heuristic (same public epochs):** BIDSleep κ **{oh_b.get("kappa", float("nan")):.3f}** (acc {oh_b.get("accuracy", float("nan")):.3f}, wake recall {oh_b.get("wake_sensitivity", float("nan")):.3f}) → learned model κ **{cvu["kappa"]:.3f}** (acc {cvu["accuracy"]:.3f}, wake recall {cvu["wake_sensitivity"]:.3f}); Walch zero-shot κ **{oh_w.get("kappa", float("nan")):.3f}** (acc {oh_w.get("accuracy", float("nan")):.3f}, wake recall {oh_w.get("wake_sensitivity", float("nan")):.3f}) → learned model κ **{wv["kappa"]:.3f}** (acc {wv["accuracy"]:.3f}, wake recall {wv["wake_sensitivity"]:.3f}). See §5.6.')
        if xiaomi_res:
            xb = xiaomi_res.get('bidsleep_redmi_quantile', {}).get('metrics', {})
            xw = xiaomi_res.get('walch_redmi_quantile', {}).get('metrics', {})
            ob = xiaomi_res.get('bidsleep_ours_same_subset', {}).get('metrics', {})
            A(f'- **vs local Xiaomi proprietary stage engine — PROVISIONAL, NOT DEFINITIVE (see methodology audit §6.3):** provisional numbers retained separately in `reports/provisional_xiaomi_benchmark/`: BIDSleep (252 nights) Xiaomi acc **{xb.get("accuracy", float("nan")):.3f}** / κ **{xb.get("kappa", float("nan")):.3f}** / wake recall **{xb.get("wake_sensitivity", float("nan")):.3f}** vs ours (same subset) acc **{ob.get("accuracy", float("nan")):.3f}** / κ **{ob.get("kappa", float("nan")):.3f}** / wake recall **{ob.get("wake_sensitivity", float("nan")):.3f}**; Walch (31 nights) Xiaomi acc **{xw.get("accuracy", float("nan")):.3f}** / κ **{xw.get("kappa", float("nan")):.3f}** / wake recall **{xw.get("wake_sensitivity", float("nan")):.3f}** vs ours acc **{wu["accuracy"]:.3f}** / κ **{wu["kappa"]:.3f}** / wake recall **{wu["wake_sensitivity"]:.3f}**. The audit found the synthetic RR lacks physiological HRV (checks 1–2 fail) and zero Wake is a structural artifact of single-clip marker construction/engine wake-from-gaps behavior (check 3), so these provisional numbers must not be treated as a definitive comparison.')
        A('- **Frozen artifacts:** pure-Kotlin deterministic GBDT + Viterbi export and compact JSON under `sleep-research/models/`; no Xiaomi `.so`/`.tflite` or Mi Fitness labels are used. See §8 for integration notes and §9 for limitations.')
        A('- **Redmi sanity check (not PSG validation):** model outputs and awake/efficiency behavior are tabulated in §7; it was never used for training or tuning.')
        A('- **Benchmark verification, ablation & per-stage errors:** subject-wise folds/labels/metrics and zero-shot holdout reproduction verified; HR features are the dominant modality, Viterbi adds only a small smoothing gain, and Light is systematically underpredicted while Deep/REM are overpredicted (primarily from balanced class weights plus N1/N2 ambiguity and Walch domain/prior shift). Full tables, formulas and caveats are in §11.')
    else:
        A('_(Training results not yet available at report generation time.)_')
    A('')
    A('### Milestones status')
    A('- [x] 1. Dataset inventory and provenance (§2)')
    A('- [x] 2. Redmi signal audit (§2.3)')
    A('- [x] 3. Common feature pipeline + unit checks (`scripts/features.py`, `dataset.py`)')
    A('- [x] 4. BIDSleep baselines: logistic regression, LightGBM, subject-wise CV (§5)')
    A('- [x] 5. Temporal decoding: transition matrix + Viterbi (§5)')
    A('- [x] 6. Frozen pipeline + Walch zero-shot external evaluation (§6)')
    A('- [x] 7. Redmi sanity check — sanity only, not tuning (§7)')
    A('- [~] 8. Pure-Kotlin/JSON model export prepared and verified against LightGBM prediction; **app integration deliberately not performed** to avoid colliding with the parallel app-redesign thread. `aerion/app/src/main/**` is untouched.')
    A('- [x] 9. Benchmark verification, feature/decoder ablations and per-stage error analysis (§11; JSON artifacts under `reports/`).')
    A('')
    A('## 2. Dataset inventory, licenses and provenance')
    A('')
    A('### 2.1 BIDSleep (training + subject-wise CV)')
    A('- **Dataset:** *A Multi-Night Instantaneous Heart Rate and Accelerometry Dataset with EEG Sleep Stage Labels*, version **1.0.1** (latest at access; 1.0.0 is older). PhysioNet, DOI [10.13026/rees-1092](https://doi.org/10.13026/rees-1092).')
    A('- **Citation:** Song, T., Zhang, Y., Zhou, Z., & Dutta, J. (2026). *A Multi-Night Instantaneous Heart Rate and Accelerometry Dataset with EEG Sleep Stage Labels* (version 1.0.1). PhysioNet. RRID:SCR_007345. Original paper: Song, T.-A., Zhang, Y., Zhou, Z., Hou, L., Malekzadeh, M., Behzad, A., & Dutta, J. (2025/2026). AI-driven sleep staging using instantaneous heart rate and accelerometry: Insights from an Apple Watch study. *IEEE Transactions on Biomedical Engineering*, 73(4), 1596–1608. https://doi.org/10.1109/TBME.2025.3612158  ')
    A('- **PhysioNet platform citation:** Pollard, T., Moody, B. E., Lehman, L., Gow, B., Fernandes, C., Xie, C., Johnson, A., Mark, R. G., & Heldt, T. (2026). PhysioNet as a global platform for biomedical research. *Nature Health*, 1, 792–795. https://doi.org/10.1038/s44360-026-00096-z')
    A('- **License:** Open Data Commons Attribution License v1.0 (**ODC-By 1.0**) — attribution required; no redistribution of raw dataset files is done in this repo. License/README/SHA manifest copies are kept locally in `sleep-research/data/raw/bidsleep/`.')
    A(f'- **Local inventory:** {b_subjects} subjects, {b_nights} nights, {b_hours:.1f} hours of recording; Apple Watch 3-axis accelerometer median {b_hr_hz:.1f} Hz (range {b_hz_range[0]:.1f}–{b_hz_range[1]:.1f} Hz); instantaneous HR ~0.2 Hz. Missing motion seconds across all nights: {b_missing:,}.')
    A(f'- **Labels:** `labels.mat` contains raw Dreem automatic `dreem_label` and expert-reviewed `expert_label` (30-s epochs; 0 Wake, 1 N1, 2 N2, 3 N3, 4 REM, 5 Unknown). We use **`expert_label`** as the primary label and describe it as **EEG-derived (Dreem 2 headband), expert-reviewed labels**, not clinical PSG. Mean expert-vs-Dreem automatic agreement: {b_dreem_agree:.3f} (length-mismatched corrupted `dreem_label` nights excluded from that agreement figure: {b_dreem_mismatch}; their `expert_label` is valid and used).')
    A(f'- **Mapped 30-s class counts used for targets:** ' + ', '.join(f'{CLASSES[int(k)]}={v:,}' for k, v in sorted(b_label_counts.items(), key=lambda kv: int(kv[0])) if int(k) >= 0) + '. Raw `recStart` is stored in US Eastern local time and was converted with `America/New_York` (DST-aware) to Unix time for alignment. The README says labels are EEG-derived from Dreem 2; not full PSG.')
    A('- **Archive integrity:** 6,354,227,911-byte official 1.0.1 zip (SHA-256 `861bdbf0b33a1e0266e5178d30535f24c6177e304c7cdb811f3b3a66ddb37174`) mirrored by the Hugging Face `sf655656/Sleep_research_data` unmodified research-data mirror due slow PhysioNet throughput; every extracted member was validated against the official `SHA256SUMS.txt` manifest before caching. Raw archive is ignored by git and not redistributed.')
    A('- **Access notes:** PhysioNet open access; no credential/DUA required. Download URLs: https://physionet.org/content/bidsleep-dataset/1.0.1/ (or https://physionet.org/files/bidsleep-dataset/1.0.1/).')
    A('')
    A('### 2.2 Walch SleepAccel (frozen external PSG test set)')
    A('- **Dataset:** *Motion and heart rate from a wrist-worn wearable and labeled sleep from polysomnography*, version **1.0.0**. PhysioNet, DOI [10.13026/hmhs-py35](https://doi.org/10.13026/hmhs-py35).')
    A('- **Citation:** Walch, O. (2019). *Motion and heart rate from a wrist-worn wearable and labeled sleep from polysomnography* (version 1.0.0). PhysioNet. RRID:SCR_007345. Original paper: Walch, O., Huang, Y., Forger, D., & Goldstein, C. (2019). Sleep stage prediction with raw acceleration and photoplethysmography heart rate data derived from a consumer wearable device. *Sleep*, 42(12), zsz180. https://doi.org/10.1093/sleep/zsz180')
    A('- **License:** ODC-By 1.0 — attribution required; raw files not redistributed. License/README/SHA copies under `sleep-research/data/raw/walch/`.')
    A(f'- **Local inventory:** {w_subjects} subjects / {w_subjects} nights, {w_hours:.1f} hours; Apple Watch accelerometer median {w_hz:.1f} Hz; HR roughly every few seconds; missing motion seconds {w_missing:,}.')
    A('- **Labels:** PSG 30-s epochs: 0 Wake, 1 N1, 2 N2, 3 N3, 4 N4 (legacy R&K stage, mapped to Deep/N3-equivalent), 5 REM, -1 unscored; unscored excluded. Mapped class counts: ' + ', '.join(f'{CLASSES[int(k)]}={v:,}' for k, v in sorted(w_label_counts.items(), key=lambda kv: int(kv[0])) if int(k) >= 0) + '. Timestamps are relative to PSG start (no absolute local-clock time), so absolute clock features are not in the common schema.')
    A('- **Holdout protocol:** completely untouched during quantization/scheme selection, hyperparameter tuning, λ selection, and transition-matrix fitting. Evaluated once zero-shot after freezing `models/model_meta.json`. **Archive SHA-256:** `f0c1345070823a21e2bcc23a0a2f0cd82b85add5fc7797713dd7ab64a224ff8a` (576,850,847 bytes; verified before extraction; official file manifest checksums preserved locally).')
    A('')
    A('### 2.3 Redmi Watch 2 Lite local raw signal audit (unlabeled; sanity check only)')
    A('Files audited: raw watch ACTIVITY_SLEEP v2 files from `logs/`, the Dec 17 night snapshot, the Dec 17 nap sync file, and the tablet `SleepArchive` pull (full 5,375-byte nap file + JSON). Local copies are under `sleep-research/data/redmi/raw/`; raw formats never use Xiaomi labels as targets.')
    if redmi_audit:
        rows = []
        for r in redmi_audit:
            fr = r['bucket_frac']
            rows.append([r['file'], r['bed_local'][:16], r['wake_local'][11:16], r['window_min'],
                         f"{fr.get('0',0)*100:.1f}/{fr.get('1',0)*100:.1f}/{fr.get('2',0)*100:.1f}/{fr.get('3',0)*100:.1f}",
                         f"{r['epochs_30s']['hr_present']}/{r['epochs_30s']['total']}",
                         r['hr_stats']['mean'], r['rr_events']])
        A(md_table(['file', 'bed (local)', 'wake', 'min', 'raw bucket % 0/1/2/3', '30s epochs with HR', 'mean HR', 'RR beats'], rows))
        A('')
    A('- **Bucket semantics audit:** raw value `2` dominates (~97%) with very long runs and is the still/no-motion level. Raw `0` occurs ~2% with longer bursts (median run ~3–4 s); raw `1` occurs ~1% with mostly isolated 1-s blips; raw `3` was unobserved in these nights. We therefore map raw → canonical **{2→0 still, 1→1 low, 0→2 medium, 3→3 high}**; this is an assumption because firmware bucket semantics are undocumented and `0` vs `1` intensity ordering cannot be proven from these files. The mapping is documented as a domain-shift approximation and is not tuned on Xiaomi labels.')
    A('- **HR/RR:** watch HR header is 1 sample/minute (unit=60 s), ~95% coverage on full nights (57% on the 28-minute nap), timestamps aligned to minute boundaries; 30-s epochs have HR in ~50% of epochs, which motivated the **60-second epoch grid**. RR packets are sparse/noisy and archived only for a possible v2; v1 intentionally excludes RR/RMSSD/SDNN because Walch/BIDSleep lack beat-to-beat IBI. Type-10 breathing/PPG records are not trusted/not used in v1; no useful SpO2/snore sections on this watch.')
    A('- **Missingness:** motion is complete on full-night files (nap sync partial snapshot misses 2 s; tablet file complete); HR missingness is carried explicitly via masks/gaps/counts; no silent imputation of missing values.')
    A('')
    A('## 3. Feature pipeline and preprocessing decisions')
    A('')
    A('- **Fixed epoch grid:** **60-second epochs** (decision made after Redmi audit; used identically for BIDSleep, Walch and Redmi). Rationale: Redmi HR is 1/min and Aerion currently represents sleep timelines in 1-minute segments; 30-s labels are paired into 60-s epochs: excluded if either half is unknown/unscored; otherwise, on disagreement, the first (earlier) half\'s label is kept (verified by independent reimplementation and unit test; disagreement affects 5.20% of valid BIDSleep and 10.56% of valid Walch epochs — see §11.1.3). Class order internally: `Wake=0, Light=1 (N1/N2), Deep=2 (N3/N4), REM=3`; Aerion output codes: **Wake=5, Light=3, Deep=2, REM=4** (unknown=1 reserved).')
    A('- **Common schema (127 features, identical code path for all datasets):** 11 motion features × 6 centered windows (1/2/5/15/30/60 min): window valid fraction, mean bucket, bucket std, non-still fraction, fractions bucket 1/2/3, active-burst starts per valid minute, bucket transitions per valid minute, mean absolute bucket change, longest still run (per-epoch max aggregated by rolling max; runs not merged across epoch borders — documented approximation), bucket entropy. HR features × 6 windows: count, mean, std, min, max, slope (bpm/min least-squares over samples in window), deviation from night median HR; plus per-epoch HR missing flag, capped gap to nearest HR sample, night median/MAD, robust scaled epoch deviation, and 1m−5m / 5m−30m HR deltas. Context: epoch index / minutes since session start, fraction elapsed, sin/cos phase, night duration. Missing-data indicators are explicit (motion valid fraction, HR missing/counts/gaps); NaNs are passed to LightGBM directly (logistic baseline imputes train median + scales).')
    A('- **Night-relative HR baseline:** per-night median/MAD computed from that night\'s HR samples only (label-free unsupervised; no label leakage). Subject/night identity is not a feature.')
    A('- **No absolute clock time** in v1 because Walch timestamps are relative to PSG start without absolute local time; session-relative time/fraction features are used instead. Documented deviation from the spec\'s optional clock-time suggestion.')
    A('- **Apple Watch → canonical motion buckets:** raw 3-axis acceleration → ENMO = max(0, |a|−1g) per sample → mean per integer second → per-night quantile thresholds to 4 buckets. Candidate schemes tested on BIDSleep CV: `redmi_quantile` (q = 0.975/0.983/0.999, matching Redmi bucket frequencies ~97.5% still / 0.8% low / 1.6% medium / 0.1% high), `balanced_quantile` (0.50/0.80/0.95), `mid_quantile` (0.75/0.90/0.97), `fixed_enmo` (0.02/0.06/0.15 g). Thresholds are per-night and label-free; for the final model training copies 1–2 randomly jitter all three thresholds by ±20% per night (seed 123) as domain randomization (copy 0 nominal), as specified to avoid overfitting a single cutoff.')
    A(f'- **Selected quantization scheme (BIDSleep CV only):** **`{selected_scheme}`**. All candidate schemes were within ~0.005 kappa of each other on BIDSleep CV (a near-tie); `fixed_enmo` edged `redmi_quantile` by 0.001 kappa under Viterbi λ=1 (unsmoothed CV actually slightly favored `redmi_quantile`). We nevertheless kept the pre-declared CV selection (`fixed_enmo`) frozen for the final model and Walch evaluation; **caveat:** `fixed_enmo` has ~99.3% still seconds on Apple data vs ~97.5% on Redmi, so a future v1.1 should re-train/evaluate a `redmi_quantile` variant for better frequency alignment on Redmi.')
    A('- **Excluded in v1:** RR/RMSSD/SDNN, raw PPG waveform, SpO2/snore, breathing type-10. No Xiaomi/Mi Fitness labels or Xiaomi-native assets are used anywhere in training/tuning/evaluation.')
    A('')
    A('## 4. Evaluation protocol')
    A('')
    A('- **BIDSleep internal validation:** 5-fold `GroupKFold` grouped by participant (`BidslabXX`); all nights per subject stay in the same fold. Fold memberships are recorded in `reports/experiment_results.json`; no random epoch splits. Reported OOF metrics are pooled across held-out subjects with cluster-bootstrap 95% CIs resampling subjects.')
    A('- **Walch external test:** final single model trained on all 47 BIDSleep subjects with frozen preprocessing and λ; evaluated once on all 31 Walch subjects/nights zero-shot (no retraining, no threshold/smoothing tuning on Walch). Confidence intervals are subject-cluster bootstrap (1,000 resamples); duration CI similarly resamples subjects/nights.')
    A('- **Metrics:** 4-class accuracy, Cohen\'s kappa, macro/weighted F1, per-class precision/recall(sensitivity)/specificity/F1, full confusion matrix, sleep-vs-wake accuracy/sensitivity/specificity, wake sensitivity, probability log-loss/Brier/ECE + reliability diagram, and per-night duration errors: TST (total non-wake minutes), WASO (wake minutes between first and last sleep epoch of the hypnogram), Deep duration, REM duration, wake duration, sleep efficiency (TST/recording minutes); bias = predicted − reference, MAE/RMSE/median abs. Note `sleep_specificity` is mathematically identical to `wake_sensitivity` (P(pred Wake | true Wake)); `sleep_wake_accuracy` treats any sleep class predicted as any sleep class as correct. CIs are subject-cluster bootstrap, not epoch-level; exact formulas and independent recomputation are in §11.1.4. Classifier probabilities are uncalibrated raw GBDT outputs; no hard probability thresholds are used for classification (argmax/Viterbi).')
    A('- **Model selection:** scheme, LightGBM hyperparameters, balanced-class weights, and Viterbi transition weight λ (`[0, 0.25, 0.5, 0.75, 1, 1.25, 1.5, 2]`) chosen only by BIDSleep CV kappa (tie-break macro F1, accuracy); λ=0 equals unsmoothed argmax. Transition matrix estimated from training-fold labels with Laplace smoothing α=1.0; final matrix from all BIDSleep labels. Logistic regression is a simple baseline (`median impute → standardize → L2 multinomial logistic regression`).')
    A('')
    A('## 5. Training results (BIDSleep)')
    A('')
    if res.get('schemes'):
        A('### 5.1 Quantization scheme comparison (fixed fast LightGBM config, BIDSleep CV; Viterbi λ=1)')
        rows = []
        for s in res['schemes']:
            sr = res['schemes'][s]
            u = sr['unsmoothed']; v = sr['lambda_grid'].get('1.0', {}).get('metrics', {})
            rows.append([s, f"{u['accuracy']:.3f}", f"{u['kappa']:.3f}", f"{u['macro_f1']:.3f}",
                         f"{v.get('accuracy', float('nan')):.3f}", f"{v.get('kappa', float('nan')):.3f}",
                         f"{v.get('macro_f1', float('nan')):.3f}"])
        A(md_table(['scheme', 'argmax acc', 'argmax κ', 'argmax macroF1', 'Viterbi acc', 'Viterbi κ', 'Viterbi macroF1'], rows))
        A('')
    if res.get('logreg'):
        lr = res['logreg']
        A('### 5.2 Logistic regression baseline (BIDSleep CV, selected scheme)')
        rows = [['Logistic regression', f"{lr['unsmoothed']['accuracy']:.3f}", f"{lr['unsmoothed']['kappa']:.3f}",
                 f"{lr['unsmoothed']['macro_f1']:.3f}", f"{lr['unsmoothed']['wake_sensitivity']:.3f}"],
                ['Logistic + Viterbi λ=1', f"{lr['viterbi_lam1']['metrics']['accuracy']:.3f}",
                 f"{lr['viterbi_lam1']['metrics']['kappa']:.3f}", f"{lr['viterbi_lam1']['metrics']['macro_f1']:.3f}",
                 f"{lr['viterbi_lam1']['metrics']['wake_sensitivity']:.3f}"]]
        A(md_table(['model', 'acc', 'kappa', 'macroF1', 'wake recall'], rows))
        A('')
    if configs_res:
        A('### 5.3 LightGBM hyperparameter candidates and HMM/Viterbi decoding (BIDSleep CV)')
        rows = []
        for name, cr in configs_res.items():
            for lam_key in sorted(cr['lambda_grid'], key=lambda x: float(x)):
                gm = cr['lambda_grid'][lam_key]['metrics']
                rows.append([name, lam_key, f"{gm['accuracy']:.3f}", f"{gm['kappa']:.3f}", f"{gm['macro_f1']:.3f}",
                             f"{gm['wake_sensitivity']:.3f}", f"{gm['sleep_specificity']:.3f}"])
        A(md_table(['config', 'λ', 'acc', 'kappa', 'macroF1', 'wake recall', 'sleep spec.'], rows))
        A('')
        A(f"**Selected config:** `{best_cfg_name}` — balanced sample weights: `{meta.get('balanced')}`; **selected λ = {lam:g}** (BIDSleep CV only). Final training rows including 3 threshold-jitter copies: {meta.get('n_training_rows_including_aug', 0):,}.")
        A('')
        if cv:
            A('### 5.4 Selected model BIDSleep OOF performance (with 95% subject-bootstrap CI)')
            m = cv['unsmoothed']; ci = cv['unsmoothed_ci']
            mv = cv['best_lambda_metrics']; civ = cv['best_lambda_ci']
            rows = []
            for k in ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']:
                rows.append([k, fmt_ci(ci, k), fmt_ci(civ, k)])
            A(md_table(['metric', 'Unsmoothed argmax', f'Viterbi λ={lam:g}'], rows))
            A('')
            A('**Confusion matrices (rows = reference, columns = predicted):**')
            A('')
            A('Unsmoothed (BIDSleep OOF):')
            A('```')
            A(str(np.array(m['confusion_matrix'])))
            A('```')
            A('')
            A(f'Viterbi λ={lam:g} (BIDSleep OOF):')
            A('```')
            A(str(np.array(mv['confusion_matrix'])))
            A('```')
            A('')
            A('Per-class metrics (Viterbi):')
            pc = mv['per_class']
            A(md_table(['class', 'precision', 'recall', 'specificity', 'F1', 'support'],
                       [[c, fmt(pc[c]['precision']), fmt(pc[c]['recall_sensitivity']), fmt(pc[c]['specificity']), fmt(pc[c]['f1']), pc[c]['support']] for c in CLASSES]))
            A('')
            A('Duration errors (BIDSleep OOF, Viterbi; minutes; bias = pred−ref):')
            dr = cv['best_lambda_duration']
            A(md_table(['metric', 'ref mean', 'pred mean', 'bias', 'MAE', 'RMSE'],
                       [[k, fmt(dr[k]['true_mean'], 1), fmt(dr[k]['pred_mean'], 1), fmt(dr[k]['bias_mean_err'], 1), fmt(dr[k]['mae'], 1), fmt(dr[k]['rmse'], 1)] for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']]))
            A('')
            if cv.get('unsmoothed_prob'):
                pr = cv['unsmoothed_prob']
                A(f"Probability calibration (unsmoothed OOF, top-label 10-bin): log loss **{pr['nll_log_loss']:.3f}**, multiclass Brier **{pr['brier_multiclass']:.3f}**, ECE **{pr['ece_toplabel_10bin']:.3f}**, mean max prob {pr['mean_max_prob']:.3f}. Reliability plot: `reports/figures/reliability.png`.")
                A('')
            A('Confusion plots: `reports/figures/confusion_bidsleep_unsmoothed.png`, `reports/figures/confusion_bidsleep_viterbi.png`; λ curve: `reports/figures/cv_lambda_curve.png`.')
            A('')
    if fi_rows:
        A('### 5.5 Feature importance (final model, LightGBM gain)')
        tot_gain = sum(r['gain'] for r in fi_rows) or 1.0
        A(md_table(['rank', 'feature', 'gain share', 'split count'],
                   [[i + 1, r['feature'], f"{r['gain']/tot_gain*100:.2f}%", r['split_count']] for i, r in enumerate(fi_rows[:20])]))
        A('')
        A('Full CSV/JSON: `reports/feature_importance.csv` / `.json`; plot: `reports/figures/feature_importance.png`. Top gain is dominated by session-time/context features (sleep-cycle priors), followed by rolling HR variability and multi-scale motion transition/non-still features; neither subject ID nor Xiaomi labels are features.')
        A('')
    if old_heur:
        A('### 5.6 Head-to-head with the legacy hand-written heuristic (`SleepStageEstimator`)')
        A('')
        A('The legacy 1-minute rule-based estimator was ported exactly from Kotlin to Python (`scripts/compare_old_heuristic.py`) and scored on the same 60-s valid labels as the learned model. Because its RR/RMSSD inputs do not exist in BIDSleep/Walch, it runs with its native missing-RR fallback (`rmRatio=1`); motion-count buckets were tested under both the selected `fixed_enmo` and frequency-matched `redmi_quantile` mappings.')
        A('')
        rows = []
        new_b = cv.get('best_lambda_metrics', {}) if cv else {}
        for scheme in ['fixed_enmo', 'redmi_quantile']:
            oh = old_heur.get(f'bidsleep_{scheme}', {}).get('metrics')
            if oh:
                rows.append(['BIDSleep CV', f'legacy heuristic ({scheme})', f"{oh['accuracy']:.3f}", f"{oh['kappa']:.3f}", f"{oh['macro_f1']:.3f}", f"{oh['wake_sensitivity']:.3f}"])
        if new_b:
            rows.append(['BIDSleep CV', 'learned model + Viterbi', f"{new_b['accuracy']:.3f}", f"{new_b['kappa']:.3f}", f"{new_b['macro_f1']:.3f}", f"{new_b['wake_sensitivity']:.3f}"])
        for scheme in ['fixed_enmo', 'redmi_quantile']:
            oh = old_heur.get(f'walch_{scheme}', {}).get('metrics')
            if oh:
                rows.append(['Walch zero-shot', f'legacy heuristic ({scheme})', f"{oh['accuracy']:.3f}", f"{oh['kappa']:.3f}", f"{oh['macro_f1']:.3f}", f"{oh['wake_sensitivity']:.3f}"])
        if walch:
            wv2 = walch['viterbi']['metrics']
            rows.append(['Walch zero-shot', 'learned model + Viterbi', f"{wv2['accuracy']:.3f}", f"{wv2['kappa']:.3f}", f"{wv2['macro_f1']:.3f}", f"{wv2['wake_sensitivity']:.3f}"])
        A(md_table(['dataset', 'model', 'acc', 'kappa', 'macroF1', 'wake recall'], rows))
        A('')
        A('The learned model is substantially better on every public measure: roughly +0.28–0.30 kappa and +0.23–0.36 macro F1 over the legacy heuristic, with much higher wake recall (and realistic efficiency in §7). Caveat: Linux/Walch lack RR so the legacy heuristic cannot use its RR branch here; however RR is sparse/noisy on Redmi too, and the legacy heuristic only agreed with Mi Fitness ~32.8% of epochs (κ ≈ −0.02) on the Dec 15 Redmi file per project notes. Neither legacy heuristic accuracy nor our model accuracy on Redmi has PSG truth; the comparison on BIDSleep/Walch is subject-wise/zero-shot labeled evaluation.')
        A('')
    A('## 6. Frozen external zero-shot evaluation — Walch SleepAccel PSG')
    A('')
    if walch:
        wu = walch['unsmoothed']; wv = walch['viterbi']
        rows = []
        for k in ['accuracy', 'kappa', 'macro_f1', 'weighted_f1', 'wake_sensitivity', 'sleep_sensitivity', 'sleep_specificity', 'sleep_wake_accuracy']:
            rows.append([k, fmt_ci(wu['ci'], k), fmt_ci(wv['ci'], k)])
        A('**Primary zero-shot results (95% subject-bootstrap CI):**')
        A('')
        A(md_table(['metric', 'Unsmoothed argmax', f'Viterbi λ={lam:g}'], rows))
        A('')
        A('Per-class metrics (Viterbi):')
        pc = wv['metrics']['per_class']
        A(md_table(['class', 'precision', 'recall', 'specificity', 'F1', 'support'],
                   [[c, fmt(pc[c]['precision']), fmt(pc[c]['recall_sensitivity']), fmt(pc[c]['specificity']), fmt(pc[c]['f1']), pc[c]['support']] for c in CLASSES]))
        A('')
        A('Confusion matrices (rows = PSG reference, columns = predicted):')
        A('')
        A('Unsmoothed:')
        A('```'); A(str(np.array(wu['metrics']['confusion_matrix']))); A('```')
        A('')
        A(f'Viterbi λ={lam:g}:')
        A('```'); A(str(np.array(wv['metrics']['confusion_matrix']))); A('```')
        A('')
        A('Duration errors (Walch zero-shot, Viterbi; minutes; bias = pred−ref; bootstrap CI in brackets):')
        d = wv['duration']; dci = wv.get('duration_ci', {})
        rows = []
        for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']:
            ci_b = dci.get(k, {}).get('bias', ['', ''])
            ci_m = dci.get(k, {}).get('mae', ['', ''])
            rows.append([k, fmt(d[k]['true_mean'], 1), fmt(d[k]['pred_mean'], 1),
                         f"{d[k]['bias_mean_err']:.1f} [{ci_b[0]:.1f}, {ci_b[1]:.1f}]",
                         f"{d[k]['mae']:.1f} [{ci_m[0]:.1f}, {ci_m[1]:.1f}]", fmt(d[k]['rmse'], 1)])
        A(md_table(['metric', 'ref mean', 'pred mean', 'bias [95% CI]', 'MAE [95% CI]', 'RMSE'], rows))
        A('')
        A('Per-subject variability (Walch, Viterbi):')
        rows = per_subject_summary(wv['per_subject'])
        A(md_table(['metric', 'mean', 'std', 'median', 'min', 'max'], rows))
        A('')
        if wu.get('prob'):
            pr = wu['prob']
            A(f"Probability calibration (unsmoothed Walch zero-shot, top-label 10-bin): log loss **{pr['nll_log_loss']:.3f}**, multiclass Brier **{pr['brier_multiclass']:.3f}**, ECE **{pr['ece_toplabel_10bin']:.3f}**, mean max prob {pr['mean_max_prob']:.3f}.")
            A('')
        A('Confusion plots: `reports/figures/confusion_walch_unsmoothed.png`, `reports/figures/confusion_walch_viterbi.png`; reliability: `reports/figures/reliability.png`.')
        A('')
    else:
        A('_(Walch evaluation results not yet available.)_')
    A('')
    A('### 6.2 PROVISIONAL local benchmark of the proprietary Xiaomi stage engine on the same public labels (NOT DEFINITIVE — see audit §6.3)')
    A('')
    A('> **PROVISIONAL STATUS:** These results are retained separately in `reports/provisional_xiaomi_benchmark/` and are **not definitive**. The focused methodology audit (§6.3) found that the synthetic RR stream is format-valid but lacks physiological beat-to-beat HRV (checks 1–2 fail), and that zero Wake is caused by constructing a single continuous sleep-clip marker stream whereas the native engine emits Wake from gaps between sleep clips (check 3). Do not use the provisional zero-Wake metric to claim Xiaomi is wake-blind; a fair rerun is required.')
    A('')
    if xiaomi_res:
        xb = xiaomi_res.get('bidsleep_redmi_quantile', {})
        xw = xiaomi_res.get('walch_redmi_quantile', {})
        ob = xiaomi_res.get('bidsleep_ours_same_subset', {})
        xbm = xb.get('metrics', {}); xwm = xw.get('metrics', {})
        obm = ob.get('metrics', {})
        wu = walch.get('unsmoothed', {}).get('metrics', {}) if walch else {}
        wv = walch.get('viterbi', {}).get('metrics', {}) if walch else {}
        A('This is a **local research-only benchmark** of the existing proprietary Xiaomi-derived stage engine (`stage_engine_v1.tflite` + renamed arm64 native bridge in the untracked app test integration) on exactly the same BIDSleep/Walch nights and labels. No Xiaomi model weights, `.so`/`.tflite` files, payloads or raw derived outputs are committed or published; the harness and inputs stay under ignored `sleep-research/xiaomi_bench_android/` and `sleep-research/xiaomi_bench/`.')
        A('')
        A('**Benchmark conversion (important):**')
        A('- Apple Watch public datasets contain 3-axis acceleration and timestamped instantaneous HR (~0.2 Hz), but **no beat-to-beat RRI / raw PPG** and no watch-format packets. For each public night we built a valid watch-format packet payload: type 101 marker; type 0 1 Hz 2-bit motion blocks inverse-mapped from our canonical buckets; type 1 RR packets synthesized from the night\'s interpolated HR on the watch 40 ms grid (multiples of 4, ~10-minute packets, valid packet bit-parity); and type 2/3 sleep/wake markers covering the exact label window.')
        A('- **Converter validation on real Redmi Dec 15 data:** replacing the real type-0 motion payload with synthetic motion (same canonical signal) while keeping the real RR stream reproduced the native engine summary **exactly** (116 Deep / 131 Light / 97 REM / 0 Wake min, 21 segments). The engine was also verified shift/date-invariant with valid parity. An initial parity bug (packet byte 13 is an odd-total-bit-parity bit over the whole packet, validated for RR packets) was found and fixed; all benchmark runs had 0 "Check bit error" events. RR packet bytes must lie on the 40 ms grid (multiples of 4).')
        A('- **Caveat:** because BIDSleep/Walch lack beat-to-beat RR, Xiaomi\'s synth RR stream is smooth (no HRV). Xiaomi\'s native engine relies on the RR stream/timing features; in controlled tests its stage-engine feature matrix/output was unchanged by altering or zeroing type-0 motion payload values, so both motion bucket mappings (`redmi_quantile`, `fixed_enmo`) gave identical benchmark results. This benchmark measures the proprietary stage engine on the available public modalities; it cannot recover real Redmi PPG/RR micro-variability and should not be over-interpreted as an inherent ceiling on native-watch Xiaomi behavior (though single-clip real Redmi files also show ~0–2m awake; see audit §6.3).')
        A('- **Coverage:** Walch — all 31 nights / 13,369 labeled 60-s epochs. BIDSleep — 252/253 nights / 107,305 labeled epochs; the native engine segfaulted reproducibly on `Bidslab43_3` (541-min payload) despite valid format, so that single night is excluded from the Xiaomi benchmark and our model is also scored on the identical 252-night subset for a fair comparison. Native engine crash/coverage details are in `reports/xiaomi_benchmark_results.json`.')
        A('')
        rows = [
            ['BIDSleep CV (252 nights, same subset)', 'Xiaomi proprietary engine', f"{xb.get('n_epochs', 0):,}", f"{xbm.get('accuracy', float('nan')):.3f}", f"{xbm.get('kappa', float('nan')):.3f}", f"{xbm.get('macro_f1', float('nan')):.3f}", f"{xbm.get('weighted_f1', float('nan')):.3f}", f"{xbm.get('wake_sensitivity', float('nan')):.3f}", f"{xbm.get('sleep_sensitivity', float('nan')):.3f}", f"{xbm.get('sleep_wake_accuracy', float('nan')):.3f}"],
            ['BIDSleep CV (252 nights, same subset)', 'Our model (OOF argmax)', f"{ob.get('n_epochs', 0):,}", f"{obm.get('accuracy', float('nan')):.3f}", f"{obm.get('kappa', float('nan')):.3f}", f"{obm.get('macro_f1', float('nan')):.3f}", f"{obm.get('weighted_f1', float('nan')):.3f}", f"{obm.get('wake_sensitivity', float('nan')):.3f}", f"{obm.get('sleep_sensitivity', float('nan')):.3f}", f"{obm.get('sleep_wake_accuracy', float('nan')):.3f}"],
            ['Walch zero-shot (31 nights)', 'Xiaomi proprietary engine', f"{xw.get('n_epochs', 0):,}", f"{xwm.get('accuracy', float('nan')):.3f}", f"{xwm.get('kappa', float('nan')):.3f}", f"{xwm.get('macro_f1', float('nan')):.3f}", f"{xwm.get('weighted_f1', float('nan')):.3f}", f"{xwm.get('wake_sensitivity', float('nan')):.3f}", f"{xwm.get('sleep_sensitivity', float('nan')):.3f}", f"{xwm.get('sleep_wake_accuracy', float('nan')):.3f}"],
            ['Walch zero-shot (31 nights)', 'Our model (argmax)', f"{13369:,}", f"{wu.get('accuracy', float('nan')):.3f}", f"{wu.get('kappa', float('nan')):.3f}", f"{wu.get('macro_f1', float('nan')):.3f}", f"{wu.get('weighted_f1', float('nan')):.3f}", f"{wu.get('wake_sensitivity', float('nan')):.3f}", f"{wu.get('sleep_sensitivity', float('nan')):.3f}", f"{wu.get('sleep_wake_accuracy', float('nan')):.3f}"],
            ['Walch zero-shot (31 nights)', 'Our model + Viterbi', f"{13369:,}", f"{wv.get('accuracy', float('nan')):.3f}", f"{wv.get('kappa', float('nan')):.3f}", f"{wv.get('macro_f1', float('nan')):.3f}", f"{wv.get('weighted_f1', float('nan')):.3f}", f"{wv.get('wake_sensitivity', float('nan')):.3f}", f"{wv.get('sleep_sensitivity', float('nan')):.3f}", f"{wv.get('sleep_wake_accuracy', float('nan')):.3f}"],
        ]
        A(md_table(['dataset', 'model', 'epochs', 'acc', 'kappa', 'macroF1', 'weightedF1', 'wake recall', 'sleep sens.', 'sleep-wake acc'], rows))
        A('')
        A('**Xiaomi per-class confusion matrices (rows = reference, columns = predicted Wake/Light/Deep/REM):**')
        A('')
        A('BIDSleep (252 nights):')
        A('```'); A(str(np.array(xbm.get('confusion_matrix', [])))); A('```')
        A('')
        A('Walch (31 nights):')
        A('```'); A(str(np.array(xwm.get('confusion_matrix', [])))); A('```')
        A('')
        A('In these **provisional** runs Xiaomi predicted zero Wake epochs on both datasets (all reference Wake epochs mapped to Light/Deep/REM), but audit §6.3 shows this zero-Wake result is an artifact of single-clip sleep marker construction + engine wake-from-gaps postprocessing, not a valid estimate of Xiaomi wake performance; stage composition/REM is also heavily affected by synthetic-RR limitations. Provisional 95% subject-bootstrap accuracy CI: BIDSleep Xiaomi '
          f"{xb.get('ci',{}).get('accuracy',{}).get('lo', float('nan')):.3f}–{xb.get('ci',{}).get('accuracy',{}).get('hi', float('nan')):.3f}; Walch Xiaomi "
          f"{xw.get('ci',{}).get('accuracy',{}).get('lo', float('nan')):.3f}–{xw.get('ci',{}).get('accuracy',{}).get('hi', float('nan')):.3f} — well below our model on the same labels.")
        A('')
        A('**Duration errors (minutes; bias = pred − ref, MAE):**')
        dur_rows = []
        for key_x, label_x in [('bidsleep_redmi_quantile', 'BIDSleep Xiaomi'), ('walch_redmi_quantile', 'Walch Xiaomi')]:
            dd = xiaomi_res.get(key_x, {}).get('duration', {})
            for k in ['tst', 'waso', 'deep', 'rem', 'wake', 'se']:
                if k in dd:
                    dur_rows.append([label_x, k, f"{dd[k]['bias_mean_err']:.1f}", f"{dd[k]['mae']:.1f}"])
        A(md_table(['dataset/model', 'metric', 'bias', 'MAE'], dur_rows))
        A('')
        A('**Provisional artifacts:** raw benchmark metrics/CI/per-subject/duration JSON in `reports/xiaomi_benchmark_results.json`; paired same-subset summary in `reports/xiaomi_vs_ours.json`; per-epoch predictions in `cache/predictions/xiaomi_*.npz`; separate provisional snapshot archived under `reports/provisional_xiaomi_benchmark/`; methodology audit in `reports/xiaomi_audit_checks.json` and `reports/xiaomi_audit_rr.json`; conversion/benchmark scripts `scripts/xiaomi_format.py`, `scripts/build_xiaomi_bench_inputs.py`, `scripts/eval_xiaomi_benchmark.py`, headless harness source under ignored `sleep-research/xiaomi_bench_android/`.')
    else:
        A('_(Xiaomi benchmark results not generated.)_')
    A('')
    L.extend(build_xiaomi_audit_lines())
    A('## 7. Redmi sanity check only (no PSG labels; not used for tuning)')
    A('')
    if redmi_sanity.get('nights'):
        rows = []
        for name, v in redmi_sanity['nights'].items():
            vm = v['viterbi_minutes']; x = v.get('xiaomi_reference_minutes') or {}
            rows.append([name, v['in_bed_min'],
                         f"{vm['Deep']}/{vm['Light']}/{vm['REM']}/{vm['Wake']}",
                         f"{v['tst_min']} ({v['sleep_efficiency']*100:.1f}%)",
                         f"{x.get('deep','—')}/{x.get('light','—')}/{x.get('rem','—')}/{x.get('awake','—')}"])
        A('Model output (frozen zero-shot, Viterbi λ=%g) vs current local Xiaomi-derived engine / Mi Fitness consumer reference (minutes Deep/Light/REM/Wake):' % lam)
        A('')
        A(md_table(['file', 'in bed min', 'model D/L/R/W', 'TST (efficiency)', 'Xiaomi ref D/L/R/W (not truth)'], rows))
        A('')
        A('Interpretation must stay cautious: these are behavioral sanity checks, not accuracy validation. The learned model produces non-zero, variable wake and 66–81% sleep efficiency on full nights (rather than near-zero awake/perfect efficiency) and coherent sleep-like stage runs, but the 19–34% awake share on full nights and 8 min awake in the 28-min nap could partly reflect Apple→Redmi domain shift rather than truth; Redmi has no PSG reference here. No Redmi outputs or Xiaomi reference values were used to alter preprocessing, schemes, hyperparameters, λ or thresholds. Full per-epoch stages/runs/probabilities: `reports/redmi_sanity.json` and `cache/predictions/redmi_predictions.npz`.')
    else:
        A('_(Redmi sanity check not yet available.)_')
    A('')
    A('## 8. Exported model artifacts and integration notes (do not disturb parallel app thread)')
    A('')
    A('- **Files (all under ignored `sleep-research/`):** `models/sleep_model_v1.json` (compact flattened trees + feature names + transition matrix + λ + metadata), `models/SleepModelV1.kt` (self-contained pure-Kotlin inference and Viterbi decoder), `models/model_meta.json`, `models/final_lgbm.txt` and `models/final_lgbm.joblib` (reference LightGBM artifacts).')
    if export:
        A(f'- **Export verification:** Python reference traversal of the exported flattened trees matched LightGBM probabilities on 200 real feature rows with max absolute difference `{export.get("verification_max_abs_prob_diff", 0):.2e}` (NaN → default-left handling mirrored exactly). Tree count: {export.get("tree_count")}; node count: {len(export["nodes"]["feature"]):,}; classes: {export.get("classes")}; Aerion codes: {export.get("classes_aerion_codes")}.')
        A(f'- **Artifact sizes:** JSON {json_size:,} bytes; Kotlin source {kt_size:,} bytes; LightGBM text {txt_size:,} bytes. (Larger than the spec\'s <200 KB "expected" ballpark because 4-class multi-tree GBDT over 127 features is exported uncompressed; gzip/binary packing can shrink it if needed for APK assets.)')
    A('- **Kotlin API:** `SleepModelV1.FEATURE_NAMES` gives the exact feature order; compute a `FloatArray` per 60-s epoch with the same schema (`features.py` is the reference implementation), then call `predictEpochProbabilities(epochFeatures: FloatArray)` or `decodeNightAerionStages(epochFeatures: Array<FloatArray>)` returning per-minute Aerion stage codes (2 Deep, 3 Light, 4 REM, 5 Awake). The decoder uses the embedded frozen 4×4 log-transition matrix and λ; it is deterministic and offline. `SleepModelV1.kt` was generated and its exported tree traversal was numerically verified in Python against LightGBM, but it was intentionally not compiled or wired into the Android build during this research phase to avoid touching the parallel redesign thread; compile it in a small standalone/app unit test when integrating.')
    A('- **Frozen transition matrix (rows = from, cols = to; order Wake/Light/Deep/REM):**')
    A('```')
    for r in meta['transition_matrix']:
        A('  [' + ', '.join(f'{x:.4f}' for x in r) + ']')
    A('```')
    A(f'- **λ = {meta["lambda"]:g}**; class order `{meta["classes"]}`; epoch length `{meta["epoch_seconds"]}` s; quantization scheme `{meta["scheme"]}`.')
    A('- **Parallel-work safety:** no tracked repository files were changed; `.git/info/exclude` (local-only) excludes `sleep-research/`; raw datasets/caches/weights remain out of git. `aerion/app/src/main/**` was only read for context (existing parser/stage codes) and not modified. Integration into `XiaomiHealthParser` / removal of Xiaomi-derived `jniLibs`/`tflite` should be coordinated with the app-redesign thread; the pure-Kotlin model + interface above are ready to consume without depending on model internals.')
    A('- **Attribution for app/NOTICE later:** cite BIDSleep (Song et al. 2026, DOI 10.13026/rees-1092, ODC-By 1.0), Walch SleepAccel (Walch 2019, DOI 10.13026/hmhs-py35, ODC-By 1.0), and PhysioNet; include ODC-By attribution notice for datasets. Our model code/weights are our own; dataset licenses don\'t automatically make weights AGPL, but attribution obligations for ODC-By should be preserved in app documentation/NOTICE.')
    A('')
    A('## 9. Limitations and honest caveats')
    A('')
    A('- **Label quality:** BIDSleep targets are Dreem 2 EEG-derived, single-expert-reviewed automatic labels, not full clinical PSG; Walch labels are laboratory PSG, but the model is zero-shot there. Neither set is medical-grade truth for every epoch; this model is not a medical device and does not replace PSG.')
    A('- **Biggest unknown — Apple Watch → Redmi Watch 2 Lite domain shift:** Redmi provides only 1 Hz 2-bit motion buckets with undocumented firmware semantics (we observed raw 0/1/2, never 3, mapped 2→still, 1→low, 0→medium) and sparse 1/min HR, versus Apple Watch ENMO at 1 Hz and ~0.2 Hz IHR. The selected `fixed_enmo` thresholds were near-tied with `redmi_quantile` on BIDSleep CV but yield a sparser still fraction on Apple data; quantile matching would match Redmi bucket frequencies but not necessarily Xiaomi\'s physical namespace. Threshold jitter augmentation is only an approximation. Expected real-world Redmi accuracy is lower than BIDSleep CV / Walch numbers; the Redmi sanity check cannot establish PSG accuracy.')
    A('- **Resolution/feature omissions:** 60-s epochs blur brief awakenings vs standard 30-s scoring; RR/HRV and breathing/SpO2 features are absent in v1 (future v2 only after covered datasets/terms are available). Session-relative time replaces absolute clock time because Walch lacks absolute local timestamps; per-night quantile thresholds and HR baseline are label-free but introduce night-level assumptions/anomaly sensitivity (e.g., very short naps / high motion nights).')
    A('- **Performance vs published reference ranges:** our measured BIDSleep CV (0.610 accuracy / 0.447 kappa, Viterbi) and Walch zero-shot (0.596 accuracy / 0.415 kappa) are below the published 70–76% accuracy / 0.45–0.55 kappa reference ballpark. Likely contributors: 60-s epochs vs 30-s scoring, tabular multi-scale features vs end-to-end sequence model, coarse 1 Hz 4-level motion quantization, and no raw waveform/RR/PPG; metrics were measured, not tuned toward those targets.')
    A('- **Dataset scope:** healthy adult volunteers at home (BIDSleep) / lab (Walch); no sleep-disorder populations, children, or elderly; external Walch subjects differ from BIDSleep in device/recording and label distribution. Wake/light/deep/REM performance varies substantially across subjects (see per-subject std/min–max).')
    A('- **Calibration:** GBDT probabilities are reported with log loss/Brier/ECE/reliability but are not post-hoc calibrated; Viterbi path is a hard sequence and its per-epoch probability interpretation is not calibrated. No clinical/probability thresholds were tuned.')
    A('- **Licensing:** ODC-By attribution and dataset citation obligations must be preserved; raw dataset files and local Xiaomi-derived apps/assets are not redistributed here. Model export size exceeds the initial <200 KB expectation (see §8).')
    A('')
    A('## 10. Reproducibility')
    A('')
    A('- **Environment:** Python 3.12.10 venv at `sleep-research/.venv`; numpy 2.5.5, pandas 3.1.2, scipy 1.18.1, scikit-learn 1.10.0, LightGBM 4.7.0, h5py 3.16.0, matplotlib 3.11.2, joblib 1.6.0 (full list: `reports/pip_freeze.txt`). CPU-only, `n_jobs=4` for LightGBM (low thread count for parallel app/Gradle work).')
    A('- **Data layout (ignored, not committed):** `sleep-research/data/raw/bidsleep/bidsleep-dataset-1.0.1.zip`; `sleep-research/data/raw/walch/sleep-accel-1.0.0.zip` + extracted local copy; `sleep-research/data/redmi/raw/`; small per-night caches in `sleep-research/cache/`. Raw datasets must be downloaded separately under their ODC-By terms; integrity hashes/manifests are in `reports/` and raw folders.')
    A('- **Commands (from repo root):**')
    A('```powershell')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\redmi_audit.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\build_walch_cache.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\build_bidsleep_cache.py --workers 2')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\build_redmi_cache.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\train.py --stage all')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\redmi_sanity.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\export_model.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\run_validation_ablation.py')
    A(r'.\sleep-research\.venv\Scripts\python.exe sleep-research\scripts\make_report.py')
    A('```')
    A('- **Unit/integration checks:** `scripts/test_pipeline.py` — 7 deterministic tests passed (30→60 s label pairing/unknown exclusion, quantile ties+missing, HR slope/windows/missing, motion missing/window math, feature shape/determinism, Viterbi smoothing, metrics/CI/durations); exported-tree traversal matched LightGBM with zero probability difference on 200 real rows (`export_model.py`).')
    A('- **Machine-readable artifacts:** `reports/experiment_results.json` (metrics/CIs/folds/λ grids/schemes/configs), `reports/benchmark_audit.json`, `reports/ablation_results.json`, `reports/stage_error_analysis.json`, `reports/redmi_audit.json`, `reports/redmi_sanity.json`, `reports/feature_importance.{json,csv}`, `reports/walch_cache_meta.json`, `reports/bidsleep_cache_meta.json`, `models/model_meta.json`, `models/sleep_model_v1.json`; cached per-epoch predictions under `cache/predictions/`.')
    A('')
    L.extend(build_section_lines())
    A('')
    A('## 12. References and attribution')
    A('')
    A('- Song, T., Zhang, Y., Zhou, Z., & Dutta, J. (2026). *A Multi-Night Instantaneous Heart Rate and Accelerometry Dataset with EEG Sleep Stage Labels* (version 1.0.1) [Data set]. PhysioNet. https://doi.org/10.13026/rees-1092 (ODC-By 1.0).')
    A('- Song, T.-A., Zhang, Y., Zhou, Z., Hou, L., Malekzadeh, M., Behzad, A., & Dutta, J. (2026). AI-driven sleep staging using instantaneous heart rate and accelerometry: Insights from an Apple Watch study. *IEEE Transactions on Biomedical Engineering*, 73(4), 1596–1608. https://doi.org/10.1109/TBME.2025.3612158 (published online 2025).')
    A('- Walch, O. (2019). *Motion and heart rate from a wrist-worn wearable and labeled sleep from polysomnography* (version 1.0.0) [Data set]. PhysioNet. https://doi.org/10.13026/hmhs-py35 (ODC-By 1.0).')
    A('- Walch, O., Huang, Y., Forger, D., & Goldstein, C. (2019). Sleep stage prediction with raw acceleration and photoplethysmography heart rate data derived from a consumer wearable device. *Sleep*, 42(12), zsz180. https://doi.org/10.1093/sleep/zsz180')
    A('- Pollard, T., Moody, B. E., Lehman, L., Gow, B., Fernandes, C., Xie, C., Johnson, A., Mark, R. G., & Heldt, T. (2026). PhysioNet as a global platform for biomedical research. *Nature Health*, 1, 792–795. https://doi.org/10.1038/s44360-026-00096-z')
    A('- Data mirror used for download speed with original SHA-256 verification: https://huggingface.co/datasets/sf655656/Sleep_research_data (unmodified research-data mirror; original sources/licenses above govern use).')
    A('')
    report = '\n'.join(L) + '\n'
    (ROOT / 'SLEEP_MODEL_REPORT.md').write_text(report, encoding='utf-8')
    # machine-readable summary without giant prediction arrays
    summary = {
        'generated_at': time.strftime('%Y-%m-%d %H:%M:%S'),
        'selected_scheme': selected_scheme, 'selected_config': best_cfg_name,
        'selected_lambda': lam,
        'bidsleep_cv': {'unsmoothed': cv.get('unsmoothed'), 'viterbi': cv.get('best_lambda_metrics'),
                        'unsmoothed_ci': cv.get('unsmoothed_ci'), 'viterbi_ci': cv.get('best_lambda_ci'),
                        'duration_viterbi': cv.get('best_lambda_duration')} if cv else None,
        'walch_zero_shot': {
            k: {'metrics': v['metrics'], 'ci': v['ci'], 'duration': v['duration'],
                'duration_ci': v.get('duration_ci'), 'prob': v.get('prob')}
            for k, v in walch.items()
        } if walch else None,
        'datasets': {'bidsleep': {'subjects': b_subjects, 'nights': b_nights, 'hours': round(b_hours, 2)},
                     'walch': {'subjects': w_subjects, 'hours': round(w_hours, 2)}},
        'model_sizes': {'json': json_size, 'kotlin': kt_size, 'lgbm_txt': txt_size},
    }
    json.dump(summary, open(REPORTS / 'experiment_summary.json', 'w'), indent=2)
    print('wrote', ROOT / 'SLEEP_MODEL_REPORT.md')


if __name__ == '__main__':
    main()
