package com.limelight.nvstream;

/** Selects an operation using the running application in the host's serverinfo response. */
public final class StreamStartPolicy {
    public enum Action { LAUNCH, RESUME, REPLACE, REJECT }

    public static final StreamStartPolicy START_OR_RESUME = new StreamStartPolicy(false, 0);
    public static final StreamStartPolicy RESUME_ONLY = new StreamStartPolicy(true, 0);
    public static final StreamStartPolicy RECONNECT = new StreamStartPolicy(true, 0);

    private final boolean resumeOnly;
    private final int confirmedAppId;

    private StreamStartPolicy(boolean resumeOnly, int confirmedAppId) {
        this.resumeOnly = resumeOnly;
        this.confirmedAppId = confirmedAppId;
    }

    public static StreamStartPolicy replace(int confirmedAppId) {
        if (confirmedAppId == 0) throw new IllegalArgumentException("Invalid confirmed app ID");
        return new StreamStartPolicy(false, confirmedAppId);
    }

    public boolean isResumeOnly() {
        return resumeOnly;
    }

    boolean canRetryStoppingStream() {
        return this == RECONNECT;
    }

    public int getConfirmedAppId() {
        return confirmedAppId;
    }

    public static boolean matchesRunningApp(int expectedAppId, int runningAppId) {
        return expectedAppId != 0 && expectedAppId == runningAppId;
    }

    public Action actionFor(int appId, int runningAppId) {
        if (appId == 0) return Action.REJECT;
        if (confirmedAppId != 0) {
            return confirmedAppId != appId && matchesRunningApp(confirmedAppId, runningAppId)
                    ? Action.REPLACE : Action.REJECT;
        }
        if (matchesRunningApp(appId, runningAppId)) return Action.RESUME;
        if (!resumeOnly && runningAppId == 0) return Action.LAUNCH;
        return Action.REJECT;
    }
}
