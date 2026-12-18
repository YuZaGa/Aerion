package app.aerion.sleep;

import android.content.Context;
import android.util.Log;

import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local on-device sleep-stage engine.
 *
 * Loads the local model asset and a small native bridge, feeds the raw watch
 * sleep file in, runs the sequence model on the extracted features, and returns
 * the resulting stage summary list plus respiratory-rate samples.
 */
public final class StageEngine implements StageCallback {
    private static final String TAG = "AerionStage";
    private static final String MODEL_ASSET = "stage_engine_v1.tflite";

    static {
        System.loadLibrary("aerionsleep");
    }

    // Native bridge (symbols are registered for app.aerion.sleep.StageEngine).
    private static native void boot(StageCallback callback, int a, int b);
    private static native void close();
    private static native void syncStatus();
    private static native int submitRaw(byte[] data);
    private static native int submitScores(float[][] scores);

    private final Interpreter interpreter;
    private final ExecutorService worker;
    private final CountDownLatch done = new CountDownLatch(1);
    private final AtomicInteger featureFrames = new AtomicInteger();

    private volatile List<?> reports;
    private volatile BreathRateArray breath;
    private volatile int errorCode;
    private volatile int rawResult = Integer.MIN_VALUE;
    private volatile boolean stateSeen;

    public StageEngine(Context context) throws Exception {
        byte[] model = readAsset(context, MODEL_ASSET);
        ByteBuffer buffer = ByteBuffer.allocateDirect(model.length).order(ByteOrder.nativeOrder());
        buffer.put(model);
        buffer.rewind();
        interpreter = new Interpreter(buffer, new Interpreter.Options().setNumThreads(4));
        worker = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aerion-stage-model");
            t.setDaemon(true);
            return t;
        });
    }

    public void run(byte[] raw, long timeoutSeconds) throws Exception {
        boot(this, 25, 25);
        syncStatus();
        rawResult = submitRaw(raw);
        Log.i(TAG, "submitRaw len=" + raw.length + " result=" + rawResult);
        if (rawResult != 0) {
            errorCode = rawResult;
            done.countDown();
        }
        boolean finished = done.await(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            Log.w(TAG, "timed out waiting for stage result; featureFrames=" + featureFrames.get());
        }
        worker.shutdown();
        worker.awaitTermination(5, TimeUnit.SECONDS);
        try {
            close();
        } catch (Throwable t) {
            Log.w(TAG, "native close failed", t);
        }
        try {
            interpreter.close();
        } catch (Throwable t) {
            Log.w(TAG, "interpreter close failed", t);
        }
        if (!finished) {
            throw new IllegalStateException("stage engine timed out");
        }
        if (rawResult != 0) {
            throw new IllegalStateException("stage engine rejected raw data: " + rawResult);
        }
    }

    public List<?> reports() { return reports; }
    public BreathRateArray breath() { return breath; }
    public int errorCode() { return errorCode; }
    public int featureFrames() { return featureFrames.get(); }
    public boolean stateSeen() { return stateSeen; }

    @Override
    public void onFeatures(float[][] features) {
        int frames = features == null ? -1 : features.length;
        int width = (features == null || features.length == 0 || features[0] == null) ? -1 : features[0].length;
        featureFrames.incrementAndGet();
        Log.i(TAG, "onFeatures frames=" + frames + " width=" + width);
        if (features == null || features.length == 0 || features[0] == null || features[0].length == 0) {
            errorCode = -100;
            done.countDown();
            return;
        }
        worker.execute(() -> {
            try {
                int n = features.length;
                int f = features[0].length;
                float[][][] input = new float[1][n][f];
                input[0] = features;
                float[][][] output = new float[1][n][4];
                interpreter.run(input, output);
                float[][] scores = output[0];
                int rc = submitScores(scores);
                Log.i(TAG, "submitScores rows=" + scores.length + " result=" + rc);
            } catch (Throwable t) {
                Log.e(TAG, "stage model run failed", t);
                errorCode = -101;
                done.countDown();
            }
        });
    }

    @Override
    public void onState(int state) {
        stateSeen = true;
        Log.i(TAG, "onState state=" + state);
    }

    @Override
    public void onStages(int errCode, List<?> list) {
        Log.i(TAG, "onStages err=" + errCode + " size=" + (list == null ? -1 : list.size()));
        if (errCode != 0) {
            errorCode = errCode;
            if (reports == null) {
                reports = list;
            }
            if (breath == null) {
                done.countDown();
            }
            return;
        }
        reports = list;
    }

    @Override
    public void onBreath(int errCode, BreathRateArray value) {
        Log.i(TAG, "onBreath err=" + errCode + " value=" + value);
        if (errCode != 0) {
            errorCode = errCode;
        } else {
            breath = value;
            List<?> current = reports;
            if (current != null && !current.isEmpty() && current.get(0) instanceof StageSummary) {
                ((StageSummary) current.get(0)).breathRateArray = value;
            }
        }
        done.countDown();
    }

    private static byte[] readAsset(Context context, String name) throws Exception {
        try (InputStream in = context.getAssets().open(name);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
