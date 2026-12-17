package app.aerion.sleep;

import java.util.List;

/** Internal callback surface used by the local stage engine native bridge. */
public interface StageCallback {
    void onFeatures(float[][] features);
    void onState(int state);
    void onStages(int errCode, List<?> reports);
    void onBreath(int errCode, BreathRateArray value);
}
