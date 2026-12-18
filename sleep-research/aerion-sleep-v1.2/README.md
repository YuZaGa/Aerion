# Aerion Sleep v1.2 (isolated experiment)

Change from v1.1:

1. **Sleep-onset trimming:** every BIDSleep training night is trimmed to start at its first valid non-Wake (sleep) 60-s epoch, before motion quantization, feature extraction and labels, so feature time `t = 0` matches a Redmi Watch `type-2` sleep clip starting at sleep onset. Walch is additionally evaluated trimmed-onset the same way.
2. **Controlled scheme comparison:** `fixed_enmo / sqrt` vs `redmi_quantile / sqrt` on the exact same 5-fold subject-wise GroupKFold BIDSleep splits (frozen v1/v1.1 fold assignment); Viterbi lambda swept on BIDSleep OOF only.
3. **Evaluation:** BIDSleep CV, Walch zero-shot (full-night and trimmed-onset), and real Redmi recordings (Dec 14, 15, 17, and Dec 18 from the tablet `sleep_archive`).

Frozen v1, v1.1 and `aerion/app/src/main/**` are not modified. All outputs live under `sleep-research/aerion-sleep-v1.2/`.

## Pipeline

```powershell
.\sleep-research\.venv\Scripts\python.exe sleep-research\aerion-sleep-v1.2\src\prepare_features.py
.\sleep-research\.venv\Scripts\python.exe sleep-research\aerion-sleep-v1.2\src\run_cv_v12.py
.\sleep-research\.venv\Scripts\python.exe sleep-research\aerion-sleep-v1.2\src\build_redmi_v12.py
.\sleep-research\.venv\Scripts\python.exe sleep-research\aerion-sleep-v1.2\src\finalize_eval_v12.py
.\sleep-research\.venv\Scripts\python.exe sleep-research\aerion-sleep-v1.2\tests\test_v12.py
```

## Key artifacts

- `reports/bidsleep_trim_stats.json`, `reports/walch_trim_stats.json`
- `reports/cv_fixed_enmo_sqrt.json`, `reports/cv_redmi_quantile_sqrt.json`, `reports/model_selection.json`
- `reports/v11_vs_v12.json`, `reports/v11_vs_v12_table.txt`, `REPORT.md`
- `models/v1_2_<scheme>_sqrt_final_lgbm.{joblib,txt}`, `models/v1_2_<scheme>_sqrt_model_meta.json`
- `cache/predictions/oof_*.npz`, `cache/predictions/walch_*_predictions.npz`

Real Redmi outputs are unvalidated sanity checks with no PSG ground truth and were not used for tuning.
