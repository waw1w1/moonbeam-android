package com.limelight;

import android.content.Intent;

import com.limelight.nvstream.StreamStartPolicy;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Keeps a replacement confirmation single-use and a restored stream resume-only. */
public final class StreamStartRequest {
    private static final String EXTRA_APPROVAL = "StreamReplacementApproval";

    // Game is singleTask. A new confirmation supersedes any approval that was never used.
    private static final AtomicReference<ReplacementApproval> pendingApproval = new AtomicReference<>();

    private final Intent intent;
    private boolean startIssued;
    private boolean resumeOnly;

    public StreamStartRequest(Intent intent, boolean restored) {
        this.intent = intent;
        resumeOnly = restored || intent.getBooleanExtra(Game.EXTRA_RESUME_ONLY, false);
    }

    public static Intent setPolicy(Intent intent, StreamStartPolicy policy) {
        intent.putExtra(Game.EXTRA_RESUME_ONLY, policy.isResumeOnly());
        intent.putExtra(Game.EXTRA_CONFIRMED_RUNNING_APP_ID, policy.getConfirmedAppId());
        if (policy.getConfirmedAppId() != 0) {
            ReplacementApproval approval = new ReplacementApproval(intent);
            intent.putExtra(EXTRA_APPROVAL, approval.token);
            pendingApproval.set(approval);
        } else {
            intent.removeExtra(EXTRA_APPROVAL);
        }
        return intent;
    }

    public StreamStartPolicy nextAttempt() {
        if (resumeOnly) return StreamStartPolicy.RESUME_ONLY;
        int expectedAppId = intent.getIntExtra(Game.EXTRA_CONFIRMED_RUNNING_APP_ID, 0);
        if (!startIssued && expectedAppId != 0) {
            ReplacementApproval approval = pendingApproval.get();
            if (approval != null && approval.matches(intent, expectedAppId) &&
                    pendingApproval.compareAndSet(approval, null)) {
                return StreamStartPolicy.replace(expectedAppId);
            }
            resumeOnly = true;
            return StreamStartPolicy.RESUME_ONLY;
        }
        return StreamStartPolicy.START_OR_RESUME;
    }

    public void markStartIssued() {
        startIssued = true;
    }

    public void markConnected() {
        resumeOnly = true;
    }

    private static final class ReplacementApproval {
        final String token = UUID.randomUUID().toString();
        final String host;
        final int appId;
        final int runningAppId;

        ReplacementApproval(Intent intent) {
            host = intent.getStringExtra(Game.EXTRA_PC_UUID);
            appId = intent.getIntExtra(Game.EXTRA_APP_ID, 0);
            runningAppId = intent.getIntExtra(Game.EXTRA_CONFIRMED_RUNNING_APP_ID, 0);
        }

        boolean matches(Intent intent, int expectedAppId) {
            return token.equals(intent.getStringExtra(EXTRA_APPROVAL)) &&
                    Objects.equals(host, intent.getStringExtra(Game.EXTRA_PC_UUID)) &&
                    appId == intent.getIntExtra(Game.EXTRA_APP_ID, 0) && runningAppId == expectedAppId;
        }
    }
}
