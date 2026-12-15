# Keep the logger tag, accessible view names, errors and persisted modes.
-keepnames class com.limelight.LimeLog
-keepnames class ** extends android.view.View
-keepnames class ** extends java.lang.Throwable
-keep enum com.limelight.nvstream.SuperScreenConfig$Mode { *; }

# The root input provider is instantiated by name. JNI looks up the bridge
# class, native entry points and callbacks by their exact names/signatures.
-keep,allowoptimization class com.limelight.binding.input.evdev.EvdevCaptureProvider { public <init>(...); }
-keep,allowoptimization class com.limelight.nvstream.jni.MoonBridge {
    native <methods>;
    static *** bridge*(...);
}

# Okio
-keep class sun.misc.Unsafe {*;}
-dontwarn java.nio.file.*
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn okio.**

# NvHTTP sets NO_COOKIES on the sole client and all copies inherit it.
# If cookie storage is introduced, remove these rules and the matching
# PublicSuffixDatabase.list exclusion from the release build.
-assumevalues class okhttp3.OkHttpClient {
    public okhttp3.CookieJar cookieJar() return okhttp3.CookieJar.NO_COOKIES;
}
-assumevalues class okhttp3.internal.http.RealInterceptorChain {
    public okhttp3.CookieJar getCookieJar() return okhttp3.CookieJar.NO_COOKIES;
}
-checkdiscard class !okhttp3.CookieJar$Companion$NoCookies,** implements okhttp3.CookieJar
-checkdiscard class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-checkdiscard class okhttp3.internal.publicsuffix.AssetPublicSuffixList

# The app uses BC for ASN.1 and PEM only. There are no reflective BC service
# lookups, so R8 can remove the provider and unused algorithms.

# Fail the build if the readers for the excluded resources become reachable.
-checkdiscard class org.bouncycastle.pqc.legacy.picnic.LowmcConstants*
-checkdiscard class org.bouncycastle.**.PKIXCertPathReviewer
-checkdiscard class kotlin.reflect.jvm.internal.impl.serialization.deserialization.builtins.BuiltInsResourceLoader
-dontwarn javax.naming.**

# jMDNS
-dontwarn javax.jmdns.impl.DNSCache
-dontwarn org.slf4j.**
