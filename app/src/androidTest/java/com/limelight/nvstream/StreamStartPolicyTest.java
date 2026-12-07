package com.limelight.nvstream;

import android.content.Context;
import android.content.Intent;

import com.limelight.Game;
import com.limelight.StreamStartRequest;
import com.limelight.binding.PlatformBinding;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.NvHTTP.QuitResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class StreamStartPolicyTest {
    private static final int REQUESTED_APP = 100;
    private static final int CONFIRMED_APP = 200;
    private static final int OTHER_APP = 300;
    private static final ComputerDetails.AddressTuple ADDRESS =
            new ComputerDetails.AddressTuple("127.0.0.1", 47989);

    public static void run(Context context) throws Exception {
        verifyFreshServerFields(context);
        verifyAppList();
        verifyStart(context, "Normal start while idle", StreamStartPolicy.START_OR_RESUME,
                false, OTHER_APP, true, "serverinfo", "launch:100");
        verifyStart(context, "Normal start with another app", StreamStartPolicy.START_OR_RESUME,
                true, OTHER_APP, false, "serverinfo");
        verifyStart(context, "Normal start with requested app running", StreamStartPolicy.START_OR_RESUME,
                true, REQUESTED_APP, true, "serverinfo", "resume:100");

        verifyStart(context, "Explicit replacement matches", StreamStartPolicy.replace(CONFIRMED_APP),
                true, CONFIRMED_APP, true, "serverinfo", "cancel", "launch:100");
        verifyStart(context, "Confirmed app changed", StreamStartPolicy.replace(CONFIRMED_APP),
                true, OTHER_APP, false, "serverinfo");
        verifyStart(context, "Confirmed app ended", StreamStartPolicy.replace(CONFIRMED_APP),
                false, CONFIRMED_APP, false, "serverinfo");
        verifyStart(context, "Confirmation must target a different app", StreamStartPolicy.replace(REQUESTED_APP),
                true, REQUESTED_APP, false, "serverinfo");

        verifyStart(context, "Reconnect to the same app", StreamStartPolicy.RESUME_ONLY,
                true, REQUESTED_APP, true, "serverinfo", "resume:100");
        verifyStart(context, "Host switched apps before reconnect", StreamStartPolicy.RESUME_ONLY,
                true, OTHER_APP, false, "serverinfo");
        verifyStart(context, "Host went idle before reconnect with a stale currentgame tag",
                StreamStartPolicy.RESUME_ONLY, false, REQUESTED_APP, false, "serverinfo");
        verifyStoppingStreamRetry(context);

        verifyQuit(context, "Direct quit matches", true, CONFIRMED_APP, QuitResult.QUIT,
                "serverinfo", "cancel");
        verifyQuit(context, "Direct quit with changed running app", true, OTHER_APP, QuitResult.APP_CHANGED,
                "serverinfo");
        verifyQuit(context, "Direct quit on idle GFE host with a stale currentgame tag", false,
                CONFIRMED_APP, QuitResult.APP_CHANGED, "serverinfo");

        FakeHost failedQuit = new FakeHost(context, true, CONFIRMED_APP);
        failedQuit.quitSucceeds = false;
        if (connect(context, StreamStartPolicy.replace(CONFIRMED_APP), failedQuit)) {
            throw new AssertionError("Replacement succeeded despite a failed quit");
        }
        verifyCommands("Failed quit must block launch", failedQuit, "serverinfo", "cancel");

        verifyActivityRestoration(context);
        for (boolean supported : new boolean[]{false, true}) {
            for (boolean mute : new boolean[]{false, true}) {
                for (boolean resume : new boolean[]{false, true}) {
                    FakeHost host = new FakeHost(context, resume, REQUESTED_APP);
                    if (supported) host.serverInfo = host.serverInfo.replace("</root>", "<SunshineAudioExitVersion>1</SunshineAudioExitVersion></root>");
                    host.muteAfterStream = mute;
                    if (!connect(context, StreamStartPolicy.START_OR_RESUME, host)) throw new AssertionError("Audio policy prevented streaming");
                    verifyCommands("Audio policy", host, "serverinfo", (resume ? "resume:" : "launch:") + REQUESTED_APP);
                    String expected = supported ? "&muteHostAudioOnExit=" + (mute ? 1 : 0) : "";
                    if (!expected.equals(host.audioExitQuery)) throw new AssertionError("Wrong exit audio policy: " + host.audioExitQuery);
                }
            }
        }
    }

    private static void verifyAppList() throws Exception {
        String xml = "<root status_code=\"200\">\n <App><AppTitle>Desk &amp; TV</AppTitle><ID>7</ID>" +
                "<IsHdrSupported>1</IsHdrSupported></App><App><AppTitle>Missing ID</AppTitle></App>" +
                "<App><ID>8</ID><AppTitle>Desktop</AppTitle></App></root>";
        List<NvApp> apps = NvHTTP.getAppListByReader(new java.io.StringReader(xml));
        if (apps.size() != 2 || apps.get(0).getAppId() != 7 || !apps.get(0).isHdrSupported() ||
                !"Desk & TV".equals(apps.get(0).getAppName()) || apps.get(1).getAppId() != 8 ||
                apps.get(1).isHdrSupported()) throw new AssertionError("App fields or order changed");
        try {
            NvHTTP.getAppListByReader(new java.io.StringReader(xml.replace("</root>", "")));
            throw new AssertionError("Truncated app list accepted");
        } catch (org.xmlpull.v1.XmlPullParserException expected) {
            // A partial response must not replace the cached list.
        }
    }

    private static void verifyFreshServerFields(Context context) throws Exception {
        FakeHost host = new FakeHost(context, true, REQUESTED_APP);
        String xml = host.serverInfo.replace("</root>",
                "<SunshineSuperScreenVersion> 1 </SunshineSuperScreenVersion>" +
                "<SunshineTelemetryVersion>1</SunshineTelemetryVersion>" +
                "<SunshineVideoRepairVersion>1</SunshineVideoRepairVersion>" +
                "<SunshineAudioExitVersion>1</SunshineAudioExitVersion></root>");
        if (!host.getComputerDetails(xml).supportsSuperScreen || !host.supportsTelemetry(xml) ||
                !host.supportsVideoRepair(xml) || !host.supportsAudioExitPolicy(xml)) {
            throw new AssertionError("Missing negotiated capabilities");
        }
        String next = host.serverInfo.replace("</root>",
                "<nested><SunshineSuperScreenVersion>1</SunshineSuperScreenVersion></nested></root>");
        if (host.getComputerDetails(next).supportsSuperScreen || host.supportsTelemetry(next) ||
                host.supportsVideoRepair(next) || host.supportsAudioExitPolicy(next)) {
            throw new AssertionError("Reused stale or nested capabilities");
        }
    }

    private static void verifyStoppingStreamRetry(Context context) throws Exception {
        String stopping = "The previous stream is still stopping";
        FakeHost host = new FakeHost(context, true, REQUESTED_APP);
        host.serverInfo = host.serverInfo.replace("MJOLNIR_", "SUNSHINE_");
        String originalServerInfo = host.serverInfo;
        host.resumeError = new HostHttpResponseException(409, stopping);
        if (!connect(context, StreamStartPolicy.RECONNECT, host)) throw new AssertionError("Transient reconnect did not recover");
        verifyCommands("Retry validates serverinfo before resume", host, "serverinfo", "resume:100", "serverinfo", "resume:100");
        if (host.retryDeadline == 0) throw new AssertionError("Retry must bound HTTP requests");

        for (StreamStartPolicy policy : new StreamStartPolicy[]{StreamStartPolicy.START_OR_RESUME, StreamStartPolicy.RESUME_ONLY}) {
            host.commands.clear();
            host.resumeError = new HostHttpResponseException(409, stopping);
            verifyResumeError(context, policy, host, stopping);
            verifyCommands("Only in-page reconnect retries", host, "serverinfo", "resume:100");
        }

        host.commands.clear();
        host.resumeError = new HostHttpResponseException(409, "An RTSP launch is already pending");
        verifyResumeError(context, StreamStartPolicy.RECONNECT, host, "An RTSP launch is already pending");
        verifyCommands("Other 409 is reported directly", host, "serverinfo", "resume:100");

        for (String changedInfo : new String[]{originalServerInfo.replace("fake-host", "other-host"),
                originalServerInfo.replace(">100<", ">300<"), originalServerInfo.replace("_BUSY", "_FREE")}) {
            host.commands.clear();
            host.serverInfo = originalServerInfo;
            host.serverInfoAfterResumeError = changedInfo;
            host.resumeError = new HostHttpResponseException(409, stopping);
            if (connect(context, StreamStartPolicy.RECONNECT, host)) throw new AssertionError("Retry accepted changed host or app");
            verifyCommands("Never resume a changed host or app", host, "serverinfo", "resume:100", "serverinfo");
        }

        host.commands.clear();
        host.serverInfo = originalServerInfo;
        host.serverInfoAfterResumeError = null;
        host.resumeError = new HostHttpResponseException(409, stopping);
        host.interruptOnResumeError = true;
        try {
            if (connect(context, StreamStartPolicy.RECONNECT, host)) throw new AssertionError("Cancelled retry resumed");
        } finally {
            Thread.interrupted();
        }
        verifyCommands("Cancellation interrupts retry", host, "serverinfo", "resume:100");
    }

    private static void verifyResumeError(Context context, StreamStartPolicy policy, FakeHost host, String message)
            throws Exception {
        try {
            connect(context, policy, host);
            throw new AssertionError("Resume should report " + message);
        } catch (HostHttpResponseException e) {
            if (e.getErrorCode() != 409 || !message.equals(e.getErrorMessage())) throw e;
        }
    }

    private static void verifyActivityRestoration(Context context) throws Exception {
        Intent plainIntent = new Intent().putExtra(Game.EXTRA_APP_ID, REQUESTED_APP)
                .putExtra(Game.EXTRA_PC_UUID, "host");
        if (new StreamStartRequest(plainIntent, false).nextAttempt() != StreamStartPolicy.START_OR_RESUME ||
                new StreamStartRequest(plainIntent, true).nextAttempt() != StreamStartPolicy.RESUME_ONLY) {
            throw new AssertionError("Fresh shortcut starts normally and restored shortcut only resumes");
        }

        Intent replacement = StreamStartRequest.setPolicy(new Intent(plainIntent),
                StreamStartPolicy.replace(CONFIRMED_APP));
        StreamStartRequest freshActivity = new StreamStartRequest(replacement, false);
        verifyStart(context, "Fresh replacement approval", freshActivity.nextAttempt(),
                true, CONFIRMED_APP, true, "serverinfo", "cancel", "launch:100");
        freshActivity.markStartIssued();
        verifyStart(context, "Retry after initial startup failure cannot reuse approval", freshActivity.nextAttempt(),
                true, CONFIRMED_APP, false, "serverinfo");
        freshActivity.markConnected();
        verifyStart(context, "Reconnect after an established stream cannot launch on idle host",
                freshActivity.nextAttempt(), false, REQUESTED_APP, false, "serverinfo");
        verifyStart(context, "Restored activity cannot reuse its approval",
                new StreamStartRequest(replacement, true).nextAttempt(), true, CONFIRMED_APP, false, "serverinfo");

        StreamStartRequest replay = new StreamStartRequest(new Intent(replacement), false);
        verifyStart(context, "Consumed approval stays invalid without saved state", replay.nextAttempt(),
                true, CONFIRMED_APP, false, "serverinfo");
        replay.markStartIssued();
        verifyStart(context, "Retry from an invalid approval stays resume-only", replay.nextAttempt(),
                false, REQUESTED_APP, false, "serverinfo");
        verifyStart(context, "Restored stream can resume the same app",
                new StreamStartRequest(replacement, true).nextAttempt(),
                true, REQUESTED_APP, true, "serverinfo", "resume:100");

        Intent freshApproval = StreamStartRequest.setPolicy(new Intent(plainIntent),
                StreamStartPolicy.replace(CONFIRMED_APP));
        Intent otherHost = new Intent(freshApproval).putExtra(Game.EXTRA_PC_UUID, "other-host");
        verifyStart(context, "Replacement approval is scoped to its host",
                new StreamStartRequest(otherHost, false).nextAttempt(),
                true, CONFIRMED_APP, false, "serverinfo");
        verifyStart(context, "An approval remains valid for its original host until used",
                new StreamStartRequest(freshApproval, false).nextAttempt(),
                true, CONFIRMED_APP, true, "serverinfo", "cancel", "launch:100");
    }

    private static void verifyStart(Context context, String name, StreamStartPolicy policy,
                                    boolean busy, int currentGame, boolean succeeds, String... expected)
            throws Exception {
        FakeHost host = new FakeHost(context, busy, currentGame);
        if (connect(context, policy, host) != succeeds) throw new AssertionError(name + ": wrong result");
        verifyCommands(name, host, expected);
    }

    private static boolean connect(Context context, StreamStartPolicy policy, FakeHost host) throws Exception {
        StreamConfiguration config = new StreamConfiguration.Builder()
                .setApp(new NvApp("Requested app", REQUESTED_APP, false))
                .setMuteHostAudioOnExit(host.muteAfterStream)
                .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_LOCAL)
                .build();
        NvConnection connection = new NvConnection(context, ADDRESS, 47984, "0123456789ABCDEF",
                config, PlatformBinding.getCryptoProvider(context), null, policy);
        return connection.startApp(host, new NoOpListener());
    }

    private static void verifyQuit(Context context, String name, boolean busy, int currentGame,
                                   QuitResult result, String... expected) throws Exception {
        FakeHost host = new FakeHost(context, busy, currentGame);
        if (host.quitAppIfRunning(CONFIRMED_APP) != result) throw new AssertionError(name + ": wrong result");
        verifyCommands(name, host, expected);
    }

    private static void verifyCommands(String name, FakeHost host, String... expected) {
        if (!host.commands.equals(Arrays.asList(expected))) {
            throw new AssertionError(name + ": expected " + Arrays.toString(expected) + " but saw " + host.commands);
        }
    }

    private static final class FakeHost extends NvHTTP {
        final List<String> commands = new ArrayList<>();
        String serverInfo;
        boolean muteAfterStream;
        String audioExitQuery;
        boolean quitSucceeds = true;
        HostHttpResponseException resumeError;
        String serverInfoAfterResumeError;
        boolean interruptOnResumeError;
        long retryDeadline;

        FakeHost(Context context, boolean busy, int currentGame) throws IOException {
            super(ADDRESS, 47984, "0123456789ABCDEF", null, PlatformBinding.getCryptoProvider(context));
            serverInfo = "<root status_code=\"200\"><uniqueid>fake-host</uniqueid><appversion>7.1.431.0</appversion>"
                    + "<HttpsPort>47984</HttpsPort><PairStatus>1</PairStatus><state>MJOLNIR_SERVER_"
                    + (busy ? "BUSY" : "FREE") + "</state><currentgame>" + currentGame + "</currentgame></root>";
        }

        @Override public String getServerInfo(boolean likelyOnline) {
            commands.add("serverinfo");
            return serverInfo;
        }

        @Override public String getServerInfo(boolean likelyOnline, long deadlineNanos) {
            if (deadlineNanos == 0) throw new AssertionError("Missing serverinfo retry deadline");
            retryDeadline = deadlineNanos;
            return getServerInfo(likelyOnline);
        }

        @Override public boolean launchApp(ConnectionContext context, String verb, int appId, boolean enableHdr) throws IOException {
            audioExitQuery = context.audioExitQuery();
            commands.add(verb + ":" + appId);
            if ("resume".equals(verb) && resumeError != null) {
                HostHttpResponseException error = resumeError;
                resumeError = null;
                if (serverInfoAfterResumeError != null) serverInfo = serverInfoAfterResumeError;
                if (interruptOnResumeError) Thread.currentThread().interrupt();
                throw error;
            }
            return true;
        }

        @Override public boolean launchApp(ConnectionContext context, String verb, int appId, boolean enableHdr,
                                           long deadlineNanos) throws IOException {
            if (retryDeadline == 0 || retryDeadline != deadlineNanos) throw new AssertionError("Missing shared resume deadline");
            return launchApp(context, verb, appId, enableHdr);
        }

        @Override public boolean quitApp() {
            commands.add("cancel");
            return quitSucceeds;
        }
    }

    private static final class NoOpListener implements NvConnectionListener {
        @Override public void stageStarting(String stage) {}
        @Override public void stageComplete(String stage) {}
        @Override public void stageFailed(String stage, int portFlags, int errorCode) {}
        @Override public void connectionStarted() {}
        @Override public void connectionTerminated(int errorCode) {}
        @Override public void connectionStatusUpdate(int connectionStatus) {}
        @Override public void displayMessage(String message) {}
        @Override public void displayTransientMessage(String message) {}
        @Override public void rumble(short controllerNumber, short lowFreqMotor, short highFreqMotor) {}
        @Override public void rumbleTriggers(short controllerNumber, short leftTrigger, short rightTrigger) {}
        @Override public void setHdrMode(boolean enabled, byte[] hdrMetadata) {}
        @Override public void setMotionEventState(short controllerNumber, byte motionType, short reportRateHz) {}
        @Override public void setControllerLED(short controllerNumber, byte r, byte g, byte b) {}
    }
}
