package com.limelight;

import android.app.Activity;
import android.app.Dialog;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;

import com.limelight.computers.ComputerDatabaseManager;
import com.limelight.computers.ComputerManagerService;
import com.limelight.nvstream.StreamStartPolicy;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.wol.WakeOnLanSender;
import com.limelight.utils.CacheHelper;
import com.limelight.ui.glass.GlassDialogs;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.UiHelper;

import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.UUID;

public class ShortcutTrampoline extends Activity {
    private String uuidString;
    private NvApp app;

    private int wakeHostTries = 10;
    private Dialog currentDialog;
    private boolean serviceBound;
    private Thread serviceThread;

    private volatile ComputerManagerService.ComputerManagerBinder managerBinder;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName className, IBinder binder) {
            if (!serviceBound || isFinishing() || isDestroyed()) return;
            ComputerManagerService.ComputerManagerBinder local = (ComputerManagerService.ComputerManagerBinder) binder;
            managerBinder = local;
            serviceThread = new Thread(() -> lookUpHost(local), "Shortcut host lookup");
            serviceThread.start();
        }

        @Override
        public void onServiceDisconnected(ComponentName className) {
            releaseService();
            showError(R.array.error_pc_offline);
        }
    };

    private void lookUpHost(ComputerManagerService.ComputerManagerBinder local) {
        local.waitForReady();
        if (Thread.currentThread().isInterrupted() || managerBinder != local) return;
        ComputerDetails computer = local.getComputer(uuidString);
        if (computer == null) {
            runOnUiThread(() -> {
                if (managerBinder != local || isFinishing() || isDestroyed()) return;
                releaseService();
                showError(R.array.scut_pc_not_found);
            });
            return;
        }

        local.invalidateStateForComputer(computer.uuid);
        if (managerBinder != local) return;
        local.startPolling(details -> {
            if (managerBinder != local || !details.uuid.equalsIgnoreCase(uuidString)) return;

            if (details.state == ComputerDetails.State.OFFLINE && details.macAddress != null && --wakeHostTries >= 0) {
                try {
                    WakeOnLanSender.sendWolPacket(computer);
                    if (managerBinder == local) local.invalidateStateForComputer(computer.uuid);
                    return;
                } catch (IOException e) {
                    // No packet was sent. Fall through to the offline message.
                    e.printStackTrace();
                }
            }
            if (details.state == ComputerDetails.State.UNKNOWN) return;
            runOnUiThread(() -> {
                if (managerBinder != local || isFinishing() || isDestroyed()) return;
                dismissDialog();
                if (details.state == ComputerDetails.State.ONLINE && details.pairState == PairingManager.PairState.PAIRED) {
                    launchShortcut(details);
                } else if (details.state == ComputerDetails.State.OFFLINE) {
                    showError(R.array.error_pc_offline);
                } else if (details.pairState != PairingManager.PairState.PAIRED) {
                    showError(R.array.scut_not_paired);
                }
                releaseService();
            });
        });
    }

    private void launchShortcut(ComputerDetails details) {
        int running = details.runningGameId;
        if (app == null) {
            finish();
            // A host shortcut opens its library, with any active stream on top.
            Intent library = new Intent(getIntent()).setClassName(this, AppView.ALIAS_CLASS)
                    .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
            if (running == 0) {
                startActivities(new Intent[]{library});
            } else {
                Intent resume = ServerHelper.createStartIntent(this, new NvApp(null, running, false),
                        details, managerBinder, StreamStartPolicy.RESUME_ONLY);
                startActivities(new Intent[]{library, resume});
            }
            return;
        }

        // Build the intent while the service is bound. A replacement still
        // requires confirmation for the specific app that was running.
        Intent start = ServerHelper.createStartIntent(this, app, details, managerBinder);
        if (running == 0 || running == app.getAppId()) {
            launchApp(start);
        } else {
            currentDialog = GlassDialogs.confirmQuit(this,
                    () -> launchApp(ServerHelper.setStartPolicy(start, StreamStartPolicy.replace(running))),
                    this::finish);
        }
    }

    private void launchApp(Intent intent) {
        finish();
        startActivities(new Intent[]{intent});
    }

    protected boolean validateInput(String uuidString, String appIdString, String nameString) {
        if (uuidString != null && !uuidString.isEmpty()) {
            try {
                UUID.fromString(uuidString);
            } catch (IllegalArgumentException ex) {
                showError(R.array.scut_invalid_uuid);
                return false;
            }
        } else {
            // UUID is null, so fallback to Name
            if (nameString == null || nameString.isEmpty()) {
                showError(R.array.scut_invalid_uuid);
                return false;
            }
        }

        // Validate App ID (if provided)
        if (appIdString != null && !appIdString.isEmpty()) {
            try {
                Integer.parseInt(appIdString);
            } catch (NumberFormatException ex) {
                showError(R.array.scut_invalid_app_id);
                return false;
            }
        }

        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        UiHelper.notifyNewRootView(this);
        ComputerDatabaseManager dbManager = new ComputerDatabaseManager(this);

        // PC arguments, both are optional, but at least one must be provided
        uuidString = getIntent().getStringExtra(AppView.UUID_EXTRA);
        String nameString = getIntent().getStringExtra(AppView.NAME_EXTRA);

        // App arguments, both are optional, but one must be provided in order to start an app
        String appIdString = getIntent().getStringExtra(Game.EXTRA_APP_ID);
        String appNameString = getIntent().getStringExtra(Game.EXTRA_APP_NAME);

        if (!validateInput(uuidString, appIdString, nameString)) {
            // Invalid input, so just return
            return;
        }

        if (uuidString == null || uuidString.isEmpty()) {
            // Use nameString to find the corresponding UUID
            ComputerDetails computer = dbManager.getComputerByName(nameString);

            if (computer == null) {
                showError(R.array.scut_pc_not_found);
                return;
            }

            uuidString = computer.uuid;

            // Set the AppView UUID intent, since it wasn't provided
            setIntent(new Intent(getIntent()).putExtra(AppView.UUID_EXTRA, uuidString));
        }

        if (appIdString != null && !appIdString.isEmpty()) {
            app = new NvApp(appNameString,
                    Integer.parseInt(appIdString),
                    getIntent().getBooleanExtra(Game.EXTRA_APP_HDR, false));
        }
        else if (appNameString != null && !appNameString.isEmpty()) {
            // Use appNameString to find the corresponding AppId
            try {
                int appId = -1;
                String rawAppList = CacheHelper.readInputStreamToString(CacheHelper.openCacheFileForInput(getCacheDir(), "applist", uuidString));

                if (rawAppList.isEmpty()) {
                    showError(R.array.scut_invalid_app_id);
                    return;
                }
                List<NvApp> applist = NvHTTP.getAppListByReader(new StringReader(rawAppList));

                for (NvApp _app : applist) {
                    if (_app.getAppName().equals(appNameString)) {
                        appId = _app.getAppId();
                        break;
                    }
                }
                if (appId < 0) {
                    showError(R.array.scut_invalid_app_id);
                    return;
                }
                setIntent(new Intent(getIntent()).putExtra(Game.EXTRA_APP_ID, appId));
                app = new NvApp(
                        appNameString,
                        appId,
                        getIntent().getBooleanExtra(Game.EXTRA_APP_HDR, false));
            } catch (IOException | XmlPullParserException e) {
                showError(R.array.scut_invalid_app_id);
                return;
            }
        }

        // Bind to the computer manager service
        currentDialog = GlassDialogs.loading(this, ClientText.get(ShortcutTrampoline.this, R.array.conn_establishing_title),
                ClientText.get(ShortcutTrampoline.this, R.array.applist_connect_msg), this::finish);
        serviceBound = bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);
        if (!serviceBound) showError(R.array.scut_pc_not_found);
    }

    private void showError(int message) {
        dismissDialog();
        currentDialog = GlassDialogs.message(this, ClientText.get(ShortcutTrampoline.this, R.array.conn_error_title), ClientText.get(this, message), this::finish, null);
    }

    private void dismissDialog() {
        if (currentDialog != null) {
            currentDialog.dismiss();
            currentDialog = null;
        }
    }

    private void releaseService() {
        ComputerManagerService.ComputerManagerBinder binder = managerBinder;
        managerBinder = null;
        if (serviceThread != null) {
            serviceThread.interrupt();
            serviceThread = null;
        }
        if (binder != null) binder.stopPolling();
        if (serviceBound) {
            unbindService(serviceConnection);
            serviceBound = false;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        dismissDialog();
        releaseService();
        finish();
    }
}
