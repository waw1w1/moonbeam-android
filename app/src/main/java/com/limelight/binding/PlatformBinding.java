package com.limelight.binding;

import android.content.Context;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.nvstream.http.LimelightCryptoProvider;

public class PlatformBinding {
    // The identity belongs to this installation, not to any specific host.
    private static AndroidCryptoProvider identity;

    public static synchronized LimelightCryptoProvider getCryptoProvider(Context c) {
        if (identity == null) identity = new AndroidCryptoProvider(c);
        return identity;
    }
}
