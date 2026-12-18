package app.aerion.sleep;

/** Result summary populated field-by-field from the native stage engine. */
public class StageSummary {
    public byte sleepIdx;
    public long sleepIntoTs;
    public long sleepOutofTs;
    public short wakeDuration;
    public short lightDuration;
    public short remDuration;
    public short deepDuration;
    public byte wakeCount;
    public int sleepDuration;
    public boolean hasRem;
    public boolean hasStage;
    public int breathQualityState;
    public int breathQuality;
    public int breathRateState;
    public int avgBreathRate;
    public int sleepScoreVersion;
    public StageSegment[] stages;
    public BreathRateArray breathRateArray;

    public StageSummary() {}
}
