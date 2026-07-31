# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in the Android SDK tools proguard configuration.

# Retrofit
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.scheduleplan.data.remote.dto.** { *; }

# Gson
-keep class com.google.gson.** { *; }
-keepattributes EnclosingMethod
