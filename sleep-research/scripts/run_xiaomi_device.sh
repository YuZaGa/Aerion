#!/system/bin/sh
cd /data/local/tmp/xiaomi_bench || exit 1
for tag in "$@"; do
  start=$(date +%s)
  for j in 0 1 2 3; do
    LD_LIBRARY_PATH=/data/local/tmp/xiaomi_bench/lib \
    CLASSPATH=/data/local/tmp/xiaomi_bench/bench.dex \
    app_process /system/bin app.aerion.xiaomibench.BenchMain \
      "jobs/${tag}_${j}/" "out_${tag}_${j}.jsonl" model.tflite bench \
      > "log_${tag}_${j}.txt" 2>&1 &
  done
  wait
  end=$(date +%s)
  echo "DONE_${tag} $((end-start))s"
done
