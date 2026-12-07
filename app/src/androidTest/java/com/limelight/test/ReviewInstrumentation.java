package com.limelight.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;

import com.limelight.binding.input.InputIsolationTest;
import com.limelight.nvstream.StreamStartPolicyTest;
import com.limelight.ui.data.LibraryRecoveryTest;
import com.limelight.ui.settings.IslandSettingsTest;

/** Device-side checks for the production connection, input, and library paths. */
public final class ReviewInstrumentation extends Instrumentation {
    private String group;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        group = arguments == null ? "all" : arguments.getString("group", "all");
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            if (!group.equals("all") && !group.equals("start") && !group.equals("input") &&
                    !group.equals("library") && !group.equals("island")) {
                throw new IllegalArgumentException("Unknown test group: " + group);
            }
            if (group.equals("all") || group.equals("start")) StreamStartPolicyTest.run(getTargetContext());
            if (group.equals("all") || group.equals("input")) InputIsolationTest.run(this);
            if (group.equals("all") || group.equals("library")) LibraryRecoveryTest.run(this);
            if (group.equals("all") || group.equals("island")) IslandSettingsTest.run(this);
            result.putString("stream", "\nPASS " + group + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("stream", "\nFAIL " + group + "\n" + Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
