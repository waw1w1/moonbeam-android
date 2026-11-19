package com.limelight.preferences;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;

import com.limelight.R;
import com.limelight.nvstream.SuperScreenConfig;
import com.limelight.nvstream.SuperScreenConfig.Mode;

public final class SuperScreenSettings {
    public interface Listener {
        void apply(SuperScreenConfig config);
    }

    private static SharedPreferences prefs(Context context, String uuid) {
        return context.getSharedPreferences("super_screen_" + uuid, Context.MODE_PRIVATE);
    }

    public static SuperScreenConfig load(Context context, String uuid) {
        SharedPreferences p = prefs(context, uuid);
        return new SuperScreenConfig(uuid != null && p.getBoolean("enabled", false),
                Mode.valueOf(p.getString("mode", Mode.host.name())),
                p.getInt("width", 1920), p.getInt("height", 1080), p.getInt("hz", 60));
    }

    public static void save(Context context, String uuid, SuperScreenConfig config) {
        if (uuid == null) return;
        prefs(context, uuid).edit().putBoolean("enabled", config.enabled)
                .putString("mode", config.mode.name()).putInt("width", config.width)
                .putInt("height", config.height).putInt("hz", config.hz).apply();
    }

    private static int readNumber(EditText field, int maximum) {
        try {
            int value = Integer.parseInt(field.getText().toString().trim());
            if (value > 0 && value <= maximum) return value;
        } catch (NumberFormatException ignored) {
        }
        field.setError(field.getContext().getString(R.string.super_screen_invalid, maximum));
        field.requestFocus();
        return 0;
    }

    public static void show(Activity activity, String uuid, Listener listener) {
        SuperScreenConfig initial = load(activity, uuid);
        View form = activity.getLayoutInflater().inflate(R.layout.super_screen_settings, null);
        CheckBox enabled = form.findViewById(R.id.superEnabled);
        Spinner mode = form.findViewById(R.id.superMode);
        EditText width = form.findViewById(R.id.superWidth);
        EditText height = form.findViewById(R.id.superHeight);
        EditText hz = form.findViewById(R.id.superHz);
        View options = form.findViewById(R.id.superOptions);
        View dimensions = form.findViewById(R.id.superDimensions);

        mode.setAdapter(ArrayAdapter.createFromResource(activity, R.array.super_screen_modes,
                android.R.layout.simple_spinner_dropdown_item));
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> parent) {}
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                dimensions.setVisibility(position == Mode.custom.ordinal() ? View.VISIBLE : View.GONE);
            }
        });
        mode.setSelection(initial.mode.ordinal());
        width.setText(Integer.toString(initial.width));
        height.setText(Integer.toString(initial.height));
        hz.setText(Integer.toString(initial.hz));
        enabled.setChecked(initial.enabled);
        options.setVisibility(initial.enabled ? View.VISIBLE : View.GONE);
        enabled.setOnCheckedChangeListener((button, checked) ->
                options.setVisibility(checked ? View.VISIBLE : View.GONE));

        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.super_screen)
                .setView(form).setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Mode selected = Mode.values()[mode.getSelectedItemPosition()];
            boolean custom = enabled.isChecked() && selected == Mode.custom;
            int w = custom ? readNumber(width, SuperScreenConfig.MAX_DIMENSION) : initial.width;
            int h = custom ? readNumber(height, SuperScreenConfig.MAX_DIMENSION) : initial.height;
            int rate = enabled.isChecked() ? readNumber(hz, SuperScreenConfig.MAX_HZ) : initial.hz;
            if (w == 0 || h == 0 || rate == 0) return;
            dialog.dismiss();
            listener.apply(new SuperScreenConfig(enabled.isChecked(), selected, w, h, rate));
        });
    }
}
