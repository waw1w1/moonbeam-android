package com.limelight.utils;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvContract.Channels;
import android.media.tv.TvContract.PreviewPrograms;
import android.net.Uri;
import android.os.Build;

import com.limelight.LimeLog;
import com.limelight.PosterContentProvider;
import com.limelight.R;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;

import java.io.IOException;
import java.io.OutputStream;

public class TvChannelHelper {

    private static final int ASPECT_RATIO_MOVIE_POSTER = 5;
    private static final int TYPE_GAME = 12;
    private static final int INTERNAL_PROVIDER_ID_INDEX = 1;
    private static final int PROGRAM_BROWSABLE_INDEX = 2;
    private static final int ID_INDEX = 0;
    private final Activity context;

    public TvChannelHelper(Activity context) {
        this.context = context;
    }

    void requestChannelOnHomeScreen(ComputerDetails computer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTV()) return;

        Long channelId = getChannelId(computer.uuid);
        if (channelId == null) return;

        Intent intent = new Intent(TvContract.ACTION_REQUEST_CHANNEL_BROWSABLE);
        intent.putExtra(TvContract.EXTRA_CHANNEL_ID, getChannelId(computer.uuid));
        try {
            context.startActivityForResult(intent, 0);
        } catch (Exception ignored) {
            // ActivityNotFoundException is the only officially documented
            // exception that can result from this call. However some buggy
            // devices throw others.
            // See https://github.com/moonlight-stream/moonlight-android/issues/1302
        }
    }

    void createTvChannel(ComputerDetails computer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTV()) return;

        ContentValues values = new ContentValues();
        values.put(Channels.COLUMN_TYPE, Channels.TYPE_PREVIEW);
        values.put(Channels.COLUMN_DISPLAY_NAME, computer.name);
        values.put(Channels.COLUMN_INTERNAL_PROVIDER_ID, computer.uuid);
        values.put(Channels.COLUMN_APP_LINK_INTENT_URI,
                toUriString(ServerHelper.createPcShortcutIntent(context, computer)));

        Long channelId = getChannelId(computer.uuid);
        if (channelId != null) {
            context.getContentResolver().update(TvContract.buildChannelUri(channelId),
                    values, null, null);
            return;
        }

        Uri channelUri;
        try {
            channelUri = context.getContentResolver().insert(Channels.CONTENT_URI, values);
        } catch (IllegalArgumentException e) {
            // This can happen on HarmonyOS devices which report to
            // support Leanback APIs, yet don't implement this URI
            e.printStackTrace();
            return;
        }

        if (channelUri != null) updateChannelIcon(ContentUris.parseId(channelUri));
    }

    @TargetApi(Build.VERSION_CODES.O)
    private void updateChannelIcon(long channelId) {
        Bitmap logo = drawableToBitmap(context.getResources().getDrawable(R.drawable.ic_channel));
        try {
            Uri localUri = TvContract.buildChannelLogoUri(channelId);
            try (OutputStream outputStream = context.getContentResolver().openOutputStream(localUri)) {
                logo.compress(Bitmap.CompressFormat.PNG, 100, outputStream);
                outputStream.flush();
            } catch (SQLiteException | IOException e) {
                LimeLog.warning("Failed to store the logo to the system content provider.");
                e.printStackTrace();
            }
        } finally {
            logo.recycle();
        }
    }

    private Bitmap drawableToBitmap(Drawable drawable) {
        int size = context.getResources().getDimensionPixelSize(R.dimen.tv_channel_logo_width);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }

    void addGameToChannel(ComputerDetails computer, NvApp app) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTV()) return;

        Long channelId = getChannelId(computer.uuid);
        if (channelId == null) return;

        ContentValues values = new ContentValues();
        values.put(PreviewPrograms.COLUMN_CHANNEL_ID, channelId);
        values.put(PreviewPrograms.COLUMN_TYPE, TYPE_GAME);
        values.put(PreviewPrograms.COLUMN_TITLE, app.getAppName());
        values.put(PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, ASPECT_RATIO_MOVIE_POSTER);
        String appId = Integer.toString(app.getAppId());
        Uri poster = PosterContentProvider.createBoxArtUri(computer.uuid, appId);
        values.put(PreviewPrograms.COLUMN_POSTER_ART_URI, poster == null ? null : poster.toString());
        values.put(PreviewPrograms.COLUMN_INTENT_URI,
                toUriString(ServerHelper.createAppShortcutIntent(context, computer, app)));
        values.put(PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, appId);
        // Newer launches rank higher on the TV home screen.
        values.put(PreviewPrograms.COLUMN_WEIGHT, (int) ((System.currentTimeMillis() - 1500000000000L) / 1000));

        Long programId = getProgramId(channelId, appId);
        if (programId != null) {
            context.getContentResolver().update(TvContract.buildPreviewProgramUri(programId),
                    values, null, null);
            return;
        }

        try {
            context.getContentResolver().insert(PreviewPrograms.CONTENT_URI, values);
        } catch (IllegalArgumentException e) {
            // This can happen on HarmonyOS devices which report to
            // support Leanback APIs, yet don't implement this URI
            e.printStackTrace();
            return;
        }

        TvContract.requestChannelBrowsable(context, channelId);
    }

    void deleteChannel(ComputerDetails computer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTV()) return;

        Long channelId = getChannelId(computer.uuid);
        if (channelId == null) return;

        context.getContentResolver().delete(TvContract.buildChannelUri(channelId), null, null);
    }

    void deleteProgram(ComputerDetails computer, NvApp app) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isAndroidTV()) return;

        Long channelId = getChannelId(computer.uuid);
        if (channelId == null) return;

        Long programId = getProgramId(channelId, Integer.toString(app.getAppId()));
        if (programId == null) return;

        context.getContentResolver().delete(TvContract.buildPreviewProgramUri(programId), null, null);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private Long getChannelId(String computerUuid) {
        try (Cursor cursor = context.getContentResolver().query(
                Channels.CONTENT_URI,
                new String[] {Channels._ID, Channels.COLUMN_INTERNAL_PROVIDER_ID},
                null, null, null)) {
            if (cursor == null || cursor.getCount() == 0) return null;
            while (cursor.moveToNext()) {
                String internalProviderId = cursor.getString(INTERNAL_PROVIDER_ID_INDEX);
                if (computerUuid.equals(internalProviderId)) {
                    return cursor.getLong(ID_INDEX);
                }
            }

            return null;
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private Long getProgramId(long channelId, String appId) {
        try (Cursor cursor = context.getContentResolver().query(
                TvContract.buildPreviewProgramsUriForChannel(channelId),
                new String[] {PreviewPrograms._ID, PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, PreviewPrograms.COLUMN_BROWSABLE},
                null, null, null)) {
            if (cursor == null || cursor.getCount() == 0) return null;
            while (cursor.moveToNext()) {
                if (!appId.equals(cursor.getString(INTERNAL_PROVIDER_ID_INDEX))) continue;
                long id = cursor.getLong(ID_INDEX);
                if (cursor.getInt(PROGRAM_BROWSABLE_INDEX) != 0) return id;

                int deleted = context.getContentResolver().delete(TvContract.buildPreviewProgramUri(id), null, null);
                if (deleted > 0) LimeLog.info("Preview program has been deleted");
                else LimeLog.warning("Preview program has not been deleted");
            }

            return null;
        }
    }

    private static String toUriString(Intent intent) {
        return intent == null ? null : intent.toUri(Intent.URI_INTENT_SCHEME);
    }

    @TargetApi(Build.VERSION_CODES.O)
    private boolean isAndroidTV() {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }
}
