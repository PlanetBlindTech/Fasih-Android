# Fasih keeps its own classes un-obfuscated: the TTS service, the JNI bridge
# (TTSEngine and friends are called from native code by name) and the
# settings screens are all looked up by name.
-keep class org.pbt.fasih.** { *; }

# The Barq diacritizer is reached through JNI.
-keep class com.planetblindtech.barq.** { *; }

# Cadence Pulse (GFF): its native library calls back into these classes by name.
-keep class com.cadence.pulse.** { *; }

-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl
