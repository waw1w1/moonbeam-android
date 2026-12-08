package com.limelight;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

// Service and Game callbacks run on the same main thread. Request filtering only
// while the stream owns input, so other apps and accessibility tools keep their keys.
public final class StreamKeyboardService extends AccessibilityService {
    private static StreamKeyboardService service;
    private static Game target;

    static boolean isFilteringFor(Game game) {
        if (target != game || service == null) return false;
        AccessibilityServiceInfo info = service.getServiceInfo();
        return info != null && (info.flags & AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0;
    }

    static void capture(Game game, boolean enabled) {
        if (!enabled && target != game) return;
        target = enabled ? game : null;
        if (service != null) service.updateFilter(false);
    }

    @Override protected void onServiceConnected() {
        service = this;
        updateFilter(true);
    }

    private void updateFilter(boolean reconnecting) {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        // The system's service authorization survives sessions. Only change the
        // temporary key filter, including when Android rebinds during a stream.
        int filter = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        if (!reconnecting && ((info.flags & filter) != 0) == (target != null)) return;
        if (target != null) info.flags |= filter;
        else info.flags &= ~filter;
        setServiceInfo(info);
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        return service == this && target != null && target.dispatchPhysicalKeyboard(event);
    }

    @Override public void onDestroy() {
        if (service == this) service = null;
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
