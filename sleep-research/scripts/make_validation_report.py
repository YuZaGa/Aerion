"""Build §11 of the consolidated SLEEP_MODEL_REPORT.md from run_validation_ablation.py JSONs.

This module is imported by make_report.py; it no longer writes a separate markdown file.
"""
import json
from pathlib import Path
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
REPORTS = ROOT / 'reports'
CLASSES = ['Wake', 'Light', 'Deep', 'REM']


def read(name):
    return json.load(open(REPORTS / name, encoding='utf-8'))


def md_table(headers, rows):
    out = ['| ' + ' | '.join(headers) + ' |', '| ' + ' | '.join(['---'] * len(headers)) + ' |']
    for r in rows:
        out.append('| ' + ' | '.join(str(x) for x in r) + ' |')
    return '\n'.join(out)


def f(x, nd=3):
    return f'{float(x):.{nd}f}'


def pct(x, nd=1):
    return f'{100.0*float(x):.{nd}f}%'


def ci(d):
    return f"{d['delta_point']:+.3f} [{d['lo']:+.3f}, {d['hi']:+.3f}]"


def build_section_lines():
    audit = read('benchmark_audit.json')
    abl = read('ablation_results.json')
    stage = read('stage_error_analysis.json')
    L = []
    A = L.append

    A('## 11. Detailed benchmark verification, ablation & per-stage error analysis')
    A('')
    A('This chapter consolidates the benchmark verification, feature/decoder ablations and per-stage error analysis for the frozen `aerion-sleep-v1` model (`fixed_enmo` quantization, balanced LightGBM config, Viterbi λ=0.5, 60-s epochs, 127 features). It is diagnostic only: no `aerion/app/src/main/**` files were modified, and the primary frozen model/artifacts were not changed or reselected.')
    A('')
    A('### 11.0 Key findings')
    A('')
    A('- **Benchmark verification passed.** BIDSleep folds are subject-wise with zero subject overlap (47 subjects, 253 nights); the saved OOF predictions match a fresh fold reconstruction exactly. The frozen Walch model reproduces the saved Walch probabilities and Viterbi paths with maximum probability difference `0.0`; its 323,415 training rows are exactly `3 × 107,805` valid BIDSleep epochs. Both datasets use the same 60-s pairing/feature code path and 4-class mapping, and all headline metrics independently recompute from the confusion matrices.')
    A('- **Pairing rule documented exactly:** if the two 30-s halves of a 60-s epoch disagree, the **first (earlier) half\'s label is kept** (verified by independent reimplementation and unit test). Disagreement occurs on 5.20% of valid BIDSleep epochs and 10.56% of valid Walch epochs.')
    A('- **Ablation:** heart-rate features are the dominant modality in this model. Viterbi decoding adds only a small overall gain, mostly smoothing (BIDSleep κ +0.012; Walch κ +0.006 with CI crossing zero) while reducing wake recall. Motion-only performance collapses once HR is removed; session-relative context alone already carries substantial prior information.')
    A('- **Per-stage error analysis:** the model systematically underpredicts Light and overpredicts Deep and REM on both datasets (Walch more strongly). This is largely explained by (1) balanced class weights shifting the decision boundary away from majority-class Light toward Deep/REM/Wake, (2) Light = N1+N2 being hard to separate—especially N1—so true Light flows heavily into Deep/REM, and (3) Walch domain/label/prior shift. Deep/REM have high recall but low precision on Walch (0.385 and 0.543) while Light has high precision (0.772) but low recall (0.507).')
    A('')

    # ------------------------------------------------------------------ 11.1
    A('### 11.1 Benchmark verification')
    A('')
    A('#### 11.1.1 BIDSleep subject-wise splits')
    A('')
    A(f"- Method: `{audit['bidsleep_splits']['method']}`.")
    A(f"- Valid labeled epochs: **{audit['bidsleep_splits']['n_valid_epochs']:,}** from **{audit['bidsleep_splits']['n_subjects']} subjects / {audit['bidsleep_splits']['n_nights']} nights**.")
    A('- Every subject appears in exactly one validation fold; training and validation subject sets are disjoint in all 5 folds; all nights of a subject stay in the same fold.')
    A('- Reconstructed splits/arrays match the saved `bidsleep_cv_balanced_oof.npz` (y, subject, night, epoch_idx, fold_id) and the `fold_subjects` stored in `experiment_results.json` exactly.')
    A('')
    rows = []
    for fo in audit['bidsleep_splits']['folds']:
        rows.append([fo['fold'] + 1, fo['n_subjects'], fo['n_nights'], f"{fo['n_epochs']:,}", '0'])
    rows.append(['Total', audit['bidsleep_splits']['n_subjects'], audit['bidsleep_splits']['n_nights'],
                 f"{audit['bidsleep_splits']['n_valid_epochs']:,}", '0'])
    A(md_table(['fold', 'validation subjects', 'nights', 'epochs', 'subject overlap with training'], rows))
    A('')
    A('#### 11.1.2 Walch zero-shot / holdout verification')
    A('')
    A('- **Exact reproduction:** loading `models/final_lgbm.joblib` and `models/model_meta.json`, assembling Walch with the frozen `fixed_enmo` scheme, and applying the frozen transition matrix + λ=0.5 reproduces the saved Walch argmax and Viterbi predictions **exactly**. Maximum absolute probability difference vs the saved float32 probabilities: `0.0`. Walch y/subject/night/epoch arrays match a fresh assembly exactly.')
    A('- **No Walch rows in training:** the final model metadata reports `323,415` training rows = `3 × 107,805` BIDSleep valid epochs, matching the nominal + two threshold-jitter augmentation copies. The 47 BIDSleep subject IDs and 31 Walch subject IDs have zero overlap.')
    A('- **Selection code path:** `train.py` calls `assemble_bidsleep` for scheme selection, logistic baseline, hyperparameter tuning and final fitting; `assemble_walch` is called only in the `walch` stage after `final_lgbm.joblib`/`model_meta.json` exist. `export_model.py` uses Walch only to verify exported tree probabilities, not for selection.')
    A('- **Frozen timestamps:** the balanced tune OOF artifact was written at `16:14:20`, the final model and metadata at `16:17:53`, and the saved Walch predictions at `16:18:01`. These timestamps and exact reproduction support the recorded evaluation order.')
    A('- **Scope caveat:** historical manual inspection cannot be proven cryptographically. The checks above verify that the frozen pipeline and artifacts are exactly what produced the saved Walch results and that no Walch data enters selection/training code. The new ablation models in this analysis are explicitly diagnostic and do not alter the frozen primary model.')
    A('')
    A('#### 11.1.3 Epoch selection and label mapping')
    A('')
    eb = audit['epoch_label_audit']['bidsleep']
    ew = audit['epoch_label_audit']['walch']
    rows = [
        ['30-s epochs in caches (total)', f"{eb['n_30s_epochs_total']:,}", f"{ew['n_30s_epochs_total']:,}"],
        ['60-s epoch slots (`floor(n30/2)` per night)', f"{eb['n_60s_epoch_slots']:,}", f"{ew['n_60s_epoch_slots']:,}"],
        ['trailing odd 30-s epochs dropped', f"{eb['trailing_30s_epochs_dropped']:,}", f"{ew['trailing_30s_epochs_dropped']:,}"],
        ['60-s slots excluded (unknown/unscored half)', f"{eb['n_60s_epochs_excluded_unknown_half']:,}", f"{ew['n_60s_epochs_excluded_unknown_half']:,}"],
        ['60-s valid labeled epochs used', f"{eb['n_60s_valid']:,}", f"{ew['n_60s_valid']:,}"],
        ['valid class counts (Wake/Light/Deep/REM)',
         '/'.join(f"{eb['valid_class_counts'][c]:,}" for c in CLASSES),
         '/'.join(f"{ew['valid_class_counts'][c]:,}" for c in CLASSES)],
        ['valid 60-s epochs whose two 30-s halves disagree', f"{eb['valid_60s_halves_disagree']:,} ({eb['valid_60s_halves_disagree_pct']:.2f}%)", f"{ew['valid_60s_halves_disagree']:,} ({ew['valid_60s_halves_disagree_pct']:.2f}%)"],
    ]
    A(md_table(['epoch accounting', 'BIDSleep', 'Walch'], rows))
    A('')
    A('- **Shared pairing rule:** two consecutive 30-s labels form a 60-s epoch. If either half is unknown/unscored, the 60-s epoch is excluded. If both are valid and differ, the **first half\'s label is kept** (verified by independent reimplementation and unit test). This is not majority voting; with two halves there is no majority on disagreement anyway.')
    A('- **Shared 4-class target order:** `Wake=0, Light=1 (N1+N2), Deep=2 (N3; Walch also N4/R&K deep), REM=3`.')
    A('  - BIDSleep: `expert_label` 0→Wake, 1→Light (N1), 2→Light (N2), 3→Deep (N3), 4→REM, 5→excluded Unknown; labels are Dreem 2 EEG-derived, expert-reviewed.')
    A('  - Walch: PSG 0→Wake, 1/2→Light (N1/N2), 3/4→Deep (N3/N4), 5→REM, -1/unscored→excluded (missing label rows also excluded); laboratory PSG R&K labels.')
    A('- **Shared feature pipeline:** both assemblers call `features.build_features`; feature names/order are identical (127 = 72 motion + 49 HR + 6 context). Both use `fixed_enmo` thresholds `[0.02, 0.06, 0.15] g` at evaluation, same 1-Hz per-second ENMO construction, session-relative time only (no absolute clock), and keep every valid labeled 60-s epoch regardless of missing motion/HR (missingness is represented by valid fractions/NaN/gap/count features).')
    A('- **Semantic caveat:** the mapping code is identical, but the label sources are not identical truths: BIDSleep uses expert-reviewed EEG-derived Dreem labels; Walch uses laboratory PSG R&K labels (including N4). This is a label-domain shift, not an alignment bug.')
    A('')
    A('#### 11.1.4 Exact metric calculations')
    A('')
    A('- **Base counts:** confusion matrix `cm[true, pred]` pooled across all valid 60-s epochs; `N = sum(cm)`.')
    A('- **Accuracy** = `trace(cm)/N`. **Cohen\'s κ** (unweighted) = `(po - pe)/(1 - pe)` with `po = trace(cm)/N` and `pe = Σ_c (row_c · col_c)/N²`.')
    A('- **Per-class precision** = `TP_c / predicted_c`; **recall/sensitivity** = `TP_c / true_c`; **specificity** = `TN_c/(TN_c+FP_c)`; **F1** = `2·P·R/(P+R)` (zero denominator → 0). **Macro F1** = unweighted mean of the four class F1 values; **weighted F1** = support-weighted mean.')
    A('- **Wake/sleep summaries:** `wake_sensitivity` = recall of Wake. `sleep_sensitivity` = `Σ cm[1:,1:] / Σ cm[1:,:]` = P(predicted asleep | true asleep). `sleep_specificity` = `cm[0,0]/Σ cm[0,:]` = P(predicted Wake | true Wake), which is **mathematically identical to `wake_sensitivity`** (appearing twice is not independent confirmation). `sleep_wake_accuracy` = `(cm[0,0] + Σ cm[1:,1:])/N`: after collapsing all sleep classes into one, any sleep stage predicted as any sleep stage counts as correct.')
    A('- **Uncertainty:** subject-cluster bootstrap. For each resample, subjects are drawn with replacement, their confusion matrices are summed, and the pooled metric is recomputed (500 resamples for BIDSleep CV, 1,000 for Walch; duration CIs additionally resample nights within subjects). Point estimates remain epoch-pooled, so subjects with more valid epochs contribute more to the point estimate; the cluster bootstrap accounts for within-subject correlation.')
    A('- **Duration metrics (per night, minutes):** TST = count of non-Wake epochs; Deep = count Deep; REM = count REM; Wake = count Wake; sleep efficiency = TST / number of valid labeled 60-s epochs. WASO = predicted Wake epochs between the first and last predicted sleep epoch in that night\'s valid sequence. Bias = predicted − reference; MAE/RMSE/median absolute error are across nights. Because invalid epochs are omitted, `recording_min` is valid labeled minutes and gaps are collapsed along the valid sequence.')
    A('- **Reproduction check:** independently recomputing all metrics from confusion matrices and from saved predictions passed with exact confusion-matrix matches to `experiment_results.json` for BIDSleep balanced OOF (both decoders) and Walch zero-shot (both decoders). See `reports/benchmark_audit.json`.')
    A('')

    # ------------------------------------------------------------------ 2
    A('### 11.2 Ablation study')
    A('')
    A('#### 11.2.1 Protocol')
    A('')
    A('- **BIDSleep CV:** same subject-wise 5 folds, `fixed_enmo` scheme, balanced LightGBM config, balanced class weights, seed schedule, and λ=0.5 as the frozen model. For feature subsets, only the feature columns are removed; all hyperparameters remain fixed (no feature-set-specific tuning). Viterbi uses transition matrices estimated from training-fold labels only.')
    A('- **Walch zero-shot:** full-feature row uses the frozen primary final model. Each feature-subset row refits a diagnostic final model on all 47 BIDSleep subjects with the identical 3-copy ±20% threshold-jitter augmentation, balanced config, and seed, then predicts Walch once. **These diagnostic models do not modify or reselect the primary frozen model; the Walch ablation is an error-diagnosis experiment, not a new model-selection round.**')
    A('- **Definitions:** *Motion-only (primary comparator)* = 72 motion features + 6 shared time-context features (78 total), so the Motion-only → Motion+HR comparison adds exactly the 49 HR features and changes nothing else. *Strict motion-only* removes context too (72). *HR+context* removes motion (55). *Context-only* uses just the 6 session-relative time features. *LightGBM alone* = argmax of class probabilities; *+ Viterbi* = λ=0.5 sequence decoding.')
    A('')
    A('#### 11.2.2 Results')
    A('')
    for ds_key, title in [('bidsleep_cv', 'BIDSleep subject-wise 5-fold CV'), ('walch_zero_shot', 'Walch zero-shot PSG (diagnostic)')]:
        A(f'**{title}**')
        A('')
        rows = []
        row_labels = {
            'all': 'Motion + HR + context (127)',
            'motion_context': 'Motion-only + context, no HR (78)',
            'motion_only': 'Strict motion only, no context (72)',
            'hr_context': 'HR + context, no motion (55)',
            'context_only': 'Context only (6)',
        }
        for fs in ['all', 'motion_context', 'motion_only', 'hr_context', 'context_only']:
            v = abl[ds_key][fs]
            a = v['argmax']; vi = v['viterbi']
            rows.append([f"{row_labels[fs]}",
                         f(a['accuracy']), f(a['kappa']), f(a['macro_f1']), f(a['wake_sensitivity']),
                         f(vi['accuracy']), f(vi['kappa']), f(vi['macro_f1']), f(vi['wake_sensitivity'])])
        A(md_table(['feature set (n)', 'argmax acc', 'argmax κ', 'argmax macroF1', 'argmax wakeR',
                    'Viterbi acc', 'Viterbi κ', 'Viterbi macroF1', 'Viterbi wakeR'], rows))
        A('')
    A('**Paired subject-cluster bootstrap deltas (1,000 resamples, 95% CI):**')
    A('')
    rows = []
    names = [
        ('bidsleep_viterbi_minus_argmax_all', 'BIDSleep: Viterbi − argmax (full model)'),
        ('walch_viterbi_minus_argmax_all', 'Walch: Viterbi − argmax (full model)'),
        ('bidsleep_hr_plus_motion_minus_motion_only_viterbi', 'BIDSleep: Motion+HR − Motion-only (Viterbi)'),
        ('walch_hr_plus_motion_minus_motion_only_viterbi', 'Walch: Motion+HR − Motion-only (Viterbi)'),
        ('bidsleep_hr_plus_motion_minus_motion_only_argmax', 'BIDSleep: Motion+HR − Motion-only (argmax)'),
        ('walch_hr_plus_motion_minus_motion_only_argmax', 'Walch: Motion+HR − Motion-only (argmax)'),
    ]
    for key, label in names:
        pd = abl['paired_deltas'][key]
        rows.append([label, ci(pd['accuracy']), ci(pd['kappa']), ci(pd['macro_f1']), ci(pd['wake_sensitivity'])])
    A(md_table(['comparison', 'Δ accuracy', 'Δ κ', 'Δ macroF1', 'Δ wake recall'], rows))
    A('')
    A('#### 11.2.3 What drives performance')
    A('')
    A('- **Heart rate is the largest contributor in this architecture.** Removing HR while keeping motion + context drops Viterbi κ from **0.447 → 0.322** on BIDSleep CV and **0.415 → 0.183** on Walch zero-shot (accuracy 0.610 → 0.516 and 0.596 → 0.445). Adding HR (full minus motion-only) improves κ by **+0.125** on BIDSleep and **+0.232** on Walch, with bootstrap CIs well above zero. HR+context alone (no motion) already reaches κ **0.421 / 0.397**; adding motion on top adds only **+0.026 / +0.018** κ. In short: HR carries most of the useful signal here; motion contributes a smaller but positive increment on top of HR; motion alone with this coarse 4-level quantization is weak.')
    A('- **Time-context features are strong priors and are not mere metadata.** Context-only (6 features) reaches κ **0.223 / 0.164**, and strict motion-only falls below motion+context (**0.204 vs 0.322** on BIDSleep; **0.101 vs 0.183** on Walch). This is consistent with the feature-importance table, where session-time features dominate gain. Because context is session-relative and not absolute clock time, these are sleep-cycle/duration priors learned from the training nights; they may transfer imperfectly to nights with different architecture/timing.')
    A('- **Viterbi decoding is a small smoothing gain, not the main source of performance.** On the full model, Viterbi improves BIDSleep κ by **+0.012** [0.008, 0.017], accuracy +0.011, macro F1 +0.011, but lowers wake recall by −0.017 [−0.024, −0.011]. On Walch, the deltas are κ **+0.006** [−0.004, 0.014], accuracy +0.005 [−0.003, 0.011], macro F1 +0.002, wake recall −0.024 [−0.042, −0.009]; only the wake-recall decrease is clearly nonzero. For motion+context on Walch, Viterbi κ is slightly negative (−0.003, CI includes zero).')
    A('- **Interpretation limits:** hyperparameters were not re-tuned for each feature subset; sub-model results are diagnostic, not proposed replacements. Walch has only 31 subjects, so zero-shot subset differences have wider uncertainty than the paired bootstrap CIs over subjects alone can express for dataset-level generalization. The primary frozen model remains the only reported production candidate.')
    A('')

    # ------------------------------------------------------------------ 3
    A('### 11.3 Per-stage error analysis')
    A('')
    A('#### 11.3.1 Confusion matrices')
    A('')
    for ds, label in [('bidsleep', 'BIDSleep OOF (Viterbi λ=0.5)'), ('walch', 'Walch zero-shot PSG (Viterbi λ=0.5)')]:
        v = stage[ds]['viterbi']
        A(f'**{label}** — rows = reference, columns = predicted:')
        A('')
        cm = v['confusion_matrix']
        rows = []
        for i, c in enumerate(CLASSES):
            rows.append([c] + [f"{cm[i][j]:,}" for j in range(4)] + [f"{sum(cm[i]):,}"])
        rows.append(['Predicted total'] + [f"{v['predicted_counts'][j]:,}" for j in range(4)] + [f"{sum(v['true_counts']):,}"])
        A(md_table(['reference \\ predicted'] + CLASSES + ['true total'], rows))
        A('')
    A('#### 11.3.2 Stage-wise precision/recall and count bias')
    A('')
    for ds, label in [('bidsleep', 'BIDSleep OOF'), ('walch', 'Walch zero-shot')]:
        va = stage[ds]['argmax']['per_class_extended']
        vv = stage[ds]['viterbi']['per_class_extended']
        A(f'**{label} — exact per-stage metrics**')
        A('')
        rows = []
        for c in CLASSES:
            d = vv[c]
            rows.append([c, f(d['precision']), f(d['recall_sensitivity']), f(d['specificity']), f(d['f1']),
                         f"{d['support']:,}", f"{d['predicted_count']:,}",
                         f"{d['count_bias_pred_minus_true']:+,} ({d['relative_count_bias_pct']:+.1f}%)",
                         f"{d['share_diff_pp']:+.1f} pp"])
        A(md_table(['class', 'precision', 'recall', 'specificity', 'F1', 'support (true)', 'predicted',
                    'count bias pred−true', 'share diff'], rows))
        A('')
        rows2 = []
        for c in CLASSES:
            rows2.append([c, f(va[c]['precision']), f(va[c]['recall_sensitivity']),
                          f(vv[c]['precision']), f(vv[c]['recall_sensitivity'])])
        A(md_table(['class', 'argmax precision', 'argmax recall', 'Viterbi precision', 'Viterbi recall'], rows2))
        A('')
    A('#### 11.3.3 Why Light is underestimated and Deep/REM are overestimated')
    A('')
    bv = stage['bidsleep']['viterbi']; wv = stage['walch']['viterbi']
    be = bv['per_class_extended']; we = wv['per_class_extended']
    bcm = np.array(bv['confusion_matrix']); wcm = np.array(wv['confusion_matrix'])
    bsub = bv['per_subject_count_bias_direction']; wsub = wv['per_subject_count_bias_direction']
    A('The bias is systematic, not driven by a few subjects:')
    A('')
    A(f"- **BIDSleep Viterbi:** Light is predicted **{be['Light']['predicted_count']:,} vs {be['Light']['support']:,} true (−17.8%)**, while Deep is **+18.3%** ({be['Deep']['predicted_count']:,} vs {be['Deep']['support']:,}) and REM **+16.9%** ({be['REM']['predicted_count']:,} vs {be['REM']['support']:,}). Light is underpredicted in {bsub['Light']['n_subjects_pred_below_true']}/{bsub['Light']['n_subjects']} subjects; Deep is overpredicted in {bsub['Deep']['n_subjects_pred_above_true']}/{bsub['Deep']['n_subjects']} and REM in {bsub['REM']['n_subjects_pred_above_true']}/{bsub['REM']['n_subjects']}.")
    A(f"- **Walch Viterbi:** Light is predicted **{we['Light']['predicted_count']:,} vs {we['Light']['support']:,} true (−34.3%)**, while Deep is **+88.3%** ({we['Deep']['predicted_count']:,} vs {we['Deep']['support']:,}) and REM **+44.7%** ({we['REM']['predicted_count']:,} vs {we['REM']['support']:,}); Wake is also underpredicted (−33.6%). Light is underpredicted in {wsub['Light']['n_subjects_pred_below_true']}/{wsub['Light']['n_subjects']} subjects; Deep is overpredicted in {wsub['Deep']['n_subjects_pred_above_true']}/{wsub['Deep']['n_subjects']} and REM in {wsub['REM']['n_subjects_pred_above_true']}/{wsub['REM']['n_subjects']}.")
    A('')
    A('Three mechanisms explain the pattern, in order of evidence:')
    A('')
    A('**1. Balanced class weighting shifts the decision boundary from Light into Deep/REM/Wake.** On the same BIDSleep folds and features (unsmoothed OOF), the unweighted `default` config and the selected balanced-weighted config show opposite count biases:')
    A('')
    wd = stage['class_weight_diagnostic']['default_unweighted']
    wb = stage['class_weight_diagnostic']['selected_balanced']
    rows = []
    for c in CLASSES:
        rows.append([c, f"{wd['pred_over_true_ratio'][c]:.3f}×", f"{wb['pred_over_true_ratio'][c]:.3f}×",
                     f"{wd['recall'][c]:.3f} / {wd['precision'][c]:.3f}",
                     f"{wb['recall'][c]:.3f} / {wb['precision'][c]:.3f}"])
    A(md_table(['class', 'default pred/true', 'balanced pred/true', 'default recall / precision', 'balanced recall / precision'], rows))
    A('')
    A(f"Unweighted default: accuracy {wd['accuracy']:.3f}, κ {wd['kappa']:.3f}, macro F1 {wd['macro_f1']:.3f}; balanced: accuracy {wb['accuracy']:.3f}, κ {wb['kappa']:.3f}, macro F1 {wb['macro_f1']:.3f}. Balanced weights improve minority-class recall and κ (and yield the selected Viterbi κ 0.447) at the cost of lower accuracy/Light recall. Thus the Light underprediction is a controllable decision-prior artifact of the balanced objective, not evidence that Light epochs were absent from the features.")
    A('')
    A('**2. Light is a composite of N1+N2, and N1 is intrinsically hard to separate from REM/Deep/Wake; most false Deep/REM predictions originate from true Light.** Error flows from true Light and raw-stage breakdown:')
    A('')
    A(f"- BIDSleep: only **{be['Light']['recall_sensitivity']*100:.1f}%** of true Light is recalled; **{bcm[1,2]/bcm[1].sum()*100:.1f}%** goes to Deep and **{bcm[1,3]/bcm[1].sum()*100:.1f}%** to REM (together **{(bcm[1,2]+bcm[1,3])/bcm[1].sum()*100:.1f}%** of true Light). False Light→Deep/REM epochs make up **{bcm[1,2]/bv['predicted_counts'][2]*100:.1f}%** of all predicted Deep and **{bcm[1,3]/bv['predicted_counts'][3]*100:.1f}%** of all predicted REM. Raw first-half breakdown: N1 recall {stage['raw_stage_breakdown']['bidsleep_viterbi']['N1']['recall_exact_4class']*100:.1f}% (N1→REM {stage['raw_stage_breakdown']['bidsleep_viterbi']['N1']['pred_fractions'][3]*100:.1f}%, N1→Wake {stage['raw_stage_breakdown']['bidsleep_viterbi']['N1']['pred_fractions'][0]*100:.1f}%) vs N2 recall {stage['raw_stage_breakdown']['bidsleep_viterbi']['N2']['recall_exact_4class']*100:.1f}%.")
    A(f"- Walch: only **{we['Light']['recall_sensitivity']*100:.1f}%** of true Light is recalled; **{wcm[1,2]/wcm[1].sum()*100:.1f}%** goes to Deep and **{wcm[1,3]/wcm[1].sum()*100:.1f}%** to REM (together **{(wcm[1,2]+wcm[1,3])/wcm[1].sum()*100:.1f}%** of true Light). False Light→Deep/REM epochs make up **{wcm[1,2]/wv['predicted_counts'][2]*100:.1f}%** of all predicted Deep and **{wcm[1,3]/wv['predicted_counts'][3]*100:.1f}%** of all predicted REM. Raw N1 recall {stage['raw_stage_breakdown']['walch_viterbi']['N1']['recall_exact_4class']*100:.1f}% (N1→REM {stage['raw_stage_breakdown']['walch_viterbi']['N1']['pred_fractions'][3]*100:.1f}%) vs N2 recall {stage['raw_stage_breakdown']['walch_viterbi']['N2']['recall_exact_4class']*100:.1f}% (N2→Deep {stage['raw_stage_breakdown']['walch_viterbi']['N2']['pred_fractions'][2]*100:.1f}%, N2→REM {stage['raw_stage_breakdown']['walch_viterbi']['N2']['pred_fractions'][3]*100:.1f}%).")
    A('')
    A('Recall vs precision confirms overprediction: BIDSleep Deep recall 0.708 > precision 0.599, REM recall 0.640 > precision 0.548, while Light recall 0.546 < precision 0.665. Walch Deep recall 0.725 vs precision 0.385, REM 0.787 vs 0.543, while Light recall 0.507 vs precision 0.772. The model is sensitive to Deep/REM but not specific—especially on Walch—because it labels a large fraction of true Light as Deep or REM.')
    A('')
    A('**3. Walch domain/label/prior shift amplifies the same directional bias.** Walch has lower true Deep+REM prevalence than BIDSleep (35.7% vs 44.4% of valid epochs), yet the model predicts Deep+REM on 57.7% of Walch epochs (vs 52.1% on BIDSleep). A model with BIDSleep class priors and balanced weights therefore over-allocates Deep/REM on Walch. This is compounded by the label-source difference (BIDSleep Dreem EEG-derived expert labels; Walch PSG R&K with N4) and device/cohort recording shift. The same sign of bias on BIDSleep CV shows it is not only domain shift, but Walch exaggerates it. The 60-s pairing rule also introduces boundary label noise: 5.20% of valid BIDSleep and 10.56% of valid Walch epochs have disagreeing 30-s halves, with the first half label kept—transitions involving N1/Light are especially affected (e.g., Walch top disagreement is N1→N2 351 epochs), and brief awakenings/stage transitions are blurred at 60-s resolution.')
    A('')
    A('#### 11.3.4 Consequence for duration metrics')
    A('')
    bdur = stage['duration_bias_primary']['bidsleep_viterbi']; wdur = stage['duration_bias_primary']['walch_viterbi']
    A(f"- **BIDSleep Viterbi:** Deep duration bias **+{bdur['deep']['bias_mean_err']:.1f} min/night**, REM **+{bdur['rem']['bias_mean_err']:.1f} min/night**; Light is correspondingly underpredicted. TST bias is only **{bdur['tst']['bias_mean_err']:+.1f} min** because Deep/REM overprediction and Light/wake redistribution largely cancel in total sleep time; WASO bias **{bdur['waso']['bias_mean_err']:+.1f} min**.")
    A(f"- **Walch Viterbi:** Deep **+{wdur['deep']['bias_mean_err']:.1f} min/night**, REM **+{wdur['rem']['bias_mean_err']:.1f} min/night**; TST **{wdur['tst']['bias_mean_err']:+.1f} min**, WASO **{wdur['waso']['bias_mean_err']:+.1f} min**. Overall TST/sleep-wake accuracy can look much better than stage composition because misclassified Light epochs are still sleep.")
    A('')
    A('#### 11.3.5 Practical implications')
    A('')
    A('- If stage composition (especially Deep/REM) matters more than 4-class κ or wake recall, the balanced class weights/decision priors should be revisited explicitly (e.g., unweighted or tuned priors validated without touching Walch). That will trade some κ/minority recall back toward Light. Do not silently apply a post-hoc stage-prior correction tuned on Walch if Walch is to remain a clean test set.')
    A('- More training subjects/nights, better N1-vs-REM/Deep features (e.g., HRV/PPG/RR where legally and technically available), 30-s scoring or better 60-s transition aggregation, and calibration on a separate held-out cohort are the main avenues to reduce the systematic Light/Deep/REM bias. The current 60-s pairing rule should be kept documented exactly as implemented.')
    A('')
    A('### 11.4 Diagnostic artifacts')
    A('')
    A('- `reports/benchmark_audit.json` — split/epoch/label/holdout/metric checks.')
    A('- `reports/ablation_results.json` — feature-set definitions, per-dataset results, paired delta CIs.')
    A('- `reports/stage_error_analysis.json` — full confusion matrices, per-class extended metrics, flows, per-subject bias, weight diagnostic, raw-stage breakdown, duration biases.')
    A('- `cache/predictions/ablation_bidsleep_cv_*_oof.npz`, `cache/predictions/ablation_walch_*.npz` — diagnostic prediction artifacts.')
    A('- Primary model artifacts under `models/` and `reports/experiment_results.json` were left unchanged.')
    A('')
    return L


if __name__ == '__main__':
    print('Helper module: run sleep-research/scripts/make_report.py to write the single consolidated SLEEP_MODEL_REPORT.md.')
