package app.aerion.sleep;

/** One contiguous stage segment inside a {@link StageSummary}. */
public class StageSegment {
    public int state;
    public long startTime;
    public long endTime;

    public StageSegment() {}
}
